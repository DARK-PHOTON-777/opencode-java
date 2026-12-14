package opencode.ai.protocols;

import static effect4j.test.Expect.expect;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Eff;
import effect4j.Exit;
import effect4j.test.T;
import java.util.List;
import java.util.Map;
import opencode.ai.AIService;
import opencode.ai.Api;
import opencode.ai.Model;
import opencode.ai.Text;
import opencode.ai.Text.LLMRequestInput;
import opencode.ai.lib.Effect;
import opencode.ai.lib.Http;
import opencode.ai.lib.OpenAIChunks;
import opencode.ai.lib.Response;
import opencode.ai.lib.Sse;
import opencode.ai.route.Auth;
import opencode.ai.route.Client;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Finish;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events;
import opencode.ai.schema.Tools.ToolDefinitionInput;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolCallPartInput;
import opencode.ai.schema.Messages.ToolResultPartInput;
import opencode.ai.schema.Options;
import opencode.ai.schema.Tools.ToolDefinition;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of ai/test/provider/openai-chat.test.ts. 90 cases, titles verbatim, in upstream order.
 *
 * <p>Translated and enabled: "prepares OpenAI Chat payload", "replaces characters providers reject in replayed names of
 * undeclared tool calls", "omits stream usage options when compatibility disables them", "parses text and usage stream
 * fixtures", "assembles streamed tool call input", "fails HTTP provider errors before stream parsing". The other cases stay
 * {@code @Disabled} with their bodies pending.
 */
class OpenAIChatTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  /** Upstream {@code model}: gpt-4o-mini on the Chat API at a test host, with a bearer key. */
  static Model model() {
    Api.Http api = opencode.ai.protocols.OpenAIChat.api.with(new Api.LanguagePatch(
        "https://api.openai.test/v1/", null, "openai", Auth.bearer("test"), null, null, null, null));
    return opencode.ai.lib.Model.languageModel("gpt-4o-mini", "openai", api);
  }

  /** Upstream {@code request}: a system prompt and "Say hello.", maxTokens 20, temperature 0. */
  static LLMRequest request() {
    return Text.request(new LLMRequestInput(model(), "You are concise.", null, null, null, null, null, "Say hello.",
        null, new Options.GenerationOptionsFields(20.0, 0.0, null, null, null, null, null, null), null, null, null,
        null));
  }

  /** The prepared transport body as a plain map (upstream {@code prepared.body}). */
  static Map<String, Object> bodyOf(Map<String, Object> prepared) {
    return JSON.convertValue(prepared.get("body"), Map.class);
  }

  /** Upstream {@code prepared.body.messages[index]}. */
  @SuppressWarnings("unchecked")
  static Map<String, Object> messageAt(Map<String, Object> body, int index) {
    return ((List<Map<String, Object>>) body.get("messages")).get(index);
  }

  /** The typed error an effect fails with (upstream {@code Effect.flip}). */
  static AIError failureOf(effect4j.Effect<?, AIError> eff) {
    Exit<?, AIError> exit = T.exit(eff, Eff.current());
    if (exit instanceof Exit.Failure<?, AIError> failure) return failure.error();
    throw new AssertionError("expected the effect to fail");
  }

  /** Upstream {@code usage} in the text fixture: 5 in, 2 out, 1 cached, 2 cache writes, with the raw OpenAI payload. */
  static Usage textFixtureUsage() {
    Map<String, Object> raw = Map.of(
        "prompt_tokens", 5,
        "completion_tokens", 2,
        "total_tokens", 7,
        "prompt_tokens_details", Map.of("cached_tokens", 1, "cache_write_tokens", 2),
        "completion_tokens_details", Map.of("reasoning_tokens", 0));
    return new Usage(null, 5.0, 2.0, 2.0, 1.0, 2.0, 0.0, 7.0, null, null, null, null, null, null,
        Map.of("openai", raw));
  }

  @Test
  @DisplayName("OpenAI Chat route > prepares OpenAI Chat payload")
  void case001() {
    Effect.effect(() -> {
      Map<String, Object> prepared = Eff.await(Client.compileRequest(request()));

      expect(bodyOf(prepared)).toMatchObject(Map.of(
          "model", "gpt-4o-mini",
          "messages", List.of(
              Map.of("role", "system", "content", "You are concise."),
              Map.of("role", "user", "content", "Say hello.")),
          "stream", true,
          "stream_options", Map.of("include_usage", true),
          "store", false,
          "max_completion_tokens", 20,
          "temperature", 0));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > replaces characters providers reject in replayed names of undeclared tool calls")
  void case002() {
    Effect.effect(() -> {
      ToolCallPart invented = ToolCallPart.make(new ToolCallPartInput("call_1", "opencode.session.search", null,
          Map.of(), null, null, null, null));
      ToolCallPart declared = ToolCallPart.make(new ToolCallPartInput("call_2", "weather.get", null,
          Map.of(), null, null, null, null));
      ToolDefinition weather = ToolDefinition.make(new ToolDefinitionInput("weather.get", "Weather", Map.of("type", "object"), null, null, null,
          null));
      LLMRequest request = Text.request(new LLMRequestInput(model(), null, List.of(weather), null, null, null, null,
          null, List.of(
              Message.assistant(List.of(invented, declared)),
              Message.tool(new ToolResultPartInput(invented.id(), invented.name(), null, "unknown tool", "error",
                  null, null, null, null)),
              Message.tool(new ToolResultPartInput(declared.id(), declared.name(), null, "sunny", "text", null,
                  null, null, null))),
          null, null, null, null, null));
      Map<String, Object> prepared = Eff.await(Client.compileRequest(request));

      // A declared name stays as declared, for providers that accept it.
      expect(messageAt(bodyOf(prepared), 0)).toMatchObject(Map.of(
          "role", "assistant",
          "tool_calls", List.of(
              Map.of("id", "call_1", "function", Map.of("name", "opencode_session_search")),
              Map.of("id", "call_2", "function", Map.of("name", "weather.get")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > omits stream usage options when compatibility disables them")
  void case003() {
    Effect.effect(() -> {
      // An API that declares no capabilities gives none to the model; the change then sets only streamUsage.
      Object declared = model().language().capabilities();
      Options.Capabilities base = declared == null ? new Options.Capabilities(null, null, null, null, null, null,
          null, null, null, null, null) : (Options.Capabilities) declared;
      Model noStreamUsage = opencode.ai.lib.Model.withCapabilities(model(), new Options.Capabilities(
          base.tools(), base.reasoning(), base.cache(), base.structuredOutput(), base.temperature(), base.topP(),
          base.topK(), base.systemUpdates(), base.store(), false, base.serviceTier()));
      Map<String, Object> prepared = Eff.await(Client.compileRequest(Text.request(new LLMRequestInput(
          noStreamUsage, null, null, null, null, null, null, "Hello", null, null, null, null, null, null))));

      expect(bodyOf(prepared).containsKey("stream_options")).toBeFalse();
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > sends store only to OpenAI and Azure unless compatibility opts in")
  void case004() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > lowers chronological system updates to escaped user wrappers in order")
  void case005() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > omits empty and whitespace-only assistant messages")
  void case006() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > replays canonical reasoning as OpenAI-compatible reasoning_content")
  void case007() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > concatenates assistant text parts without adding separators")
  void case008() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > writes reasoning to a configured custom field on every assistant message")
  void case009() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves observed reasoning fields when reasoning is required")
  void case010() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > omits empty configured reasoning fields when reasoning is explicitly optional")
  void case011() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > rejects reasoning fields that conflict with assistant message fields")
  void case012() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > maps OpenAI provider options to Chat options")
  void case013() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > keeps valid Chat options when a sibling option is malformed")
  void case014() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > maps shared OpenAI options to Chat fields")
  void case015() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > maps disableParallelToolUse to parallel_tool_calls only when tools are present")
  void case016() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > maps the request prompt cache key when the compatibility flag is set")
  void case017() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > sends the cache TTL as a request option when no markers carry it")
  void case018() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > omits the prompt cache key without the compatibility flag")
  void case019() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > omits the prompt cache key when caching is disabled")
  void case020() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > maps the xAI Chat prompt cache key to conversation affinity header only")
  void case021() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > passes through custom OpenAI-compatible reasoning effort strings")
  void case022() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > adds native query params to the Chat Completions URL")
  void case023() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > uses Azure api-key header for static OpenAI Chat keys")
  void case024() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > applies serializable HTTP overlays after payload lowering")
  void case025() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > prepares assistant tool-call and tool-result messages")
  void case026() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > replays Gemini thought signatures as tool call extra content")
  void case027() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > limits OpenAI and Azure Chat tool call IDs to 40 characters")
  void case028() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves structured tool errors for the model")
  void case029() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > continues image tool results as vision input without base64 text")
  void case030() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > bridges image tool results before their synthetic user message when required")
  void case031() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > orders parallel tool responses before one aggregated vision message")
  void case032() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > aggregates consecutive tool images with a following system update")
  void case033() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > appends system updates without replacing multipart user content")
  void case034() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > passes encoded image media through without local validation")
  void case035() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves HTTP and HTTPS image URLs in user content")
  void case036() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves remote image URLs from tool results")
  void case037() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > rejects non-image media that cannot be lowered")
  void case038() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > lowers inline PDFs as file parts")
  void case039() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > moves PDFs from tool results into a follow-up user message")
  void case040() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > requires inline data for PDF files")
  void case041() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > prepares raw and data URL image media as vision input")
  void case042() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > lowers reasoning-only assistant history")
  void case043() {}

  @Test
  @DisplayName("OpenAI Chat route > parses text and usage stream fixtures")
  void case044() {
    String body = Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("role", "assistant", "content", "Hello")),
        OpenAIChunks.deltaChunk(Map.of("content", "!")),
        OpenAIChunks.deltaChunk(Map.of(), "stop"),
        OpenAIChunks.usageChunk(Map.of(
            "prompt_tokens", 5,
            "completion_tokens", 2,
            "total_tokens", 7,
            "prompt_tokens_details", Map.of("cached_tokens", 1, "cache_write_tokens", 2),
            "completion_tokens_details", Map.of("reasoning_tokens", 0))));
    Effect.testEffect(Http.fixedResponse(body)).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.text()).toBe("Hello!");
      expect(response.events()).toEqual(List.of(
          new Events.TextStart("text-0", null),
          new Events.TextDelta("text-0", "Hello", null),
          new Events.TextDelta("text-0", "!", null),
          new Events.TextEnd("text-0", null, null),
          new Finish("stop", null, "stop", textFixtureUsage(), null, null)));
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > finishes at the done sentinel without waiting for response EOF")
  void case045() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves streamed refusals as ordinary assistant text")
  void case046() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > orders metadata-only reasoning before refusal output")
  void case047() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > joins content and refusal deltas into ordinary assistant text")
  void case048() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > parses and replays OpenAI-compatible reasoning fields")
  void case049() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > does not replay reasoning details when the model declares another reasoning field")
  void case050() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > keeps replayed reasoning details when the model declares reasoning_details")
  void case051() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > keeps replayed reasoning details when the model declares no reasoning field")
  void case052() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > reports the cost the endpoint billed, which wins over the model's estimate")
  void case053() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > reads top-level reasoning tokens whether or not completion tokens include them")
  void case054() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > converts the GitHub Copilot billing beside usage to USD")
  void case055() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > drops a malformed billed cost without failing the stream")
  void case056() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > uses the configured provider metadata namespace for reasoning and usage")
  void case057() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > falls back to the selected provider for the metadata namespace")
  void case058() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > parses and replays a configured custom reasoning field")
  void case059() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves and replays reasoning details alongside scalar reasoning")
  void case060() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > uses reasoning details as display fallback without inventing a scalar replay field")
  void case061() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > drops unknown reasoning details while using scalar display text")
  void case062() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > merges Kimi summary deltas by index and replays details without the streaming index")
  void case063() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > displays Kimi summaries and replays reasoning_content when no scalar reasoning streams")
  void case064() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > strips the streaming index from previously stored Kimi details")
  void case065() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > merges consecutive OpenRouter summary deltas and replays them unmodified")
  void case066() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > uses scalar display text for signature-only reasoning details")
  void case067() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves scalar reasoning after content starts in one lifecycle")
  void case068() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > keeps one reasoning lifecycle across many content chunks")
  void case069() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves an explicitly empty reasoning details array")
  void case070() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > attaches signature-only details that arrive after content")
  void case071() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves metadata-only reasoning arriving after the finish reason")
  void case072() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > flushes details-only display reasoning when the stream ends")
  void case073() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > replays details from multiple reasoning parts in order")
  void case074() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > retains scalar replay for mixed structured reasoning parts")
  void case075() {}

  @Test
  @DisplayName("OpenAI Chat route > assembles streamed tool call input")
  void case076() {
    String body = Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("role", "assistant", "tool_calls", List.of(Map.of(
            "index", 0, "id", "call_1", "function", Map.of("name", "lookup", "arguments", "{\"query\""))))),
        OpenAIChunks.deltaChunk(Map.of("tool_calls", List.of(Map.of(
            "index", 0, "function", Map.of("arguments", ":\"weather\"}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "tool_calls"));
    LLMRequest withTool = Text.request(new LLMRequestInput(model(), "You are concise.", List.of(
        ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"), null, null, null,
        null))),
        null, null, null, null, "Say hello.", null,
        new Options.GenerationOptionsFields(20.0, 0.0, null, null, null, null, null, null), null, null, null, null));
    Effect.testEffect(Http.fixedResponse(body)).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(withTool, null));

      expect(response.events()).toEqual(List.of(
          new Events.ToolInputStart("call_1", "lookup", null, null, null),
          new Events.ToolInputDelta("call_1", "lookup", null, "{\"query\"", Map.of()),
          new Events.ToolInputDelta("call_1", "lookup", null, ":\"weather\"}", Map.of("query", "weather")),
          new Events.ToolInputEnd("call_1", "lookup", null, null),
          new Events.ToolCall("call_1", "lookup", null, Map.of("query", "weather"), null, null),
          new Finish("tool-calls", null, "tool_calls", null, null, null)));
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > preserves Gemini thought signatures on streamed parallel tool calls")
  void case077() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > keeps extra content that arrives before the tool identity")
  void case078() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > does not finalize streamed tool calls when content is filtered")
  void case079() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > does not finalize streamed tool calls when output is truncated")
  void case080() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > maps unknown finish reasons to unknown and keeps the raw value")
  void case081() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > ignores empty identity fields on later tool call deltas")
  void case082() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > buffers tool call deltas until the function name arrives")
  void case083() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > fails when a buffered tool call never receives a function name")
  void case084() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > finalizes a streamed tool call when the provider ends without a finish reason")
  void case085() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > fails on malformed stream events")
  void case086() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > surfaces transport errors that occur mid-stream")
  void case087() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > surfaces transport errors before the first stream frame")
  void case088() {}

  @Test
  @DisplayName("OpenAI Chat route > fails HTTP provider errors before stream parsing")
  void case089() {
    Effect.testEffect(Http.fixedResponse(
        "{\"error\":{\"message\":\"Bad request\",\"type\":\"invalid_request_error\"}}",
        new Http.Init(400, Map.of("content-type", "application/json")))).effect(() -> {
      AIError error = failureOf(AIService.TAG.use(ai -> ai.generate().apply(request(), null)));

      expect(error.reason()._tag()).toBe("InvalidRequest");
      expect(error.getMessage()).toBe("Bad request");
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI Chat route > short-circuits the upstream stream when the consumer takes a prefix")
  void case090() {}

}
