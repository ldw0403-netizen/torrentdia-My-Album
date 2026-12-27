#!/usr/bin/env python3
"""Resolve AAR/JAR deps from Google Maven + Maven Central by walking POMs."""
import os, re, sys, urllib.request, xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'deps')
os.makedirs(OUT, exist_ok=True)
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}
REPOS = ['https://dl.google.com/dl/android/maven2', 'https://repo.maven.apache.org/maven2']

ROOTS = [
    ('androidx.appcompat', 'appcompat', '1.7.0'),
    ('androidx.core', 'core', '1.15.0'),
    ('androidx.core', 'core-ktx', '1.15.0'),
    ('androidx.activity', 'activity', '1.9.2'),
    ('androidx.fragment', 'fragment', '1.8.4'),
    ('androidx.coordinatorlayout', 'coordinatorlayout', '1.2.0'),
    ('androidx.webkit', 'webkit', '1.12.1'),
    ('androidx.exifinterface', 'exifinterface', '1.3.7'),
    ('androidx.core', 'core-splashscreen', '1.0.1'),
    ('org.apache.cordova', 'framework', '10.1.1'),
    ('org.jetbrains.kotlin', 'kotlin-stdlib', '2.0.21'),
]

def fetch(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()

def pom_url(g, a, v):
    path = f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom"
    return [f"{repo}/{path}" for repo in REPOS]

def get_pom(g, a, v):
    for url in pom_url(g, a, v):
        try:
            return fetch(url), url.rsplit('/', 1)[0]
        except Exception:
            continue
    return None, None

def parse_pom(data):
    root = ET.fromstring(data)
    props = {}
    pel = root.find('m:properties', NS)
    if pel is not None:
        for child in pel:
            tag = child.tag.split('}')[-1]
            props[tag] = (child.text or '').strip()
    parent = root.find('m:parent', NS)
    parent_gav = None
    if parent is not None:
        parent_gav = tuple((parent.findtext(f'm:{t}', '', NS) or '').strip()
                           for t in ('groupId', 'artifactId', 'version'))
    deps = []
    deps_el = root.find('m:dependencies', NS)
    for dep in (deps_el.findall('m:dependency', NS) if deps_el is not None else []):
        def txt(t):
            el = dep.find(f'm:{t}', NS)
            return (el.text or '').strip() if el is not None and el.text else ''
        scope = txt('scope') or 'compile'
        if scope in ('test', 'provided', 'system'):
            continue
        if txt('optional') == 'true':
            continue
        g, a, v = txt('groupId'), txt('artifactId'), txt('version')
        typ = txt('type') or 'jar'
        for k, val in list(props.items()):
            v = v.replace('${' + k + '}', val)
        if not v or v.startswith('${') or v.startswith('[') or v.startswith('('):
            continue
        if a.endswith('-bom') or typ == 'pom':
            continue
        deps.append((g, a, v))
    return deps, parent_gav, props

resolved = {}
queue = list(ROOTS)
seen_poms = set()
def process(item):
    g, a, v = item
    data, base = get_pom(g, a, v)
    if data is None:
        print('POM NOT FOUND', g, a, v, flush=True)
        return []
    deps, parent_gav, _ = parse_pom(data)
    if parent_gav and all(parent_gav):
        pdata, _ = get_pom(*parent_gav)
        if pdata:
            pdeps, _, _ = parse_pom(pdata)
            vmap = {(dg, da): dv for dg, da, dv in pdeps}
            deps = [(dg, da, dv or vmap.get((dg, da), '')) for dg, da, dv in deps]
            deps = [d for d in deps if d[2]]
    return deps
while queue:
    level = []
    for g, a, v in queue:
        if (g, a) in resolved or (g, a, v) in seen_poms:
            continue
        resolved[(g, a)] = v
        seen_poms.add((g, a, v))
        level.append((g, a, v))
    queue = []
    if not level:
        break
    print('level', len(level), 'resolved', len(resolved), flush=True)
    with ThreadPoolExecutor(max_workers=12) as ex:
        for deps in ex.map(process, level):
            for d in deps:
                if (d[0], d[1]) not in resolved:
                    queue.append(d)

print(f'resolved {len(resolved)} artifacts')
for (g, a), v in sorted(resolved.items()):
    print(g, a, v)

def download(item):
    (g, a), v = item
    for ext in ('aar', 'jar'):
        fname = f"{a}-{v}.{ext}"
        dest = os.path.join(OUT, fname)
        if os.path.exists(dest) and os.path.getsize(dest) > 0:
            return fname + ' (cached)'
        path = f"{g.replace('.', '/')}/{a}/{v}/{fname}"
        for repo in REPOS:
            try:
                data = fetch(f"{repo}/{path}")
                with open(dest, 'wb') as f:
                    f.write(data)
                return fname
            except Exception:
                continue
    return f'FAILED {g}:{a}:{v}'

with ThreadPoolExecutor(max_workers=8) as ex:
    for r in ex.map(download, sorted(resolved.items())):
        print(r)
