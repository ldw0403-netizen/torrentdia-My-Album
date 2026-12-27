#!/usr/bin/env python3
"""Fix styleable ordering in aapt2-generated R.java files.

aapt2 link --java sorts styleable arrays by resource ID (android attrs first),
but precompiled library code (AAR classes.jar) has styleable index constants
inlined from the library's own R.txt order. Mismatch => libraries read wrong
attrs at runtime (e.g. AppCompat decor creation) and crash on launch.
AGP avoids this by generating R from AAR symbol tables; here we rewrite the
generated R.java styleable arrays + index constants to match each AAR's R.txt.
"""
import os, re, sys, glob

WORK = sys.argv[1]
GEN = os.path.join(WORK, "gen")
AAR = os.path.join(WORK, "aar")

total_fixed = 0
for d in sorted(glob.glob(os.path.join(AAR, "*"))):
    mf = os.path.join(d, "AndroidManifest.xml")
    rt = os.path.join(d, "R.txt")
    if not (os.path.exists(mf) and os.path.exists(rt)):
        continue
    m = re.search(r'package="([^"]+)"', open(mf, errors="ignore").read())
    if not m:
        continue
    pkg = m.group(1)
    rjava_path = os.path.join(GEN, pkg.replace(".", "/"), "R.java")
    if not os.path.exists(rjava_path):
        print(f"{pkg}: no generated R.java, skip")
        continue

    # Parse R.txt: styleable arrays (android attr IDs are real, app attrs are 0)
    # and index constants Name_attr -> index
    arrays = {}   # styleable name -> list of ids from R.txt
    indices = {}  # styleable name -> {attr_suffix: index}
    styleable_names = []
    for line in open(rt):
        mm = re.match(r"int\[\] styleable (\w+) \{([^}]*)\}", line)
        if mm:
            name = mm.group(1)
            ids = [x.strip() for x in mm.group(2).split(",") if x.strip()]
            arrays[name] = ids
            styleable_names.append(name)
    for line in open(rt):
        mm = re.match(r"int styleable (\w+) (\d+)\s*$", line)
        if not mm:
            continue
        full, idx = mm.group(1), int(mm.group(2))
        # longest styleable-name prefix match
        cands = [s for s in styleable_names if full.startswith(s + "_")]
        if not cands:
            continue
        sname = max(cands, key=len)
        attr = full[len(sname) + 1:]
        indices.setdefault(sname, {})[attr] = idx

    if not arrays:
        continue

    src = open(rjava_path).read()
    # attr name -> resource id from generated R.attr fields
    attr_ids = {}
    for name, val in re.findall(r"public static final int (\w+)=(0x[0-9a-fA-F]+);", src):
        attr_ids.setdefault(name, val)

    fixed = 0
    for sname, rtxt_ids in arrays.items():
        attr_by_index = {i: a for a, i in indices.get(sname, {}).items()}
        if len(attr_by_index) != len(rtxt_ids):
            print(f"{pkg}.{sname}: index count {len(attr_by_index)} != array {len(rtxt_ids)}, skip")
            continue
        new_ids = []
        ok = True
        for i in range(len(rtxt_ids)):
            attr = attr_by_index[i]
            if attr.startswith("android_"):
                rid = rtxt_ids[i]  # real android attr id
                if int(rid, 16) == 0:
                    print(f"{pkg}.{sname}[{i}] {attr}: android id 0 in R.txt")
                    ok = False
                    break
                new_ids.append(rid)
            else:
                rid = attr_ids.get(attr)
                if rid is None:
                    print(f"{pkg}.{sname}[{i}] {attr}: not in generated R.attr")
                    ok = False
                    break
                new_ids.append(rid)
        if not ok:
            continue
        # rewrite array
        arr_re = re.compile(
            r"public static final int\[\] " + re.escape(sname) + r"=\{[^}]*\};",
            re.S,
        )
        new_arr = "public static final int[] %s={%s};" % (sname, ", ".join(new_ids))
        src2, n = arr_re.subn(new_arr, src, count=1)
        if n == 0:
            print(f"{pkg}.{sname}: array not found in R.java")
            continue
        src = src2
        # rewrite index constants
        for attr, idx in indices.get(sname, {}).items():
            const_re = re.compile(
                r"(public static final int " + re.escape(sname + "_" + attr) + r"=)\d+;"
            )
            src, n = const_re.subn(r"\g<1>%d;" % idx, src, count=1)
            if n == 0:
                print(f"{pkg}.{sname}_{attr}: index constant not found")
        fixed += 1
    if fixed:
        open(rjava_path, "w").write(src)
        print(f"{pkg}: fixed {fixed} styleables")
        total_fixed += fixed

print(f"total styleables fixed: {total_fixed}")
