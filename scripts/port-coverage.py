#!/usr/bin/env python3
"""Coverage of the faithful port. Usage:
  port-coverage.py                    -> port/COVERAGE.md (per package/folder: upstream files vs Java files)
  port-coverage.py --needed <root.ts>... -> missing files in the dependency closure of the roots (uses port/tiers.json)
"""
import json, re, sys, pathlib, collections
root = pathlib.Path(__file__).resolve().parent.parent
d = json.load(open(root/"port/tiers.json"))
info = {it["file"]: it for t, its in d["tiers"].items() for it in its}
def jpath(f):
    pkg, rest = f.split("/src/", 1)
    p = pathlib.PurePosixPath(rest)
    name = "".join(w[:1].upper()+w[1:] for w in re.split(r"[-.]", p.name[:-3]) if w)
    return root/"packages"/pkg/"src"/p.parent/(name+".java")
_cache = {}
def have(f):
    j = jpath(f)
    if j.exists(): return True
    d = j.parent
    if d not in _cache:
        _cache[d] = {x.name.lower() for x in d.iterdir()} if d.exists() else set()
    return j.name.lower() in _cache[d]
def clo(roots):
    seen=set(); st=list(roots)
    while st:
        f=st.pop()
        if f in seen: continue
        seen.add(f); st.extend(info[f]["deps"])
    return seen
if len(sys.argv) > 1 and sys.argv[1] == "--needed":
    c = clo(sys.argv[2:]); miss = sorted(f for f in c if not have(f))
    print(f"closure {len(c)} files, missing {len(miss)}, {sum(info[f]['lines'] for f in miss)} lines")
    for f in miss: print(f"{info[f]['lines']:5d} {f}")
    sys.exit()
rows = collections.defaultdict(lambda: [0, 0, 0, []])
for f, it in info.items():
    pkg, rest = f.split("/src/", 1)
    parts = rest.split("/")
    folder = pkg + "/" + (parts[0] if len(parts) > 1 else "(root)")
    r = rows[folder]; r[0] += 1; r[2] += it["lines"]
    if have(f): r[1] += 1
    else: r[3].append(f)
out = ["# Port coverage (upstream src files with a same-path Java file)\n",
       "| folder | upstream | ported | missing | missing lines |", "|---|---|---|---|---|"]
for k in sorted(rows):
    u, h, l, m = rows[k]
    ml = sum(info[x]["lines"] for x in m)
    out.append(f"| {k} | {u} | {h} | {u-h} | {ml} |")
out.append("\n## Missing files by folder\n")
for k in sorted(rows):
    if rows[k][3]:
        out.append(f"### {k}\n" + "\n".join(f"- {x.split('/src/',1)[1]} ({info[x]['lines']})" for x in sorted(rows[k][3])) + "\n")
(root/"port/COVERAGE.md").write_text("\n".join(out))
tu = sum(r[0] for r in rows.values()); th = sum(r[1] for r in rows.values())
print(f"total {th}/{tu}"); print("\n".join(out[:2+2+len(rows)]))
