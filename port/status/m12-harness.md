# m12-harness status

Batch: shared AI test harness (ai/test/lib) and its first proof, the OpenAI Chat route tests. No git commits. Build and run
with the command from the task (javac over all tracked trees, then JUnit console).

Run note: the class is `opencode.ai.protocols.OpenAIChatTest` (test/provider/ files all declare `package opencode.ai.protocols`,
matching their subject). The task's `--select-class opencode.ai.provider.OpenAIChatTest` does not resolve.

## Source rows (opencode/packages/ai/test/lib)

opencode/packages/ai/test/lib/effect.ts | packages/ai/test/lib/Effect.java | done | effect/effect()/live() run a body through T.effect/T.live; testEffect(layer) builds the layer in a fresh Scope and runs the body with its services. No TestClock/TestConsole (effect4j has no equivalent; see gaps).
opencode/packages/ai/test/lib/env.ts | packages/ai/test/lib/Env.java | partial | withProcessEnv(env, effect) works through Auth.ENV (the route layer's env reference), so Auth.config sees the overrides. inProcessEnv(...) dies with UnsupportedOperationException: the JVM cannot mutate System.getenv, and code that reads System.getenv directly is not overridden.
opencode/packages/ai/test/lib/http.ts | packages/ai/test/lib/Http.java | done (deviations) | handlerLayer, dynamicResponse, fixedResponse, scriptedResponses, truncatedStream, runtimeLayer, noHttp, observe, json, handlerFetch, SystemError. Handler is direct style (returns Http.Response, throws = transport failure) instead of Effect. settle needs TestClock: not ported.
opencode/packages/ai/test/lib/sse.ts | packages/ai/test/lib/Sse.java | done | sseEvents, sseNamedEvent, sseRaw (Jackson for non-string chunks).
opencode/packages/ai/test/lib/response.ts | packages/ai/test/lib/Response.java | done | protocolStream (AIService.TAG stream), generateResponse (LLMResponse.fromEvents, dies without finish), expectUsage.
opencode/packages/ai/test/lib/openai-chunks.ts | packages/ai/test/lib/OpenAIChunks.java | done | deltaChunk, usageChunk, finishChunk, toolCallChunk (ordered maps, null kept).
opencode/packages/ai/test/lib/model.ts | packages/ai/test/lib/Model.java | done | bind(api, provider, id, transport) for media/decision/embedding APIs; languageModel(id, provider, api) is the test-side LanguageModel.make (mirrors the fields Provider sets); withCapabilities(model, caps) is LanguageModel.update for capabilities.
opencode/packages/ai/test/lib/tool-runtime.ts | packages/ai/test/lib/ToolRuntime.java | done | runTools(RunOptions{request, tools, maxSteps}) with stepState, appendText, addUsage ported from the upstream helper.
opencode/packages/ai/test/lib/image.ts | - | skip:excluded by batch brief | not ported
opencode/packages/ai/test/lib/queued-image.ts | - | skip:excluded by batch brief | not ported
opencode/packages/ai/test/lib/promise-api.ts | - | skip:excluded by batch brief | not ported

## Test rows

opencode/packages/ai/test/provider/openai-chat.test.ts | packages/ai/test/provider/OpenAIChatTest.java | partial(84 disabled) | 90 @Test, titles verbatim, same order (upstream it.effect count 90). Enabled and passing (6): prepares OpenAI Chat payload; replaces characters providers reject in replayed names of undeclared tool calls; omits stream usage options when compatibility disables them; parses text and usage stream fixtures; assembles streamed tool call input; fails HTTP provider errors before stream parsing. The other 84 stay @Disabled with their needs: reason.

## Source fixes made (bugs the translated tests exposed; compared with upstream)

- packages/ai/src/protocols/OpenAIChat.java, stepFrame: FinishDetails was built as (reason, detail = native-or-raw, raw = detail), swapping detail and raw. Upstream openai-chat.ts builds {reason, raw: native_finish_reason ?? finish_reason, detail (content_filter only)}. Now (reason, detail, raw).
- packages/ai/src/protocols/OpenAIChat.java, `protocol`: was `new Protocol.Definition<>(...)`; upstream is `Protocol.make({...})` (openai-chat.ts:1319). Without it the flatten step never ran, so undeclared tool-call names like `opencode.session.search` were sent unsanitized. Now wrapped in Protocol.make.
- packages/ai/src/route/Protocol.java, flattenRequest: flattened only the tool definitions. Upstream protocols/shared.ts flattenRequest also flattens the tool-call and tool-result names in messages (sanitizing names no tool declares, keeping declared flat names), tool-update markers (foldTools/withdrawnTools), and a forced tool choice (namespacedPaths). Ported in full. This function is shared by every protocol built with Protocol.make (Responses, Open Responses, checkpoint); the full ai test tree still passes.

## Verification

- Full tree compile (effect4j, packages/*/src, packages/ai/test): OK.
- JUnit: OpenAIChatTest 6 run, 6 passed, 84 skipped.
- Full scan of the compiled tree after the fixes: 1156 tests found, 461 successful, 0 failed, 694 skipped (@Disabled).

## Public API for test authors (package opencode.ai.lib)

- Effect: effect(Eff.Body), live(Eff.Body), testEffect(Layer) -> Harness{effect(body), live(body)}.
- Env: withProcessEnv(Map, effect4j.Effect), inProcessEnv (unsupported).
- Http: Init(status, headers) with Init.sse(), Init.headers(map); Responder; HandlerInput(request, text, respond); Handler (returns effect4j.Http.Response); Call; Observed; SystemError(code, message); observe(calls, input); json(input, value, init); handlerLayer(handler); client(handler); handlerFetch(handler); noHttp(); runtimeLayer(Layer); fixedResponse(body[, init]); dynamicResponse(handler); truncatedStream(chunks[, message]); scriptedResponses(bodies[, init]).
- Sse: sseEvents(chunks...), sseNamedEvent(event, data), sseRaw(lines...).
- OpenAIChunks: deltaChunk(delta[, finishReason]), usageChunk(usage), finishChunk(reason), toolCallChunk(id, name, args[, index]).
- Response: protocolStream(request, options), generateResponse(request, options) (Effect), expectUsage(LLMResponse).
- Model: bind(api, provider, id, transport), languageModel(id, provider, Api.Http), withCapabilities(model, caps).
- ToolRuntime: RunOptions(request, tools, maxSteps), runTools(options) -> Stream<StreamEvent, AIError>.

## Gaps that block other tests

- No TestClock / TestConsole in effect4j: upstream it.effect uses them; settle (polling with a clock) is not ported.
- Process env cannot be overridden on the JVM. Only code that reads config through Auth.ENV sees overrides.
- Handlers cannot return delayed or interrupted Effects (direct style only); tests of timeouts or stream interruption need a Effect-returning handler.
- LanguageModel.make has no public Java counterpart; Model.languageModel mirrors Provider's private code. Test authors who want a provider model should use Provider.make or Model.languageModel.
