#!/usr/bin/env python3
"""Usage: port-closure.py <root.ts> ... ; prints the transitive dependency closure (from port/tiers.json) by tier."""
import json, sys, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
d = json.load(open(root/"port/tiers.json"))
info = {}; tier_of = {}
for t, items in d["tiers"].items():
    for it in items: info[it["file"]] = it; tier_of[it["file"]] = int(t)
done = set()
for p in (root/"port/status").glob("t0-*.src.md"): pass
seen = set(); stack = list(sys.argv[1:])
missing = [r for r in stack if r not in info]
if missing: print("unknown roots:", missing); sys.exit(1)
while stack:
    f = stack.pop()
    if f in seen: continue
    seen.add(f); stack.extend(info[f]["deps"])
by = {}
for f in seen: by.setdefault(tier_of[f], []).append(f)
tot = 0
for t in sorted(by):
    n = sum(info[f]["lines"] for f in by[t]); tot += n
    print(f"tier {t}: {len(by[t])} files {n} lines")
print("TOTAL", len(seen), "files", tot, "lines")
if "--list" in sys.argv: pass
json.dump(sorted(seen), open(root/"port/closure.json", "w"), indent=0)
