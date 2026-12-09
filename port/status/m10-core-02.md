# m10-core-02 status

## Source files
core/src/instructions/agent.ts | packages/core/src/instructions/Agent.java | partial(blocked: needs sibling m10-core-01 Index.java, not on disk; compile errors only in this file) | Index.Key/Definition/Render/make/removed names assumed
core/src/models-dev/v1.ts | packages/core/src/modelsdev/V1.java | done | pre-existing tier-0 port, reviewed only, not recompiled
core/src/v1/config/provider-options.ts | packages/core/src/v1/config/ProviderOptions.java | done | compiles
core/src/v1/config/agent.ts | packages/core/src/v1/config/Agent.java | done | normalize + KNOWN_KEYS; compiles
core/src/v1/config/mcp.ts | packages/core/src/v1/config/Mcp.java | done | compiles
core/src/v1/config/provider.ts | packages/core/src/v1/config/Provider.java | done | compiles
core/src/environment/files.ts | packages/core/src/environment/Files.java | partial | Files_ interface (name clash); readAhead is sequential (READS_AHEAD concurrency not reproduced); null = unsupported optional member
core/src/environment/host.ts | packages/core/src/environment/Host.java | stub:effect/process | ChildProcessSpawner layer not ported; unavailableSpawnerFail carries the error value
core/src/shared-cache.ts | packages/core/src/SharedCache.java | partial | loads run on caller thread (no forked single-flight); injectable clock/sleeper; get is lazy
core/src/project/schema.ts | packages/core/src/project/Schema.java | done | class named Schema (file-named), uses FQN effect4j.Schema
core/src/tool/model-policy.ts | packages/core/src/tool/ModelPolicy.java | done | takes Rec model (Model.Info)
core/src/oauth/loopback.ts | packages/core/src/oauth/Loopback.java | done | node:http -> com.sun.net.httpserver; ServerResponse -> HttpExchange; Effect.callback not used
core/src/formatter/builtins.ts | packages/core/src/formatter/Builtins.java | done | Fs/Npm/Processes are local stand-ins for FSUtil/Npm/AppProcess
core/src/filesystem/location-watcher-policy.ts | packages/core/src/filesystem/LocationWatcherPolicy.java | partial | layer() instead of node (makeLocationNode stub)
core/src/filesystem/watcher.ts | packages/core/src/filesystem/Watcher.java | partial | JDK WatchService replaces @parcel/watcher; subscribe returns Subscription queue not Stream; no testLayer; no Logger
core/src/worktree/directory.ts | packages/core/src/worktree/Directory.java | done | DirectoryUnavailableError via TaggedErr
core/src/database/drizzle/sqlite-core/effect/raw.ts | packages/core/src/database/drizzle/sqlitecore/effect/Raw.java | stub:drizzle-orm | pre-existing stub
core/src/database/drizzle/sqlite-core/effect/db.ts | packages/core/src/database/drizzle/sqlitecore/effect/Db.java | stub:drizzle-orm | all methods throw

## Test files
core/test/config/provider-options.test.ts | packages/core/test/config/ProviderOptionsTest.java | done (3/3) | not yet executed (see blocker)
core/test/config/agent.test.ts | packages/core/test/config/AgentTest.java | partial(16 disabled) | 2 live (v1 Agent.Info); 16 need ConfigAgentPlugin; counts 18 = upstream
core/test/shared-cache.test.ts | packages/core/test/SharedCacheTest.java | partial(4 disabled) | 2 live; 4 need fibers/TestClock; upstream 6
core/test/tool-model-policy.test.ts | packages/core/test/ToolModelPolicyTest.java | partial(2 disabled) | 5 live; 2 SessionContext cases disabled; upstream 7
core/test/filesystem/location-watcher-policy.test.ts | packages/core/test/filesystem/LocationWatcherPolicyTest.java | done (2/2) | not yet executed
core/test/filesystem/watcher.test.ts | packages/core/test/filesystem/WatcherTest.java | partial(17 disabled) | 1 live (missing dir); 17 need Logger/Test layer/LocationWatcher; upstream 18

## Not covered (no direct upstream test for these files, or owned by another batch)
core/test/environment.test.ts (20 cases; environment/index+local owned elsewhere), core/test/worktree.test.ts (worktree module), core/test/formatter.test.ts (formatter service), core/test/mcp/oauth.test.ts (MCP oauth), core/test/agent.test.ts (Agent service), core/test/models.test.ts and plugin/models-dev.test.ts (models catalog plugin), core/test/database-drizzle*.test.ts (drizzle batch).

## Blockers
- Compile of my files passes except instructions/Agent.java (needs sibling Index.java).
- Test execution blocked: packages/schema/src/GoRefusal.java pulls opencode.ai, and packages/ai/src currently has missing sibling classes (Speech, Transcription, Video, route, schema.Index). Errors are not in my files. Tests have not been run.
- Harness note: the shared scratchpad compile.sh was replaced by another agent; m10-core-02-*.sh scripts are private.
