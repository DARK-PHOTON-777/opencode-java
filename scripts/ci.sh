#!/usr/bin/env bash
# Compile everything and run all tests with plain javac + the JUnit console jar.
# Run this INSIDE the devcontainer (it needs JDK 21). From the host:
#   podman run --rm --userns=keep-id -v "$PWD":/work:z -w /work opencode-java-dev \
#       bash -lc 'bash scripts/ci.sh'
set -euo pipefail
cd "$(dirname "$0")/.."

bash scripts/fetch-deps.sh   # idempotent: fetches only missing jars

rm -rf out && mkdir -p out

# Compile main sources: the shim + every package that has a src/ tree.
SRCS=$(find effect4j/src packages/*/src -name '*.java' 2>/dev/null || true)
if [ -n "$SRCS" ]; then
  echo "=== compile main ($(echo "$SRCS" | wc -l) files) ==="
  javac --release 21 -cp "libs/*" -d out $SRCS
fi

# Compile tests.
TESTS=$(find effect4j/test packages/*/test -name '*.java' 2>/dev/null || true)
if [ -n "$TESTS" ]; then
  echo "=== compile tests ($(echo "$TESTS" | wc -l) files) ==="
  javac --release 21 -cp "out:libs/*" -d out $TESTS
fi

JUNIT=$(ls libs/junit-platform-console-standalone-*.jar | head -1)
ASSERTJ=$(ls libs/assertj-core-*.jar | head -1)

echo "=== run tests ==="
java -jar "$JUNIT" execute \
     --class-path "out:${ASSERTJ}:$(ls libs/jackson-*.jar libs/snakeyaml-*.jar | tr '\n' ':')" \
     --scan-classpath=out \
     --disable-banner \
     --details=tree
