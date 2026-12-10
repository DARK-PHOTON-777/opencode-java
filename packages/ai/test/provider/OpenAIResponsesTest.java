package opencode.ai.protocols;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of ai/test/provider/openai-responses.test.ts (describe "OpenAI Responses route"). 161 cases; bodies pending (see status file). */
class OpenAIResponsesTest {
  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > prepares OpenAI Responses target")
  void case001() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers the hosted OpenAI image generation tool")
  void case002() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers tool namespaces without flattening leaf names")
  void case003() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > flattens nested levels within a native tool namespace")
  void case004() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > defaults tool namespace descriptions")
  void case005() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects invalid hosted image generation options locally")
  void case006() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers semantic service tier options")
  void case007() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes through custom OpenAI reasoning effort strings")
  void case008() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers reasoning mode and context into the reasoning object")
  void case009() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes through custom OpenAI text verbosity strings")
  void case010() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes through provider-defined and future service tiers")
  void case011() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves function schemas")
  void case012() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > maps the canonical parallel tool setting with provider-option precedence")
  void case013() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers chronological system updates to developer messages in order")
  void case014() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > prepares one OpenAI Responses route for either transport")
  void case015() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > streams OpenAI Responses over WebSocket")
  void case016() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects out-of-order and mismatched WebSocket response events")
  void case017() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > tolerates keepalive and provider notifications before response.created")
  void case018() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > ignores untyped SSE frames")
  void case019() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues a streamed tool call with only the new tool output")
  void case020() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues a tool call from authoritative completed response output")
  void case021() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues a custom tool call from completed response output")
  void case022() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues a promoted steer after assistant output with response-only text metadata")
  void case023() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues streamed reasoning when completion re-encrypts the same item")
  void case024() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses a full request when any non-input invariant changes")
  void case025() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues with a changed max_output_tokens")
  void case026() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses a full request when max_output_tokens presence changes")
  void case027() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > stages no checkpoint for incomplete or ID-less completion")
  void case028() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > classifies explicit continuation rejection for runner-owned recovery")
  void case029() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > retries an incremental send in full when the provider rejects it without a code")
  void case030() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > shapes the incremental send with the route continuation")
  void case031() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > builds WebSocket and HTTP fallback from the same final request")
  void case032() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > sanitizes outbound WebSocket requests and HTTP fallback bodies")
  void case033() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > builds xAI WebSocket requests without OpenAI handshake headers")
  void case034() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > builds Azure WebSocket requests with v1 URLs and the route's auth header")
  void case035() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > keeps unsupported Azure endpoints and API versions on HTTP")
  void case036() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses exactly one HTTP request when no WebSocket executor is supplied")
  void case037() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > closes a direct WebSocket execution after partial consumption")
  void case038() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > terminates WebSocket control events without waiting for the socket to close")
  void case039() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > marks post-send WebSocket failures with delivery state")
  void case040() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > fails immediately when WebSocket is already closed")
  void case041() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > keeps the system code when a WebSocket fails to connect")
  void case042() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > adds native query params to the Responses URL")
  void case043() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses Azure api-key header for static OpenAI Responses keys")
  void case044() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > loads OpenAI default auth from Effect Config")
  void case045() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lets explicit auth override OpenAI default API key auth")
  void case046() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > prepares function call and function output input items")
  void case047() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves structured tool errors for the model")
  void case048() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > keeps primitive tool errors as plain text")
  void case049() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > keeps non-JSON tool errors as plain text")
  void case050() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers image tool-result content as structured input_image items")
  void case051() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers single-image tool-result content as structured input_image array")
  void case052() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers PDF tool-result content as structured input_file array")
  void case053() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes large PDF tool-result content through")
  void case054() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses standard inline file encoding for xAI PDF tool results")
  void case055() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes non-image tool-result content through as an input file")
  void case056() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers remote tool-result media URLs without base64 wrapping")
  void case057() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers Responses video by provider and preserves ordered tool results")
  void case058() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > prepares the composed native continuation request")
  void case059() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > sends the cache TTL as prompt_cache_options, or prompt_cache_retention for 24h")
  void case060() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > maps OpenAI provider options to Responses options")
  void case061() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > drops a malformed provider option without discarding its siblings")
  void case062() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > accepts the full ResponseIncludable union")
  void case063() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes forward-compatible includable values through")
  void case064() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > treats an explicit empty include as no include at all")
  void case065() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes an unknown includable value through")
  void case066() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > requests encrypted reasoning by default")
  void case067() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > requests encrypted reasoning by default for GPT-5 reasoning models")
  void case068() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lets callers opt out of the GPT-5 default include")
  void case069() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > maps the request prompt cache key")
  void case070() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > omits the prompt cache key when caching is disabled")
  void case071() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > omits the prompt cache key when capabilities disable it")
  void case072() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > parses text and usage stream fixtures")
  void case073() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > reports the cost the endpoint billed")
  void case074() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves standard refusal content as ordinary assistant text")
  void case075() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects malformed refusal events")
  void case076() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves and replays assistant message phases")
  void case077() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > routes assistant text by output index when its item id disagrees")
  void case078() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > routes interleaved function calls by output index")
  void case079() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves tool namespaces through streaming and history replay")
  void case080() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > routes reasoning summary events by output index")
  void case081() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > routes native reasoning text deltas by output index")
  void case082() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > accepts empty IDs for native reasoning text deltas")
  void case083() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > falls back to item ids when an output index was not registered")
  void case084() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects output text events without the spec-required item id")
  void case085() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > requires item ids even when their output index is known")
  void case086() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > ignores deltas without a matching output item")
  void case087() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects function argument events without the spec-required item id")
  void case088() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects reasoning events without the spec-required item id")
  void case089() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > maps incomplete response reasons")
  void case090() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > closes sequential output messages before starting the next")
  void case091() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > parses reasoning summary stream fixtures")
  void case092() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves encrypted reasoning metadata for continuation")
  void case093() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > ignores terminal reasoning output when item completion is missing")
  void case094() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > does not repeat reasoning already finalized by an output item")
  void case095() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > recovers pending function calls without reconciling terminal reasoning")
  void case096() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > streams each reasoning summary part as a separate block")
  void case097() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > concludes reasoning at implicit summary boundaries")
  void case098() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects a reasoning item that starts before the previous item ends")
  void case099() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > concludes text at implicit message boundaries")
  void case100() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > opens the tool lifecycle for a done-only function call")
  void case101() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > ignores duplicate item start events")
  void case102() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > reconciles reasoning summaries that arrive only as finals")
  void case103() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > does not duplicate reasoning finals after streamed deltas")
  void case104() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves final reasoning metadata when storage is enabled")
  void case105() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues a stateless reasoning conversation")
  void case106() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves assistant content order around reasoning items")
  void case107() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > replays complete reasoning items when storage is enabled")
  void case108() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > replays complete hosted tool items when storage is enabled")
  void case109() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > replays stateless hosted tool results as native provider items")
  void case110() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > replays OpenAI hosted tool extensions but rejects foreign and unknown items")
  void case111() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves foreign hosted tool results as portable message content when storage is enabled")
  void case112() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > does not replay hosted tool items whose result id differs from provider metadata")
  void case113() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves provider-issued item ids and removes malformed ids without dropping items")
  void case114() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > falls back to portable hosted results when stored item metadata is malformed")
  void case115() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > continues stateless hosted image generation with the generated image")
  void case116() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves foreign hosted images as portable image content when storage is enabled")
  void case117() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > joins streamed summary blocks into one continuation reasoning item")
  void case118() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > replays stateless reasoning without encrypted state")
  void case119() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > drops empty reasoning items without summary or encrypted content")
  void case120() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > assembles streamed function call input")
  void case121() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > emits only missing function arguments from the arguments done event")
  void case122() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > streams complete function arguments supplied only by the arguments done event")
  void case123() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > does not repeat function arguments already supplied by deltas")
  void case124() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses authoritative arguments done input without emitting a mismatched delta")
  void case125() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lets completed output item arguments override the arguments done event")
  void case126() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > treats empty completed output item arguments as authoritative")
  void case127() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses completed response output when output item completion is missing")
  void case128() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lets completed response output override arguments done")
  void case129() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves explicit empty arguments from completed response output")
  void case130() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > does not repeat function calls already finalized by an output item")
  void case131() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > does not finalize pending function calls from incomplete response output")
  void case132() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > finalizes a pending function call at response completion")
  void case133() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects authoritative incomplete final function arguments")
  void case134() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects incomplete function arguments when output_item.added is absent")
  void case135() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > retains function call item metadata when output_item.added is absent")
  void case136() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > decodes web_search_call as provider-executed tool-call + tool-result")
  void case137() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > decodes computer_call as provider-executed tool-call + tool-result")
  void case138() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > replays assistant media parts as portable user image input")
  void case139() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > replays hosted image results as portable content regardless of storage")
  void case140() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > preserves failed hosted tool results as portable error content")
  void case141() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > rejects malformed image generation base64")
  void case142() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > decodes code_interpreter_call as provider-executed events with code input")
  void case143() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers user image and PDF content")
  void case144() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > uses standard inline file encoding for xAI user PDFs")
  void case145() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > passes non-image user media through as an input file")
  void case146() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > lowers remote user media URLs without base64 wrapping")
  void case147() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > fails with a typed rate limit for provider error frames")
  void case148() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > falls back to error code when no message is present")
  void case149() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > falls back to error code when message is empty")
  void case150() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > surfaces response.failed details from response.error")
  void case151() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > retains the token-sharing HTTP 429 body for retry hooks")
  void case152() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > retains the token-sharing response.failed event for retry hooks")
  void case153() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > surfaces response.failed code when no nested message is present")
  void case154() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > surfaces error event details nested under response.error")
  void case155() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > surfaces error event details nested under error")
  void case156() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > accepts nullable fields in spec-compliant error events")
  void case157() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > falls back to the raw payload when error is null")
  void case158() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > classifies a detail-free error event as a transient provider failure")
  void case159() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > keeps the raw response payload when response.failed has no error payload")
  void case160() {}

  @Test
  @Disabled("needs: ai/test/lib (effect/http/sse/response harness), ai/src/providers/{openai,azure,xai,meta}.ts, ai/src/route/client.ts compileRequest, ai/src/effect.ts LanguageModel (unported)")
  @DisplayName("OpenAI Responses route > fails HTTP provider errors before stream parsing")
  void case161() {}

}
