#!/usr/bin/env bash
# Build dist/opencode.jar (+ dist/lib/*.jar) so the CLI runs on any JDK 21 with no build tool:
#   java -cp "dist/opencode.jar:dist/lib/*" opencode.cli.Main --dir . 
set -euo pipefail
cd "$(dirname "$0")/.."
[ -d libs ] || bash scripts/fetch-deps.sh
rm -rf out-dist dist && mkdir -p out-dist dist/lib
javac --release 21 -nowarn -cp "libs/*" -d out-dist $(find effect4j/src packages/*/src -name '*.java')
jar --create --file dist/opencode.jar --main-class opencode.cli.Main -C out-dist .
cp libs/jackson-*.jar libs/snakeyaml-*.jar dist/lib/
printf '#!/usr/bin/env bash\nD="$(cd "$(dirname "$0")" && pwd)"\nexec java -cp "$D/opencode.jar:$D/lib/*" opencode.cli.Main "$@"\n' > dist/opencode
chmod +x dist/opencode
# Windows launcher: the same command as dist/opencode, with CRLF line endings for cmd.exe.
printf '%s\r\n' '@echo off' 'set "D=%~dp0"' 'java -cp "%D%opencode.jar;%D%lib\*" opencode.cli.Main %*' > dist/opencode.cmd
rm -rf out-dist
echo "built dist/ — copy that folder to the target machine"
