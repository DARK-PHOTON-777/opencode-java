# m10-core-00 status

core/src/schema.ts | packages/core/src/Schema.java | done | re-exports from opencode.schema.Schema; `DeepMutable<T>` is type-only (no runtime value), not ported
core/src/skill/discovery.ts | packages/core/src/skill/Discovery.java | done | FSUtil/Global/HttpClient inlined (java.nio, java.net.http); retry kept (2 retries, exp 200ms), jitter approximated; Service tag as `Discovery.Service`; `node()` takes cache root from GlobalRoots
core/src/config/variable.ts | packages/core/src/config/Variable.java | done | jsonc-parser replaced by Jackson JSONC (error detection approximated); FSUtil read -> java.nio; logWarning carries the fields in its message; `ParseSource` = sealed PathSource/VirtualSource
core/src/shell/result.ts | packages/core/src/shell/Result.java | done | `ShellResult` namespace -> class `Result`; signal numbers hardcoded from Linux os.constants
core/src/ripgrep/binary.ts | packages/core/src/ripgrep/Binary.java | done | RipgrepBinary namespace -> class `Binary`; spawner -> ProcessBuilder, FSUtil/Global -> java.nio/GlobalRoots (`create(bin)`), HTTP -> java.net.http; Bundled/Release/PrivateExecutable/Which reused
core/src/util/git-executable.ts | packages/core/src/util/GitExecutable.java | done | `gitExecutable` is a Supplier (lazy)

core/test/skill-discovery.test.ts | packages/core/test/skill/DiscoveryTest.java | done (7/7)
core/test/shell-result.test.ts | packages/core/test/shell/ResultTest.java | done (5/5)
core/test/util/git-executable.test.ts | packages/core/test/util/GitExecutableTest.java | done (7/7)
core/test/ripgrep.test.ts | packages/core/test/ripgrep/BinaryTest.java | partial: only the `RipgrepBinary.verify` describe (2 cases); the remaining cases exercise ripgrep.ts (Ripgrep service) and belong to that module's batch

Gaps / shim notes:
- Not on disk (no Java yet): util fs-util, util global, effect app-node/app-node-platform, effect ChildProcessSpawner and HttpClient. Inlined locally in the files above rather than blocking.
- Effect.logError/logWarning take a single message string (no structured fields); upstream structured log fields are folded into the message.
- Compiled via a package-matching staging tree (scratchpad/stage), since javac -sourcepath cannot resolve the flat src/ layout; all 21 mapped tests pass.
