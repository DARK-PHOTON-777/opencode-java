#!/usr/bin/env bash
# Run the CLI: compiles main sources to out/ if absent, then launches opencode.cli.Main.
# Requires a JDK 21 on PATH (use the devcontainer if the host has none):
#   podman run --rm -it --userns=keep-id -v "$PWD":/work:z -w /work opencode-java-dev bash scripts/run.sh --dir . -p "hi"
set -euo pipefail
cd "$(dirname "$0")/.."
[ -d libs ] || bash scripts/fetch-deps.sh
if [ ! -f out/opencode/cli/Main.class ]; then
  mkdir -p out
  javac --release 21 -cp "libs/*" -d out $(find effect4j/src packages/*/src -name '*.java')
fi
exec java -cp "out:libs/*" opencode.cli.Main "$@"
