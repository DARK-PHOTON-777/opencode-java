#!/usr/bin/env python3
"""Dependency-tier manifest for the faithful port. Writes port/tiers.json.
Nodes = upstream src .ts files of schema/util/ai/core; edges = relative or @opencode/<pkg>[/path] imports.
Tier 0 = no intra-set deps; cycles are collapsed (SCC) and share a tier."""
import re, json, sys, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
up = root / "opencode/packages"
PK = ["schema", "util", "ai", "core"]
files = {}
for p in PK:
    for f in (up/p/"src").rglob("*.ts"):
        if "node_modules" in f.parts or f.name.endswith(".d.ts"): continue
        files[f.resolve()] = f
imp = re.compile(r'(?:from|import)\s*\(?\s*"([^"]+)"')
def resolve(src, spec):
    cands = []
    if spec.startswith("."):
        b = (src.parent / spec)
    elif spec.startswith("@opencode/"):
        parts = spec[len("@opencode/"):].split("/", 1)
        if parts[0] not in PK: return None
        sub = parts[1] if len(parts) > 1 else "index"
        b = up/parts[0]/"src"/sub
    else: return None
    s = str(b)
    s = re.sub(r"\.(js|ts)$", "", s)
    for c in (s+".ts", s+"/index.ts"):
        r = pathlib.Path(c).resolve()
        if r in files: return r
    return None
g = {f: set() for f in files}
for f in files:
    for m in imp.finditer(f.read_text(errors="ignore")):
        r = resolve(f, m.group(1))
        if r and r != f: g[f].add(r)
# Tarjan SCC
sys.setrecursionlimit(100000)
idx, low, on, st, comp, n = {}, {}, set(), [], {}, [0]
def sc(v):
    idx[v]=low[v]=n[0]; n[0]+=1; st.append(v); on.add(v)
    for w in g[v]:
        if w not in idx: sc(w); low[v]=min(low[v],low[w])
        elif w in on: low[v]=min(low[v],idx[w])
    if low[v]==idx[v]:
        c=[]
        while True:
            w=st.pop(); on.discard(w); c.append(w)
            if w==v: break
        cid=idx[v]
        for w in c: comp[w]=cid
for v in list(g):
    if v not in idx: sc(v)
cd = {}
for v in g:
    cd.setdefault(comp[v], set())
    for w in g[v]:
        if comp[w]!=comp[v]: cd[comp[v]].add(comp[w])
tier = {}
def t(c):
    if c in tier: return tier[c]
    tier[c] = 0 if not cd[c] else 1+max(t(d) for d in cd[c])
    return tier[c]
for c in cd: t(c)
def rel(f): return str(f.relative_to(up))
tests = {}
for p in PK:
    for d in ("test","src"):
        for f in (up/p/d).rglob("*.test.ts"):
            if "node_modules" not in f.parts: tests.setdefault(p,[]).append(rel(f))
out = {"tiers": {}, "tests": tests}
for f in files:
    out["tiers"].setdefault(tier[comp[f]], []).append({"file": rel(f), "lines": len(f.read_text(errors="ignore").splitlines()), "deps": sorted(rel(d) for d in g[f])})
for k in out["tiers"]: out["tiers"][k].sort(key=lambda x: x["file"])
(root/"port").mkdir(exist_ok=True)
(root/"port/tiers.json").write_text(json.dumps(out, indent=1))
for k in sorted(out["tiers"]):
    ls = sum(x["lines"] for x in out["tiers"][k]); print(f"tier {k}: {len(out['tiers'][k])} files, {ls} lines")
print("test files:", {p: len(v) for p, v in tests.items()})
