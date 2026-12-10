# m11-provider status

Batch: provider entrypoints and OpenAI-compatible hosts (provider.ts, provider-package.ts, providers/openai-compatible*,
providers/open-responses-options.ts, providers/openai-options.ts, route/transport/http.ts). The file list came from the
task, not from port/m10-batches.json (no m11 entry there). No git commits made. Sibling files untouched.

Build: javac over tracked effect4j + tracked packages/{schema,util,ai,core}/src + the files below. Sibling protocol classes
not on disk yet were replaced by throwaway stubs outside the repo (see "Sibling gaps"). Compiles; the two enabled tests
pass; the other test cases are skipped by @Disabled.

## Source files

opencode/packages/ai/src/provider.ts | packages/ai/src/Provider.java | partial | make(Input) -> settings -> Instance; apiKey; entrypoint(provider[, apiName]); Instance accessors (model/image/video/embedding/decision/speech/transcription); bind/credential/select/bundled ported. Type-level machinery erased. Gap: Effect `Config` apiKey is not supported (no effect4j Config), so only string, Redacted and false are accepted (stub:effect-config). The per-identity env-source cache is not kept (pure values, same result).
opencode/packages/ai/src/provider-package.ts | packages/ai/src/ProviderPackage.java | done | Settings is Map<String,Object> (flat); Definition record; Model functional interface. Arguments tuple erased (null settings = none).
opencode/packages/ai/src/providers/openai-compatible.ts | packages/ai/src/providers/OpenAICompatible.java | done | openaiCompatible(settings) + model entrypoint; baseURL required (ProviderConfigurationError); auth apiKey([]); decision API gets compatibility mediaInput=root. Depends on sibling APIs OpenAIImages, OpenAIEmbeddings, OpenAISpeech, OpenAITranscription, SystemOne (see gaps). `with({})` is the identity, so the API is used as built.
opencode/packages/ai/src/providers/openai-compatible-responses.ts | packages/ai/src/providers/OpenAICompatibleResponses.java | done | language API OpenResponses.API with statelessResponses options; baseURL optional. Uses OpenResponses.API (the existing Java name; upstream is `api`).
opencode/packages/ai/src/providers/open-responses-options.ts | packages/ai/src/providers/OpenResponsesOptions.java | done | statelessResponses constant; the OpenResponsesOptionsInput type is type-only (Map at call sites).
opencode/packages/ai/src/providers/openai-options.ts | packages/ai/src/providers/OpenAIOptions.java | done | gpt5DefaultOptions, openAIDefaultOptions; openAINativeOptions/definedEntries private as upstream. Input is Map<String,Object>. Advanced contextManagement/reasoningMode/reasoningContext are opaque (sibling OpenAIResponses records not on disk; no logic reads them).
opencode/packages/ai/src/providers/openai-compatible/responses.ts | packages/ai/src/providers/openaicompatible/Responses.java | done | re-export delegates to OpenAICompatibleResponses (openaiCompatibleResponses, model).
opencode/packages/ai/src/route/transport/http.ts | packages/ai/src/route/transport/HttpTransport.java | done | existing file reconciled, not duplicated; no change needed; compiles. Covers HttpPrepared, jsonRequestParts, HttpJsonInput/Patch/Transport, httpJson, sseJson (as SSE_JSON_ID + sseJsonWith).

## Tests

opencode/packages/ai/test/provider.test.ts | packages/ai/test/ProviderTest.java | partial(12 disabled) | 12 @Test, same titles, same describe groups (Provider.make 7, cloud providers 4, Api.make 1). All 12 disabled: 3 bodies translated and waiting on sibling APIs (builds models, fails with AIError, sends every other key) plus 1 whose option assertions are written inside a disabled HTTP case; 6 wait on the HTTP harness; 4 cloud + compaction wait on later provider packages (bodies not translated).
opencode/packages/ai/test/provider-package.test.ts | packages/ai/test/ProviderPackageTest.java | partial(25 disabled) | 27 @Test, same titles, same describe groups (entrypoints 23, settings 4). Enabled and passing: "maps OpenAI-compatible Responses settings onto the executable model", "requires an OpenAI-compatible base URL when the model is made". The other 25 need later provider packages; bodies not translated.

## Verification

- Compiled with the tracked tree plus the new files and stubs; no errors.
- JUnit (console launcher): ProviderPackageTest + ProviderTest: 39 found, 2 run and passing, 37 skipped.
- Scratch smoke check (outside the repo): OpenAI-compatible host at http://localhost:11434/v1 builds with apiKey:false (auth None), with a key (Key), and with no key (Env, fails at send time with a missing-credential error, as upstream). A missing baseURL throws ProviderConfigurationError "OpenAI-compatible providers require a baseURL". Media, embedding, decision and named-API entrypoints build; an unknown API name throws UnsupportedOperationError.

## Sibling gaps (to resolve when siblings land)

- OpenAICompatible.java needs `opencode.ai.protocols.OpenAIImages.api`, `OpenAISpeech.api`, `OpenAITranscription.api` (Api.Media), `SystemOne.api` (Api.Decision). OpenAIEmbeddings.api exists in-flight (untracked) and was used as-is. Until these land, OpenAICompatible.java and the test files do not compile.
- ProviderTest needs `opencode.ai.protocols.OpenAIResponses.api` (Api.Http) and `OpenAIImages.api`, `SystemOne.api`. Its `local` fixture is built at class init.
- Naming: OpenResponses exposes `API` (not `api` as upstream); OpenAICompatibleResponses uses `OpenResponses.API`.
- Model fields convention: Provider builds language models with flat fields (api, options, capabilities, compatibility, limits, cost, modalities), matching CachePolicy, EffortUpdates and MediaModel. ToolUpdates reads fields.get("language") as Model.LanguageFields, so it disagrees; Model.java's doc says "keyed by kind". Owner must pick one.
- Options.RequestOptions is flat (headers/body/native_ directly), so upstream `options.http.headers` is `options.headers()` here.
- Test harness gaps (none in Java): test/lib/http.ts (dynamicResponse, observe), test/lib/env.ts (inProcessEnv), test/lib/effect.ts. Needed by 6 ProviderTest cases plus the Api.make case.
- effect4j has no Config type (needed for the Config apiKey branch).
