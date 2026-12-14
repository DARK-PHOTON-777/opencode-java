#!/usr/bin/env python3
"""Function-level coverage of the port, committed files only -> port/FUNCTION_COVERAGE.md.
An upstream exported function/const/class counts as covered when the same-path Java file names it.
That is a presence check: it cannot tell a faithful body from a stub."""
import re, subprocess, pathlib, collections
root = pathlib.Path(__file__).resolve().parent.parent
up = root / "opencode/packages"
tracked = set(subprocess.run(["git", "ls-files", "packages"], cwd=root, capture_output=True, text=True).stdout.split())
lower = {t.lower(): t for t in tracked}
EXPORT = re.compile(r'^export\s+(?:default\s+)?(?:declare\s+)?(?:async\s+)?(?:abstract\s+)?(?:function\*?|const|let|class)\s+([A-Za-z_$][\w$]*)', re.M)

def jpath(pkg, sub, rest):
    p = pathlib.PurePosixPath(rest)
    name = "".join(w[:1].upper() + w[1:] for w in re.split(r"[-.]", p.stem) if w)
    return lower.get(f"packages/{pkg}/{sub}/{p.parent}/{name}.java".replace("/./", "/").lower().replace("-", ""))

rows, stubs = [], []
for pkg in ("schema", "util", "ai", "core", "cli", "tui", "server", "protocol", "client"):
    total = have = fns = hit = 0
    for f in sorted((up / pkg / "src").rglob("*.ts*")):
        rel = str(f.relative_to(up / pkg / "src"))
        if f.name.endswith(".d.ts") or ".test." in f.name:
            continue
        total += 1
        names = set(EXPORT.findall(f.read_text(errors="ignore")))
        fns += len(names)
        j = jpath(pkg, "src", rel)
        if not j:
            continue
        have += 1
        text = (root / j).read_text(errors="ignore")
        words = set(re.findall(r"[A-Za-z_$][\w$]*", text))
        hit += sum(1 for n in names if n in words or n + "_" in words)
        if "UnsupportedOperationException" in text:
            stubs.append(j)
    rows.append((pkg, total, have, fns, hit))

tests = []
for pkg in ("schema", "util", "ai", "core"):
    cases = 0
    for d in ("test", "src"):
        for f in (up / pkg / d).rglob("*.test.ts*"):
            cases += len(re.findall(r'^\s*(?:[\w.]*[Ii]t|test)(?:\.(?:live|effect))?(?:\.\w+\(.*?\))?\(\s*(?=["\'`]|$)', f.read_text(errors="ignore"), re.M))
    n = off = 0
    for j in tracked:
        if j.startswith(f"packages/{pkg}/test/") and j.endswith(".java"):
            t = (root / j).read_text(errors="ignore")
            n += len(re.findall(r"@(?:Test|TestFactory|ParameterizedTest)\b", t))
            off += len(re.findall(r"@Disabled\b\(", t))
    tests.append((pkg, cases, n, off))

pct = lambda a, b: f"{100 * a // b}%" if b else "-"
out = ["# Function and test coverage (committed code)", "",
       "Function = exported function, const or class. Presence by name only; stubs count as present.", "",
       "| package | files | files ported | exports | exports present |", "|---|---|---|---|---|"]
out += [f"| {p} | {t} | {h} ({pct(h, t)}) | {f} | {x} ({pct(x, f)}) |" for p, t, h, f, x in rows]
out += ["", "| package | upstream test cases | Java test methods | disabled |", "|---|---|---|---|"]
out += [f"| {p} | {c} | {n} | {o} |" for p, c, n, o in tests]
out += ["", f"Ported files that contain an `UnsupportedOperationException`: {len(stubs)}", ""]
out += [f"- {s}" for s in stubs]
(root / "port/FUNCTION_COVERAGE.md").write_text("\n".join(out) + "\n")
print("\n".join(out[:out.index(f"Ported files that contain an `UnsupportedOperationException`: {len(stubs)}") + 1]))
