#!/usr/bin/env bash
# Runs once after the container is created. Verifies the toolchain and
# downloads the Java dependency jars (we build with plain javac, no Gradle/Maven).
set -euo pipefail

echo "=== toolchain ==="
echo -n "java : "; java -version 2>&1 | head -1
echo -n "javac: "; javac -version 2>&1
echo -n "git  : "; git --version
echo -n "node : "; node --version
echo -n "bun  : "; bun --version 2>/dev/null || echo "(bun not on PATH yet — open a new shell)"
echo -n "rg   : "; rg --version | head -1

echo
echo "=== fetching Java deps into ./libs ==="
bash scripts/fetch-deps.sh || echo "WARN: dependency fetch failed (network?). Re-run: bash scripts/fetch-deps.sh"

echo
echo "Done. JDK 21 + bun + node + ripgrep ready."
