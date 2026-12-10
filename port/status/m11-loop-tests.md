# m11 loop / tool-runtime tests

Upstream tests are translated case for case with the same titles (@DisplayName). Counts: 55 cases, 25 pass, 0 fail, 30 disabled.
Compile/run: sourcepath-staged build (roots = the files below). No git commit.

<opencode/packages/ai/test/loop-steps.test.ts | packages/ai/test/LoopStepsTest.java | done | 9/9 pass. LanguageModel api (OpenAIChat.api) omitted: protocol not compiled yet; no assertion reads it.>
<opencode/packages/ai/test/loop.test.ts | packages/ai/test/LoopTest.java | partial(4 disabled) | 19 cases (ai.loop 14, ai.collect 5); 15 pass. Disabled: Promise tools (needs promise-api.ts + Schema JSON), schema-answer tool forced (needs Schema JSON), decoded object with schema (needs Schema JSON), lazy tool-input-delta input read (Java records read eagerly).>
<opencode/packages/ai/test/tool-runtime.test.ts | packages/ai/test/ToolRuntimeTest.java | partial(26 disabled) | 27 cases; 1 pass (dispatch namespacing). Other 26 drive the protocol routes (scripted HTTP, test/lib/tool-runtime.ts) or use Effect Schema outputs; kept disabled. Disabled reason labels are assigned by keyword heuristic, so check each one when enabling.>
<opencode/packages/ai/src/test-ai.ts | packages/ai/src/TestAi.java | done | make() for text ops; media/decision/embedding groups die "not implemented in this test".>
<opencode/packages/ai/src/testing.ts | packages/ai/src/Testing.java | partial | Controls push/always/serve/requests/wait, queue + fallback, layer; compact supports CompactionResponse only. gate() not ported (needs effect4j Latch). wait() fails instead of blocking.>
<opencode/packages/ai/src/text.ts (loop) | packages/ai/src/Text.java | fixed | Bug fixed: loop() did not pass its tools to prepare, so duplicate tool names were not rejected (upstream prepare({...rest, tools})).>

Gaps / shim:
- No Effect Schema -> JSON Schema generator (Tool.toJsonSchema throws). Tests use JSON Schema maps for incidental tool schemas.
- No effect4j Latch (TestLLM.gate).
- No PromiseAPI (promise-api.ts) port.
- Not in this list (not run): tool-standard-schema.test.ts (zod/valibot), tool-schema-projection.test.ts (protocols), tool-updates.test.ts (protocols/providers), tool-history.test.ts (tool-history.ts).
