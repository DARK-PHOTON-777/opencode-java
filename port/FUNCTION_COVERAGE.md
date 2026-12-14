# Function and test coverage (committed code)

Function = exported function, const or class. Presence by name only; stubs count as present.

| package | files | files ported | exports | exports present |
|---|---|---|---|---|
| schema | 114 | 84 (73%) | 718 | 524 (72%) |
| util | 48 | 35 (72%) | 134 | 70 (52%) |
| ai | 292 | 95 (32%) | 1071 | 620 (57%) |
| core | 594 | 145 (24%) | 2039 | 436 (21%) |
| cli | 123 | 0 (0%) | 235 | 0 (0%) |
| tui | 319 | 0 (0%) | 881 | 0 (0%) |
| server | 72 | 0 (0%) | 143 | 0 (0%) |
| protocol | 51 | 0 (0%) | 174 | 0 (0%) |
| client | 35 | 0 (0%) | 101 | 0 (0%) |

| package | upstream test cases | Java test methods | disabled |
|---|---|---|---|
| schema | 96 | 8 | 0 |
| util | 75 | 73 | 4 |
| ai | 1640 | 886 | 557 |
| core | 4313 | 695 | 147 |

Ported files that contain an `UnsupportedOperationException`: 33

- packages/util/src/HeapSnapshot.java
- packages/util/src/runtime/ImportBun.java
- packages/ai/src/ApiInternal.java
- packages/ai/src/DecisionClient.java
- packages/ai/src/EmbeddingClient.java
- packages/ai/src/protocols/utils/GoogleADC.java
- packages/ai/src/Provider.java
- packages/ai/src/route/Executor.java
- packages/core/src/config/Host.java
- packages/core/src/database/drizzle/effectsqlite/Driver.java
- packages/core/src/database/drizzle/internal/DrizzleUtils.java
- packages/core/src/database/drizzle/sqlitecore/effect/Db.java
- packages/core/src/database/drizzle/sqlitecore/effect/Insert.java
- packages/core/src/database/drizzle/sqlitecore/effect/Raw.java
- packages/core/src/database/drizzle/sqlitecore/effect/Select.java
- packages/core/src/database/drizzle/sqlitecore/effect/Session.java
- packages/core/src/database/drizzle/sqlitecore/effect/Update.java
- packages/core/src/database/SqliteBun.java
- packages/core/src/database/SqliteNode.java
- packages/core/src/effect/websocketconstructor/WebsocketConstructorWorkerd.java
- packages/core/src/FileAccess.java
- packages/core/src/filesystem/WatcherBinding.java
- packages/core/src/image/PhotonWasmBun.java
- packages/core/src/image/PhotonWasmNode.java
- packages/core/src/Permission.java
- packages/core/src/persistentpty/BinaryWorkerd.java
- packages/core/src/plugin/Promise.java
- packages/core/src/plugin/provider/claudeagent/claude/AgentSdk.java
- packages/core/src/plugin/provider/claudeagent/claude/AgentSdkWorkerd.java
- packages/core/src/plugin/provider/claudeagent/claude/Sdk.java
- packages/core/src/plugin/provider/Databricks.java
- packages/core/src/plugin/provider/Neon.java
- packages/core/src/plugin/provider/PromptCacheKey.java
