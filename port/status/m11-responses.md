# m11-responses status

Source rows
opencode/packages/ai/src/protocols/openai-responses.ts | packages/ai/src/protocols/OpenAIResponses.java | done (compiles; not run) | Exports DEFAULT_BASE_URL, PATH, ContextManagement, ReasoningMode, ReasoningContext, protocol, httpTransport, channelTransport, transport, api. Request body is a Map; undefined fields omitted. Image tool options validated by isImageGenerationTool (manual, not Schema). reasoningEffort override uses a local withReasoningEffort copy (sibling OpenResponses.withReasoningEffort is package-private). Compaction via ResponsesCompaction.make, trigger via ResponsesCheckpoint.make.
opencode/packages/ai/src/protocols/open-responses-channel.ts | packages/ai/src/protocols/OpenResponsesChannel.java | done (compiles; not run) | Options/Prepared/Channel records; observer as ObserverState closure; WebSocket primary with HTTP SSE fallback sharing the final request. GAP: TransportExecution.http is a value, so the fallback HTTP context is not late-bound as the upstream getter is.
opencode/packages/ai/src/protocols/open-responses-continuation.ts | packages/ai/src/protocols/OpenResponsesContinuation.java | done (compiles; not run) | driver/Shape/Base/DriverInput; canonical/comparable/invariant/incremental ported. Java maps: a null value canonicalizes as JSON null (builders omit undefined keys instead of storing null).
opencode/packages/ai/src/protocols/utils/responses-checkpoint.ts | packages/ai/src/protocols/utils/ResponsesCheckpoint.java | done (compiles; not run) | make<Body>(ProtocolBody) -> TriggerCompactOperation; collector State record, onOutputItem, step. Collector ParserState comes from OpenResponses.initial with a route-name adapter.
opencode/packages/ai/src/protocols/utils/responses-compaction.ts | packages/ai/src/protocols/utils/ResponsesCompaction.java | done (compiles; not run) | Body and Response validated with effect4j Schema combinators; toMessage builds records directly. UNVERIFIED: Media.base64/url/parseDataUrl are called with null AssetOptions.
opencode/packages/ai/src/protocols/utils/responses-hosted-tools.ts | packages/ai/src/protocols/utils/ResponsesHostedTools.java | done (compiles; not run) | Definition/COMMON/stream/onDone/Override. Stream event uses Protocol.jsonEvent(OpenResponses.Event) as upstream does.

Test rows (bodies NOT translated; titles, count and @DisplayName verbatim; every case @Disabled)
opencode/packages/ai/test/provider/openai-responses.test.ts | packages/ai/test/provider/OpenAIResponsesTest.java | partial(161 disabled)

Count check: upstream it.effect count 161; Java @Test methods 161. Run: 161 found, 161 skipped, 0 failed.
Not mirrored in this batch (harness-only recorded/golden tests, not in batch src list): provider/openai-responses-websocket.recorded.test.ts, openai-responses-cache.recorded.test.ts, openai-responses-images.recorded.test.ts, explicit-compaction.test.ts.

Build: javac --release 21 over all committed effect4j/packages Java plus the six new files reports zero errors in them. Remaining errors are in committed files outside this batch: packages/ai/test/LoopTest.java (parse), GenerationTest, ToolRuntimeTest, OpenAIFreeformTest, packages/cli/src/Main.java, cli/test/MainTest, core/test/WriteEditToolTest.

Gaps and assumptions:
1. Sibling gap (m10-ai-06, not edited): OpenResponses.PROTOCOL uses the plain Event schema; upstream uses Protocol.jsonEvent(Event) for frames that arrive as JSON text. The new streams use jsonEvent; PROTOCOL should be aligned by its owner.
2. TransportExecution.http is not late-bound (see channel row).
3. Upstream route/client helpers used here are package-private in Client (authSourceOf, languageApi); replicated locally (model.fields().get("language")).
4. No sibling files edited.
