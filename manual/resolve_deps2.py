#!/usr/bin/env python3
"""Resolve AAR/JAR deps with Gradle-like highest-version-wins conflict resolution.
Java-based tools (Gradle/Maven) cannot reach the network in this sandbox
(proxy tunneling breaks for Java; Gradle daemon socket is blocked), so this
walks POMs via Python and picks the highest version per artifact."""
import os, re, sys, urllib.request, xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'deps2')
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
    ('io.ionic.libs', 'ionfilesystem-android', '1.1.1'),
    ('org.jetbrains.kotlin', 'kotlin-stdlib', '2.0.21'),
    ('org.jetbrains.kotlinx', 'kotlinx-coroutines-core', '1.6.4'),
]

def fetch(url):
    req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()

_pom_cache = {}
def get_pom(g, a, v):
    if (g, a, v) in _pom_cache:
        return _pom_cache[(g, a, v)]
    path = f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom"
    result = (None, None)
    for repo in REPOS:
        try:
            result = (fetch(f"{repo}/{path}"), f"{repo}/{path}".rsplit('/', 1)[0])
            break
        except Exception:
            continue
    _pom_cache[(g, a, v)] = result
    return result

def vkey(v):
    parts = re.split(r'[.\-]', v)
    key = []
    for p in parts:
        key.append((0, int(p)) if p.isdigit() else (1, p))
    return key

def parse_pom(data, depth=0):
    root = ET.fromstring(data)
    props = {}
    pel = root.find('m:properties', NS)
    if pel is not None:
        for c in pel:
            props[c.tag.split('}')[-1]] = (c.text or '').strip()
    parent = root.find('m:parent', NS)
    managed = {}
    if parent is not None and depth < 5:
        pg = tuple((parent.findtext(f'm:{t}', '', NS) or '').strip() for t in ('groupId', 'artifactId', 'version'))
        if all(pg):
            pdata, _ = get_pom(*pg)
            if pdata:
                _, pmanaged, pprops, _ = parse_pom(pdata, depth + 1)
                managed.update(pmanaged)
                for k, val in pprops.items():
                    props.setdefault(k, val)
    def sub(s):
        for _ in range(5):
            m = re.search(r'\$\{([^}]+)\}', s or '')
            if not m:
                break
            s = s.replace(m.group(0), props.get(m.group(1), m.group(0)))
        return s
    dm = root.find('m:dependencyManagement/m:dependencies', NS)
    if dm is not None:
        for dep in dm.findall('m:dependency', NS):
            def txt(t, dep=dep):
                el = dep.find(f'm:{t}', NS)
                return (el.text or '').strip() if el is not None and el.text else ''
            g, a, v = sub(txt('groupId')), sub(txt('artifactId')), sub(txt('version'))
            if txt('type') == 'pom' and txt('scope') == 'import' and v and not v.startswith('${'):
                bdata, _ = get_pom(g, a, v)
                if bdata:
                    _, bmanaged, _, _ = parse_pom(bdata, depth + 1)
                    managed.update(bmanaged)
            elif g and a and v and not v.startswith('${'):
                managed[(g, a)] = v
    packaging = (root.findtext('m:packaging', 'jar', NS) or 'jar').strip()
    deps = []
    de = root.find('m:dependencies', NS)
    if de is not None:
        for dep in de.findall('m:dependency', NS):
            def txt(t, dep=dep):
                el = dep.find(f'm:{t}', NS)
                return (el.text or '').strip() if el is not None and el.text else ''
            scope = txt('scope') or 'compile'
            if scope in ('test', 'provided', 'system') or txt('optional') == 'true':
                continue
            g, a, v = sub(txt('groupId')), sub(txt('artifactId')), sub(txt('version'))
            if not v or v.startswith('${'):
                v = managed.get((g, a), '')
            v = v.strip('[]')
            if g and a and v and not v.startswith('${') and ',' not in v:
                deps.append((g, a, v))
    return packaging, managed, props, deps

# highest-version-wins BFS
selected = {}
queue = list(ROOTS)
packaging_of = {}
base_of = {}
while queue:
    g, a, v = queue.pop(0)
    cur = selected.get((g, a))
    if cur is not None and vkey(cur) >= vkey(v):
        continue
    selected[(g, a)] = v
    data, base = get_pom(g, a, v)
    if data is None:
        print('POM FAIL', g, a, v)
        continue
    packaging, _, _, deps = parse_pom(data)
    packaging_of[(g, a)] = packaging
    base_of[(g, a)] = base
    for dg, da, dv in deps:
        queue.append((dg, da, dv))

print('selected', len(selected))
for (g, a), v in sorted(selected.items()):
    print(f'{g}:{a}:{v} ({packaging_of.get((g,a))})')

def dl(item):
    (g, a), v = item
    packaging = packaging_of.get((g, a), 'jar')
    ext = 'aar' if packaging == 'aar' else 'jar'
    fname = f'{a}-{v}.{ext}'
    dest = os.path.join(OUT, fname)
    if os.path.exists(dest):
        return fname + ' cached'
    base = base_of.get((g, a))
    if not base:
        return fname + ' NO BASE'
    try:
        data = fetch(f'{base}/{fname}')
        open(dest, 'wb').write(data)
        return fname
    except Exception as e:
        return fname + ' FAIL ' + str(e)

with ThreadPoolExecutor(8) as ex:
    for r in ex.map(dl, sorted(selected.items())):
        print(r)
