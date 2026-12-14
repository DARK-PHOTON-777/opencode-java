#!/usr/bin/env bash
# Download the Java libraries we build against into ./libs (plain javac, no build tool).
# Idempotent: skips a jar that is already present.
set -euo pipefail

cd "$(dirname "$0")/.."
mkdir -p libs
cd libs

REPO="https://repo1.maven.org/maven2"

# group/path                                          artifact                         version
deps=(
  "com/fasterxml/jackson/core/jackson-databind        jackson-databind                 2.18.2"
  "com/fasterxml/jackson/core/jackson-core            jackson-core                     2.18.2"
  "com/fasterxml/jackson/core/jackson-annotations     jackson-annotations              2.18.2"
  "org/yaml/snakeyaml                                  snakeyaml                        2.3"
  "org/assertj/assertj-core                            assertj-core                     3.26.3"
  "org/junit/platform/junit-platform-console-standalone junit-platform-console-standalone 1.11.3"
  "com/h2database/h2                                   h2                               2.3.232"
)

for d in "${deps[@]}"; do
  # shellcheck disable=SC2086
  set -- $d
  path="$1"; art="$2"; ver="$3"
  jar="${art}-${ver}.jar"
  if [[ -f "$jar" ]]; then
    echo "  have  $jar"
    continue
  fi
  url="${REPO}/${path}/${ver}/${jar}"
  echo "  fetch $jar"
  curl -fsSL -o "$jar" "$url"
done

echo "libs/:"
ls -1 *.jar
