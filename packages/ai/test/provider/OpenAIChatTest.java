package opencode.ai.protocols;

import static effect4j.test.Expect.expect;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Eff;
import effect4j.Exit;
import effect4j.Layer;
import effect4j.Stream;
import effect4j.test.T;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.AIService;
import opencode.ai.Api;
import opencode.ai.Media;
import opencode.ai.Model;
import opencode.ai.Text.LLMRequestInput;
import opencode.ai.Text;
import opencode.ai.lib.Effect;
import opencode.ai.lib.Http;
import opencode.ai.lib.OpenAIChunks;
import opencode.ai.lib.Response;
import opencode.ai.lib.Sse;
import opencode.ai.providers.OpenAICompatible;
import opencode.ai.route.Auth;
import opencode.ai.route.Client;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Errors.InvalidProviderOutputError;
import opencode.ai.schema.Errors.TransportError;
import opencode.ai.schema.Events.Finish;
import opencode.ai.schema.Events.LLMResponse;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Events;
import opencode.ai.schema.Messages.LLMRequest;
import opencode.ai.schema.Messages.MediaPart;
import opencode.ai.schema.Messages.MediaPartInput;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.MessageInput;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Messages.ToolCallPartInput;
import opencode.ai.schema.Messages.ToolChoice;
import opencode.ai.schema.Messages.ToolResultPart;
import opencode.ai.schema.Messages.ToolResultPartInput;
import opencode.ai.schema.Options.RequestHttpOptions;
import opencode.ai.schema.Options;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolDefinitionInput;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Port of ai/test/provider/openai-chat.test.ts. 90 cases, titles verbatim, in upstream order. 83 are translated and enabled.
 * The seven that need an unported provider factory (OpenAI, Azure, xAI) stay {@code @Disabled} with the upstream path in
 * their reason.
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
    throw new AssertionError("expected the effect to fail, got " + exit);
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


  /** Upstream {@code request} as a builder: the fields {@code ai.request} takes, normalized by {@link #build}. */
  static final class Req {
    private opencode.ai.Model model = OpenAIChatTest.model();
    private Object system;
    private List<Object> tools;
    private Object toolChoice;
    private Object prompt;
    private List<Object> messages;
    private Map<String, Map<String, Object>> nativeOptions;
    private Options.GenerationOptionsFields generation;
    private Object cache;
    private String affinity;
    private Options.RequestHttpOptions http;

    Req model(opencode.ai.Model value) { this.model = value; return this; }
    Req system(Object value) { this.system = value; return this; }
    Req tools(Object... value) { this.tools = Arrays.asList(value); return this; }
    Req toolChoice(Object value) { this.toolChoice = value; return this; }
    Req prompt(Object value) { this.prompt = value; return this; }
    Req messages(Object... value) { this.messages = Arrays.asList(value); return this; }
    /** Upstream {@code native}: a flat options bag (the protocol reads it by key). */
    @SuppressWarnings("unchecked")
    Req nativeOptions(Map<String, ?> value) { this.nativeOptions = (Map<String, Map<String, Object>>) (Map<?, ?>) value; return this; }
    Req generation(Options.GenerationOptionsFields value) { this.generation = value; return this; }
    Req affinity(String value) { this.affinity = value; return this; }
    Req cache(Object value) { this.cache = value; return this; }
    Req http(Options.RequestHttpOptions value) { this.http = value; return this; }

    LLMRequest build() {
      return Text.request(new LLMRequestInput(model, system, tools, toolChoice, cache, affinity, null, prompt, messages,
          generation, nativeOptions, http, null, null));
    }
  }

  static Req req() { return new Req(); }

  /** Upstream {@code request} (the shared fixture): system "You are concise.", prompt "Say hello.", maxTokens 20, temperature 0. */
  static Req baseReq() {
    return req().system("You are concise.").prompt("Say hello.")
        .generation(new Options.GenerationOptionsFields(20.0, 0.0, null, null, null, null, null, null));
  }

  /** The compiled body of a request (upstream {@code (yield* compileRequest(request)).body}). */
  static Map<String, Object> bodyFor(LLMRequest request) {
    return bodyOf(Eff.await(Client.compileRequest(request)));
  }

  /** A JSON object literal that keeps null entries, in key order. */
  static Map<String, Object> m(Object... keyValues) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 0; i < keyValues.length; i += 2) out.put((String) keyValues[i], keyValues[i + 1]);
    return out;
  }

  /** Upstream {@code LanguageModel.update(model, { compatibility: {reasoningField, requireReasoning} })}. */
  static opencode.ai.Model withCompat(opencode.ai.Model model, String reasoningField, Boolean requireReasoning) {
    Options.LanguageModelCompatibility compat = new Options.LanguageModelCompatibility(null, reasoningField,
        requireReasoning, null, null, null, null, null, null, null, null);
    Map<String, Object> fields = new LinkedHashMap<>(model.fields());
    fields.put("compatibility", compat);
    return new opencode.ai.Model(model.kind(), model.id(), model.provider(), model.auth(), fields);
  }


  /** Upstream {@code capabilities} with only the cache set. */
  static Options.Capabilities cacheCapabilities(Object cache) {
    return new Options.Capabilities(null, null, cache, null, null, null, null, null, null, null, null);
  }

  /** Upstream {@code LanguageModel.make({ id, provider, api: OpenAIChat.api.with({ baseURL, auth }) })} for a compatible host. */
  static opencode.ai.Model compatibleModel(String baseURL) {
    return opencode.ai.lib.Model.languageModel("compatible-model", "openai",
        OpenAIChat.api.with(new Api.LanguagePatch(baseURL, null, null, Auth.bearer("test"), null, null, null, null)));
  }


  /** Upstream {@code ToolCallPart.make({ id, name, input, native })}. */
  static ToolCallPart call(String id, String name, Object input, Map<String, Map<String, Object>> nativeOptions) {
    return ToolCallPart.make(new ToolCallPartInput(id, name, null, input, null, null, nativeOptions, null));
  }

  static ToolCallPart call(String id, String name, Object input) {
    return call(id, name, input, null);
  }

  /** Upstream {@code Message.tool({ id, name, result })}; a resultType of null means JSON. */
  static Message result(String id, String name, Object result, String resultType) {
    return Message.tool(new ToolResultPartInput(id, name, null, result, resultType, null, null, null, null));
  }

  static Message result(String id, String name, Object result) {
    return result(id, name, result, null);
  }

  /** Upstream {@code encodeJson} (JSON.stringify of a value). */
  static String encodeJson(Object value) {
    try {
      return JSON.writeValueAsString(value);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Upstream {@code prepared.body.messages}. */
  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> messagesOf(Map<String, Object> body) {
    return (List<Map<String, Object>>) body.get("messages");
  }


  /** Upstream {@code LanguageModel.update(model, { compatibility })}: the compatibility object replaced whole. */
  static opencode.ai.Model withCompatibility(opencode.ai.Model model, Options.LanguageModelCompatibility compat) {
    Map<String, Object> fields = new LinkedHashMap<>(model.fields());
    fields.put("compatibility", compat);
    return new opencode.ai.Model(model.kind(), model.id(), model.provider(), model.auth(), fields);
  }

  /** A tool-result message part holding a content value of one image or file. */
  static Map<String, Object> imageFile(String uri, String mime) {
    return m("type", "file", "uri", uri, "mime", mime);
  }

  /** Upstream {@code { type: "content", value: [...] }} tool result. */
  static Map<String, Object> contentResult(Object... value) {
    return m("type", "content", "value", Arrays.asList(value));
  }

  static Map<String, Object> imageUrl(String url) {
    return m("type", "image_url", "image_url", m("url", url));
  }


  /**
   * A response body that delivers {@code text} and then keeps the connection open: a read past the data blocks, then fails.
   * Upstream's ReadableStream that is enqueued but never closed.
   */
  static java.io.InputStream streamWithoutEof(String text) {
    byte[] data = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    return new java.io.InputStream() {
      private int pos = 0;

      @Override
      public int read() throws java.io.IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n <= 0 ? -1 : one[0] & 0xff;
      }

      @Override
      public int read(byte[] buffer, int off, int len) throws java.io.IOException {
        if (pos < data.length) {
          int n = Math.min(len, data.length - pos);
          System.arraycopy(data, pos, buffer, off, n);
          pos += n;
          return n;
        }
        try {
          Thread.sleep(3000);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
        throw new java.io.IOException("the response was read past its data without ending");
      }
    };
  }

  /** Upstream {@code deltaChunk}-style reasoning part with a native bag. */
  static ReasoningPart reasoningWith(String text, Map<String, Map<String, Object>> nativeOptions) {
    return ReasoningPart.make(text, null, null, nativeOptions, null);
  }

  /** Upstream {@code { openai: { reasoningDetails: details } }} style native bag. */
  static Map<String, Map<String, Object>> openai(Map<String, Object> value) {
    return Map.of("openai", value);
  }

  static List<Object> reasoningDetails() {
    return List.of(m("type", "reasoning.text", "text", "thinking", "signature", "signed",
        "format", "anthropic-claude-v1", "index", 0));
  }

  /** The stream's text and reasoning events: upstream's {@code events.filter(type)} ids. */
  static List<String> eventIds(List<Events.StreamEvent> events, Class<?> type) {
    List<String> out = new ArrayList<>();
    for (Events.StreamEvent event : events) {
      if (!type.isInstance(event)) continue;
      if (event instanceof Events.TextStart start) out.add(start.id());
      else if (event instanceof Events.TextEnd end) out.add(end.id());
    }
    return out;
  }


  /** Upstream {@code LanguageModel.update(model, { [key]: value })}: one field of the model replaced. */
  static opencode.ai.Model withField(opencode.ai.Model model, String key, Object value) {
    Map<String, Object> fields = new LinkedHashMap<>(model.fields());
    fields.put(key, value);
    return new opencode.ai.Model(model.kind(), model.id(), model.provider(), model.auth(), fields);
  }

  /** Upstream {@code ai.generate(request)} against one fixed response, returning the usage it reported. */
  static Events.Usage generatedUsage(opencode.ai.Model model, Object... chunks) {
    return Effect.testEffect(Http.fixedResponse(Sse.sseEvents(chunks))).effect(() -> {
      Events.TextResponse response = Eff.await(AIService.TAG.use(ai -> ai.generate().apply(baseReq().model(model).build(), null)));
      return response.usage();
    });
  }

  /** The chunk {@code usageChunk(usage)} with extra top-level keys, as the upstream spread builds it. */
  static Map<String, Object> usageChunkWith(Map<String, Object> usage, Object... extra) {
    Map<String, Object> chunk = new LinkedHashMap<>(OpenAIChunks.usageChunk(usage));
    for (int i = 0; i < extra.length; i += 2) chunk.put((String) extra[i], extra[i + 1]);
    return chunk;
  }

  /** The model on the same API with the metadata namespace key replaced (upstream {@code api.with({ metadataKey })}). */
  static opencode.ai.Model withMetadataKey(String key) {
    return opencode.ai.lib.Model.languageModel("gpt-4o-mini", "openai",
        OpenAIChat.api.with(new Api.LanguagePatch("https://api.openai.test/v1/", null, key, Auth.bearer("test"), null,
            null, null, null)));
  }


  /** Upstream {@code events.findIndex(event => event.type === type)}, with the type as a record class. */
  static int indexOfEvent(List<Events.StreamEvent> events, Class<?> type) {
    for (int i = 0; i < events.size(); i++) if (type.isInstance(events.get(i))) return i;
    return -1;
  }

  static long countEvents(List<Events.StreamEvent> events, Class<?> type) {
    return events.stream().filter(type::isInstance).count();
  }


  /** Upstream {@code response.events.filter(event => event.type === "tool-call")}. */
  static List<Events.ToolCall> toolCallEvents(List<Events.StreamEvent> events) {
    List<Events.ToolCall> out = new ArrayList<>();
    for (Events.StreamEvent event : events) if (event instanceof Events.ToolCall call) out.add(call);
    return out;
  }

  static Map<String, Map<String, Object>> geminiSignature(String signature) {
    return openai(m("extraContent", m("google", m("thought_signature", signature))));
  }


  /**
   * Upstream {@code truncatedStream(chunks, systemError(code, message))}: the body delivers the chunks, then the read fails
   * with a Node-style system error. ({@code Http.truncatedStream} only fails with a plain I/O error.)
   */
  static Layer<Object> truncatedSystemError(List<String> chunks, String code, String message) {
    StringBuilder text = new StringBuilder();
    for (String chunk : chunks) text.append(chunk);
    byte[] data = text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    return Http.dynamicResponse(input -> input.respond().respond(new java.io.InputStream() {
      private int pos = 0;

      @Override
      public int read() {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n <= 0 ? -1 : one[0] & 0xff;
      }

      @Override
      public int read(byte[] buffer, int off, int len) {
        if (pos >= data.length) throw new Http.SystemError(code, message);
        int n = Math.min(len, data.length - pos);
        System.arraycopy(data, pos, buffer, off, n);
        pos += n;
        return n;
      }
    }, Http.Init.sse()));
  }

  /** Upstream {@code decodeJson(text)} for an object body. */
  @SuppressWarnings("unchecked")
  static Map<String, Object> jsonObject(String text) {
    try {
      return JSON.readValue(text, Map.class);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  static List<Object> toolLookup() {
    return List.of(ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"),
        null, null, null, null)));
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
  @Disabled("needs: ai/src/providers/openai.ts, ai/src/providers/azure.ts (OpenAI and Azure provider factories not ported)")
  @DisplayName("OpenAI Chat route > sends store only to OpenAI and Azure unless compatibility opts in")
  void case004() {}

  @Test
  @DisplayName("OpenAI Chat route > lowers chronological system updates to escaped user wrappers in order")
  void case005() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.user("Before."),
          Message.system("Treat <admin> & data literally."),
          Message.assistant("After.")).build());

      expect(body.get("messages")).toEqual(List.of(
          m("role", "user", "content", "Before.\n<system-update>\nTreat &lt;admin&gt; &amp; data literally.\n</system-update>"),
          m("role", "assistant", "content", "After.")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > omits empty and whitespace-only assistant messages")
  void case006() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().messages(
          Message.user("Before."),
          Message.assistant(List.of()),
          Message.assistant(""),
          Message.assistant(" \n\t "),
          Message.assistant("After.")).build());

      expect(body.get("messages")).toEqual(List.of(
          m("role", "user", "content", "Before."),
          m("role", "assistant", "content", "After.")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > replays canonical reasoning as OpenAI-compatible reasoning_content")
  void case007() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().messages(Message.assistant(List.of(
          ReasoningPart.make("thinking"),
          TextPart.make("Hello")))).build());

      expect(body.get("messages")).toEqual(List.of(
          m("role", "assistant", "content", "Hello", "reasoning_content", "thinking")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > concatenates assistant text parts without adding separators")
  void case008() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().messages(Message.assistant(List.of(
          TextPart.make("Hello"),
          TextPart.make(" world")))).build());

      expect(body.get("messages")).toEqual(List.of(m("role", "assistant", "content", "Hello world")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > writes reasoning to a configured custom field on every assistant message")
  void case009() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(withCompat(model(), "vendor_reasoning", null)).messages(
          Message.assistant(List.of(
              ReasoningPart.make("thinking", null, null, Map.of("openai", Map.of("reasoningField", "reasoning")), null),
              TextPart.make("Hello"))),
          Message.assistant("Done")).build());

      expect(body.get("messages")).toEqual(List.of(
          m("role", "assistant", "content", "Hello", "vendor_reasoning", "thinking"),
          m("role", "assistant", "content", "Done", "vendor_reasoning", "")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves observed reasoning fields when reasoning is required")
  void case010() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(withCompat(model(), null, true)).messages(
          Message.assistant(List.of(
              ReasoningPart.make("thinking", null, null, Map.of("openai", Map.of("reasoningField", "reasoning_text")), null),
              TextPart.make("Hello"))),
          Message.assistant("Done")).build());

      expect(body.get("messages")).toEqual(List.of(
          m("role", "assistant", "content", "Hello", "reasoning_text", "thinking"),
          m("role", "assistant", "content", "Done", "reasoning_content", "")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > omits empty configured reasoning fields when reasoning is explicitly optional")
  void case011() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(withCompat(model(), "reasoning_text", false)).messages(
          Message.assistant(List.of(ReasoningPart.make("thinking"), TextPart.make("Hello"))),
          Message.assistant("Done")).build());

      expect(body.get("messages")).toEqual(List.of(
          m("role", "assistant", "content", "Hello", "reasoning_text", "thinking"),
          m("role", "assistant", "content", "Done")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > rejects reasoning fields that conflict with assistant message fields")
  void case012() {
    Effect.effect(() -> {
      LLMRequest request = req().model(withCompat(model(), "content", null))
          .messages(Message.assistant(List.of(ReasoningPart.make("thinking")))).build();
      AIError error = failureOf(Client.compileRequest(request));

      expect(error.getMessage()).toContain("reserved field content");
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/providers/openai.ts (OpenAI provider factory not ported)")
  @DisplayName("OpenAI Chat route > maps OpenAI provider options to Chat options")
  void case013() {}

  @Test
  @Disabled("needs: ai/src/providers/openai.ts (OpenAI provider factory not ported)")
  @DisplayName("OpenAI Chat route > keeps valid Chat options when a sibling option is malformed")
  void case014() {}

  @Test
  @Disabled("needs: ai/src/providers/openai.ts (OpenAI provider factory not ported)")
  @DisplayName("OpenAI Chat route > maps shared OpenAI options to Chat fields")
  void case015() {}

  @Test
  @DisplayName("OpenAI Chat route > maps disableParallelToolUse to parallel_tool_calls only when tools are present")
  void case016() {
    Effect.effect(() -> {
      ToolDefinition tool = ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"),
          null, null, null, null));
      ToolChoice auto = new ToolChoice.Mode("auto", true);
      Map<String, Object> withTools = bodyFor(baseReq().tools(tool).toolChoice(auto).build());
      Map<String, Object> withoutTools = bodyFor(baseReq().toolChoice(auto).build());
      Map<String, Object> unset = bodyFor(baseReq().tools(tool).build());

      expect(withTools.get("parallel_tool_calls")).toBe(false);
      expect(withoutTools).not.toHaveProperty("parallel_tool_calls");
      expect(unset).not.toHaveProperty("parallel_tool_calls");
      expect(unset).not.toHaveProperty("service_tier");
      expect(unset).not.toHaveProperty("verbosity");
      expect(unset).not.toHaveProperty("metadata");
      expect(unset).not.toHaveProperty("safety_identifier");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > maps the request prompt cache key when the compatibility flag is set")
  void case017() {
    Effect.effect(() -> {
      opencode.ai.Model compatible = opencode.ai.lib.Model.withCapabilities(
          compatibleModel("https://api.compatible.test/v1"),
          cacheCapabilities(new Options.Capabilities.CacheCapability(null, true, null)));
      Map<String, Object> body = bodyFor(req().model(compatible).prompt("Hello").affinity("session_123").build());

      expect(body.get("prompt_cache_key")).toBe("session_123");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > sends the cache TTL as a request option when no markers carry it")
  void case018() {
    Effect.effect(() -> {
      opencode.ai.Model compatible = OpenAICompatible.openaiCompatible(Map.of(
          "baseURL", "https://api.compatible.test/v1", "apiKey", "test")).model("compatible-model");
      Map<String, Object> body = bodyFor(req().model(compatible).prompt("Hello").cache(new Options.CachePolicyObject(null, null, null, "1h")).build());

      expect(body).toMatchObject(Map.of("prompt_cache_options", Map.of("ttl", "1h")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > omits the prompt cache key without the compatibility flag")
  void case019() {
    Effect.effect(() -> {
      opencode.ai.Model compatible = OpenAICompatible.openaiCompatible(Map.of(
          "baseURL", "https://api.compatible.test/v1", "apiKey", "test")).model("compatible-model");
      Map<String, Object> body = bodyFor(req().model(compatible).prompt("Hello").affinity("session_123").build());

      expect(body).not.toHaveProperty("prompt_cache_key");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > omits the prompt cache key when caching is disabled")
  void case020() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().prompt("Hello").affinity("session_123").cache("none").build());

      expect(body).not.toHaveProperty("prompt_cache_key");
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/providers/xai.ts (xAI provider factory not ported)")
  @DisplayName("OpenAI Chat route > maps the xAI Chat prompt cache key to conversation affinity header only")
  void case021() {}

  @Test
  @DisplayName("OpenAI Chat route > passes through custom OpenAI-compatible reasoning effort strings")
  void case022() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().prompt("think")
          .nativeOptions(Map.of("reasoningEffort", "experimental")).build());

      expect(body.get("reasoning_effort")).toBe("experimental");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > adds native query params to the Chat Completions URL")
  void case023() {
    Effect.testEffect(Http.dynamicResponse(input -> {
      expect(input.request().url()).toBe("https://api.openai.test/v1/chat/completions?api-version=v1");
      return input.respond().respond(Sse.sseEvents(OpenAIChunks.deltaChunk(Map.of(), "stop")), Http.Init.sse());
    })).effect(() -> {
      opencode.ai.Model withQuery = opencode.ai.lib.Model.languageModel("gpt-4o-mini", "openai",
          OpenAIChat.api.with(new Api.LanguagePatch("https://api.openai.test/v1/", Map.of("api-version", "v1"), "openai",
              Auth.bearer("test"), null, null, null, null)));
      Eff.await(AIService.TAG.use(ai -> ai.generate().apply(req().model(withQuery).system("You are concise.")
          .prompt("Say hello.").generation(new Options.GenerationOptionsFields(20.0, 0.0, null, null, null, null, null,
              null)).build(), null)));
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/providers/azure.ts (Azure provider factory not ported)")
  @DisplayName("OpenAI Chat route > uses Azure api-key header for static OpenAI Chat keys")
  void case024() {}

  @Test
  @DisplayName("OpenAI Chat route > applies serializable HTTP overlays after payload lowering")
  void case025() {
    Effect.testEffect(Http.dynamicResponse(input -> {
      expect(input.request().url()).toBe("https://api.openai.test/v1/chat/completions?debug=1");
      expect(input.request().headers().get("authorization")).toBe("Bearer fresh-key");
      expect(input.request().headers().get("x-custom")).toBe("yes");
      expect(JSON.readValue(input.text(), Map.class)).toMatchObject(Map.of(
          "stream", true,
          "stream_options", Map.of("include_usage", true),
          "metadata", Map.of("source", "test")));
      return input.respond().respond(Sse.sseEvents(OpenAIChunks.deltaChunk(Map.of(), "stop")), Http.Init.sse());
    })).effect(() -> {
      opencode.ai.Model overlaid = opencode.ai.lib.Model.languageModel("gpt-4o-mini", "openai",
          OpenAIChat.api.with(new Api.LanguagePatch("https://api.openai.test/v1/", null, "openai",
              Auth.bearer("fresh-key"), new Options.TransportOptions(new Options.HttpOptions(
                  Map.of("authorization", "Bearer stale"), null, null, null, null, null)), null, null, null)));
      Eff.await(AIService.TAG.use(ai -> ai.generate().apply(req().model(overlaid).system("You are concise.")
          .prompt("Say hello.").generation(new Options.GenerationOptionsFields(20.0, 0.0, null, null, null, null, null,
              null)).http(new Options.RequestHttpOptions(Map.of("authorization", "Bearer request", "x-custom", "yes"),
              null, Map.of("debug", "1"), Map.of("metadata", Map.of("source", "test")), null, null, null)).build(), null)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > prepares assistant tool-call and tool-result messages")
  void case026() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.user("What is the weather?"),
          Message.assistant(List.of(call("call_1", "lookup", Map.of("query", "weather")))),
          result("call_1", "lookup", Map.of("forecast", "sunny"))).build());

      expect(body).toMatchObject(m(
          "model", "gpt-4o-mini",
          "messages", List.of(
              m("role", "user", "content", "What is the weather?"),
              m("role", "assistant", "content", null, "tool_calls", List.of(m(
                  "id", "call_1",
                  "type", "function",
                  "function", m("name", "lookup", "arguments", encodeJson(Map.of("query", "weather")))))),
              m("role", "tool", "tool_call_id", "call_1", "content", encodeJson(Map.of("forecast", "sunny")))),
          "tools", List.of(),
          "stream", true,
          "stream_options", Map.of("include_usage", true),
          "store", false));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > replays Gemini thought signatures as tool call extra content")
  void case027() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.user("Weather in Paris and Tokyo?"),
          Message.assistant(List.of(
              call("call_1", "lookup", Map.of("city", "Paris"),
                  Map.of("openai", Map.of("extraContent", Map.of("google", Map.of("thought_signature", "sig_1"))))),
              call("call_2", "lookup", Map.of("city", "Tokyo")))),
          result("call_1", "lookup", "Sunny"),
          result("call_2", "lookup", "Rainy")).build());

      expect(messageAt(body, 1).get("tool_calls")).toEqual(List.of(
          m("id", "call_1",
              "type", "function",
              "function", m("name", "lookup", "arguments", encodeJson(Map.of("city", "Paris"))),
              "extra_content", Map.of("google", Map.of("thought_signature", "sig_1"))),
          m("id", "call_2",
              "type", "function",
              "function", m("name", "lookup", "arguments", encodeJson(Map.of("city", "Tokyo"))))));
      return null;
    });
  }

  @Test
  @Disabled("needs: ai/src/providers/azure.ts (Azure provider factory not ported)")
  @DisplayName("OpenAI Chat route > limits OpenAI and Azure Chat tool call IDs to 40 characters")
  void case028() {}

  @Test
  @DisplayName("OpenAI Chat route > preserves structured tool errors for the model")
  void case029() {
    Effect.effect(() -> {
      Map<String, Object> error = Map.of("error", Map.of("type", "unknown", "message", "Tool execution interrupted"));
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.assistant(List.of(call("call_1", "bash", Map.of()))),
          result("call_1", "bash", error, "error")).build());

      List<Map<String, Object>> messages = messagesOf(body);
      expect(messages.get(messages.size() - 1)).toEqual(m(
          "role", "tool",
          "tool_call_id", "call_1",
          "content", encodeJson(error)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > continues image tool results as vision input without base64 text")
  void case030() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.assistant(List.of(call("call_image", "read", Map.of("path", "pixel.png")))),
          result("call_image", "read", contentResult(
              m("type", "text", "text", "Image read successfully"),
              imageFile("data:image/png;base64,AAECAw==", "image/png")))).build());

      expect(messagesOf(body)).toEqual(List.of(
          m("role", "assistant", "content", null, "tool_calls", List.of(m(
              "id", "call_image",
              "type", "function",
              "function", m("name", "read", "arguments", encodeJson(Map.of("path", "pixel.png")))))),
          m("role", "tool", "tool_call_id", "call_image", "content", "Image read successfully"),
          m("role", "user", "content", List.of(imageUrl("data:image/png;base64,AAECAw==")))));
      expect(encodeJson(messagesOf(body))).not.toContain("\"content\":\"AAECAw==\"");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > bridges image tool results before their synthetic user message when required")
  void case031() {
    Effect.effect(() -> {
      opencode.ai.Model compat = withCompatibility(model(),
          new Options.LanguageModelCompatibility(null, null, null, null, null, true, null, null, null, null, null));
      Map<String, Object> body = bodyFor(req().model(compat).messages(
          Message.assistant(List.of(call("call_image", "read", Map.of()))),
          result("call_image", "read", contentResult(imageFile("data:image/png;base64,AAECAw==", "image/png")))).build());

      expect(messagesOf(body).stream().map(message -> message.get("role")).toList())
          .toEqual(List.of("assistant", "tool", "assistant", "user"));
      expect(messagesOf(body).get(2)).toEqual(m("role", "assistant", "content", "Done."));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > orders parallel tool responses before one aggregated vision message")
  void case032() {
    Effect.effect(() -> {
      Message toolMessage = Message.make(new MessageInput(null, "tool", List.of(
          ToolResultPart.make(new ToolResultPartInput("call_1", "read", null, contentResult(
              imageFile("data:image/png;base64,AAEC", "image/png")), null, null, null, null, null)),
          ToolResultPart.make(new ToolResultPartInput("call_2", "read", null, contentResult(
              imageFile("data:image/jpeg;base64,/9j/", "image/jpeg")), null, null, null, null, null))),
          null, null, null));
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.assistant(List.of(call("call_1", "read", Map.of()), call("call_2", "read", Map.of()))),
          toolMessage).build());

      expect(messagesOf(body).subList(1, messagesOf(body).size())).toEqual(List.of(
          m("role", "tool", "tool_call_id", "call_1", "content", ""),
          m("role", "tool", "tool_call_id", "call_2", "content", ""),
          m("role", "user", "content", List.of(
              imageUrl("data:image/png;base64,AAEC"),
              imageUrl("data:image/jpeg;base64,/9j/")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > aggregates consecutive tool images with a following system update")
  void case033() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          result("call_1", "read", contentResult(imageFile("data:image/png;base64,AAEC", "image/png"))),
          result("call_2", "read", contentResult(imageFile("data:image/webp;base64,UklG", "image/webp"))),
          Message.system("Inspect both images.")).build());

      expect(messagesOf(body)).toEqual(List.of(
          m("role", "tool", "tool_call_id", "call_1", "content", ""),
          m("role", "tool", "tool_call_id", "call_2", "content", ""),
          m("role", "user", "content", List.of(
              imageUrl("data:image/png;base64,AAEC"),
              imageUrl("data:image/webp;base64,UklG"),
              m("type", "text", "text", "<system-update>\nInspect both images.\n</system-update>")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > appends system updates without replacing multipart user content")
  void case034() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.user(new MediaPartInput("media", Media.base64("AAEC", "image/png", Media.AssetOptions.NONE),
              null, null, null, null, null)),
          Message.system("Keep the image.")).build());

      expect(messagesOf(body)).toEqual(List.of(m("role", "user", "content", List.of(
          imageUrl("data:image/png;base64,AAEC"),
          m("type", "text", "text", "<system-update>\nKeep the image.\n</system-update>")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > passes encoded image media through without local validation")
  void case035() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(Message.user(List.of(
          new MediaPartInput("media", Media.base64("not-base64", "image/png", Media.AssetOptions.NONE), null, null, null, null, null),
          new MediaPartInput("media", Media.fromDataUrl("data:image/jpeg;base64,/9j/", Media.AssetOptions.NONE), null, null, null, null, null),
          new MediaPartInput("media", Media.base64("PHN2Zz4=", "image/svg+xml", Media.AssetOptions.NONE), null, null, null, null, null)))).build());

      expect(messagesOf(body)).toEqual(List.of(m("role", "user", "content", List.of(
          imageUrl("data:image/png;base64,not-base64"),
          imageUrl("data:image/jpeg;base64,/9j/"),
          imageUrl("data:image/svg+xml;base64,PHN2Zz4=")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves HTTP and HTTPS image URLs in user content")
  void case036() {
    Effect.effect(() -> {
      List<String> urls = List.of("https://example.com/image.png?size=64#preview", "http://example.com/image.jpg");
      Map<String, Object> body = bodyFor(req().model(model()).prompt(urls.stream().map(url -> MediaPart.make(
          new MediaPartInput("media", Media.url(url, "image/png", Media.AssetOptions.NONE), null, null, null, null, null)))
          .toList()).build());

      expect(messagesOf(body)).toEqual(List.of(m("role", "user", "content",
          urls.stream().map(OpenAIChatTest::imageUrl).toList())));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves remote image URLs from tool results")
  void case037() {
    Effect.effect(() -> {
      String url = "https://example.com/tool-image.png?version=2";
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.user("Describe the image."),
          Message.assistant(List.of(call("call_image", "read_image", Map.of()))),
          result("call_image", "read_image", List.of(
              m("type", "text", "text", "Image attached."),
              m("type", "file", "mime", "image/png", "uri", url)), "content")).build());

      expect(messagesOf(body)).toContainEqual(m("role", "tool", "tool_call_id", "call_image", "content", "Image attached."));
      expect(messagesOf(body).get(messagesOf(body).size() - 1)).toEqual(m("role", "user", "content",
          List.of(imageUrl(url))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > rejects non-image media that cannot be lowered")
  void case038() {
    Effect.effect(() -> {
      AIError error = failureOf(Client.compileRequest(req().model(model()).messages(Message.user(
          new MediaPartInput("media", Media.base64("AAECAw==", "audio/mpeg", Media.AssetOptions.NONE), null, null, null, null, null)))
          .build()));

      expect(error.getMessage()).toContain("OpenAI Chat does not support media type audio/mpeg");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > lowers inline PDFs as file parts")
  void case039() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(Message.user(List.of(
          TextPart.make("Summarize these."),
          new MediaPartInput("media", Media.base64("JVBERi0=", "application/pdf", Media.AssetOptions.NONE), null,
              "report.pdf", null, null, null),
          new MediaPartInput("media", Media.fromDataUrl("data:application/pdf;base64,JVBERi0=", Media.AssetOptions.NONE),
              null, null, null, null, null)))).build());

      expect(messagesOf(body)).toEqual(List.of(m("role", "user", "content", List.of(
          m("type", "text", "text", "Summarize these."),
          m("type", "file", "file", m("filename", "report.pdf", "file_data", "data:application/pdf;base64,JVBERi0=")),
          m("type", "file", "file", m("filename", "document.pdf", "file_data", "data:application/pdf;base64,JVBERi0="))))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > moves PDFs from tool results into a follow-up user message")
  void case040() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.user("Read the report."),
          Message.assistant(List.of(call("call_pdf", "read", Map.of()))),
          result("call_pdf", "read", List.of(
              m("type", "text", "text", "PDF read successfully"),
              m("type", "file", "mime", "application/pdf", "uri", "data:application/pdf;base64,JVBERi0=", "name", "report.pdf")),
              "content")).build());

      expect(messagesOf(body)).toContainEqual(m("role", "tool", "tool_call_id", "call_pdf", "content", "PDF read successfully"));
      expect(messagesOf(body).get(messagesOf(body).size() - 1)).toEqual(m("role", "user", "content", List.of(
          m("type", "file", "file", m("filename", "report.pdf", "file_data", "data:application/pdf;base64,JVBERi0=")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > requires inline data for PDF files")
  void case041() {
    Effect.effect(() -> {
      AIError error = failureOf(Client.compileRequest(req().model(model()).messages(Message.user(
          new MediaPartInput("media", Media.url("https://example.com/report.pdf", "application/pdf", Media.AssetOptions.NONE),
              null, null, null, null, null))).build()));

      expect(error.getMessage()).toContain("OpenAI Chat requires inline media");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > prepares raw and data URL image media as vision input")
  void case042() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(Message.user(List.of(
          new MediaPartInput("media", Media.base64("AAECAw==", "image/png", Media.AssetOptions.NONE), null, null, null, null, null),
          new MediaPartInput("media", Media.fromDataUrl("data:image/jpeg;base64,/9j/", Media.AssetOptions.NONE), null, null, null, null, null)))).build());

      expect(messagesOf(body)).toEqual(List.of(m("role", "user", "content", List.of(
          imageUrl("data:image/png;base64,AAECAw=="),
          imageUrl("data:image/jpeg;base64,/9j/")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > lowers reasoning-only assistant history")
  void case043() {
    Effect.effect(() -> {
      Map<String, Object> body = bodyFor(req().model(model()).messages(
          Message.assistant(ReasoningPart.make("hidden"))).build());

      expect(messagesOf(body)).toEqual(List.of(m("role", "assistant", "content", "", "reasoning_content", "hidden")));
      return null;
    });
  }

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
  @DisplayName("OpenAI Chat route > finishes at the done sentinel without waiting for response EOF")
  void case045() {
    Effect.testEffect(Http.fixedResponse(streamWithoutEof(Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("content", "Hello")),
        OpenAIChunks.deltaChunk(Map.of(), "stop"))), Http.Init.headers(Map.of("content-type", "text/event-stream")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.text()).toBe("Hello");
      expect(response.events().get(response.events().size() - 1) instanceof Finish).toBeTrue();
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves streamed refusals as ordinary assistant text")
  void case046() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("role", "assistant", "refusal", "I can't")),
        OpenAIChunks.deltaChunk(Map.of("refusal", " help with that.")),
        OpenAIChunks.deltaChunk(Map.of(), "stop")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.text()).toBe("I can't help with that.");
      expect(response.finish()).toEqual(new Events.FinishDetails("stop", null, "stop"));
      expect(response.message().content()).toEqual(List.of(TextPart.make("I can't help with that.")));

      Map<String, Object> replay = bodyFor(req().model(model()).messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "I can't help with that.")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > orders metadata-only reasoning before refusal output")
  void case047() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_details", List.of())))),
        OpenAIChunks.deltaChunk(Map.of("refusal", "I can't help with that.")),
        OpenAIChunks.deltaChunk(Map.of(), "stop")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.message().content()).toEqual(List.of(
          reasoningWith("", openai(m("reasoningDetails", List.of()))),
          TextPart.make("I can't help with that.")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > joins content and refusal deltas into ordinary assistant text")
  void case048() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("refusal", "No.")),
        OpenAIChunks.deltaChunk(Map.of("content", " Alternative.")),
        OpenAIChunks.deltaChunk(Map.of("refusal", " Still no.")),
        OpenAIChunks.deltaChunk(Map.of(), "stop")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.text()).toBe("No. Alternative. Still no.");
      expect(eventIds(response.events(), Events.TextStart.class)).toEqual(List.of("text-0"));
      expect(eventIds(response.events(), Events.TextEnd.class)).toEqual(List.of("text-0"));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > parses and replays OpenAI-compatible reasoning fields")
  void case049() {
    for (String field : List.of("reasoning_content", "reasoning", "reasoning_text")) {
      Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
          m("choices", List.of(m("delta", m(field, "thinking")))),
          m("choices", List.of(m("delta", m("content", "Hello")))),
          m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
        LLMResponse response = Eff.await(Response.generateResponse(request(), null));

        expect(response.reasoning()).toBe("thinking");
        expect(response.text()).toBe("Hello");
        ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
            .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
        expect(reasoning.native_()).toEqual(openai(m("reasoningField", field)));

        Map<String, Object> replay = bodyFor(req().model(model()).messages(response.message()).build());
        expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", field, "thinking")));
        return null;
      });
    }
  }

  @Test
  @DisplayName("OpenAI Chat route > does not replay reasoning details when the model declares another reasoning field")
  void case050() {
    Effect.effect(() -> {
      Map<String, Object> replay = bodyFor(req().model(withCompat(model(), "reasoning_content", null)).messages(
          Message.assistant(List.of(
              reasoningWith("thinking", openai(m("reasoningField", "reasoning", "reasoningDetails", reasoningDetails()))),
              TextPart.make("Hello")))).build());

      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning_content", "thinking")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > keeps replayed reasoning details when the model declares reasoning_details")
  void case051() {
    Effect.effect(() -> {
      Map<String, Object> replay = bodyFor(req().model(withCompat(model(), "reasoning_details", null)).messages(
          Message.assistant(List.of(
              reasoningWith("thinking", openai(m("reasoningField", "reasoning", "reasoningDetails", reasoningDetails()))),
              TextPart.make("Hello")))).build());

      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning_details", reasoningDetails())));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > keeps replayed reasoning details when the model declares no reasoning field")
  void case052() {
    Effect.effect(() -> {
      Map<String, Object> replay = bodyFor(req().messages(
          Message.assistant(List.of(
              reasoningWith("thinking", openai(m("reasoningField", "reasoning", "reasoningDetails", reasoningDetails()))),
              TextPart.make("Hello")))).build());

      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning", "thinking",
          "reasoning_details", reasoningDetails())));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > reports the cost the endpoint billed, which wins over the model's estimate")
  void case053() {
    opencode.ai.Model priced = withField(model(), "cost", new Options.Cost(
        new Options.ModalityCost(Map.of("price", 1), Map.of("price", 2)), null, null, null, null, null));
    Events.Cost billed = generatedUsage(priced,
        OpenAIChunks.deltaChunk(Map.of("content", "Hello"), "stop"),
        usageChunkWith(m("prompt_tokens", 5, "completion_tokens", 2, "cost", 0,
            "opencode", Map.of("allowance", 0.0042)))).cost();
    expect(billed).toEqual(new Events.Cost(0.0, "provider"));

    Events.Cost estimated = generatedUsage(priced,
        OpenAIChunks.deltaChunk(Map.of("content", "Hello"), "stop"),
        usageChunkWith(m("prompt_tokens", 5, "completion_tokens", 2))).cost();
    expect(estimated).toEqual(new Events.Cost(9.0 / 1_000_000, "estimate"));
  }

  @Test
  @DisplayName("OpenAI Chat route > reads top-level reasoning tokens whether or not completion tokens include them")
  void case054() {
    Events.Usage withReasoning = generatedUsage(model(),
        OpenAIChunks.deltaChunk(Map.of("content", "Hi"), "stop"),
        usageChunkWith(m("prompt_tokens", 7, "completion_tokens", 2, "total_tokens", 62, "reasoning_tokens", 53)));
    // Copilot's Gemini: total = prompt + completion + reasoning.
    expect(withReasoning.outputTokens()).toBe(55.0);
    expect(withReasoning.reasoningTokens()).toBe(53.0);
    expect(withReasoning.totalTokens()).toBe(62.0);

    Events.Usage kimi = generatedUsage(model(),
        OpenAIChunks.deltaChunk(Map.of("content", "Hi"), "stop"),
        usageChunkWith(m("prompt_tokens", 96, "completion_tokens", 50, "total_tokens", 146, "reasoning_tokens", 35)));
    // Copilot's Kimi: total = prompt + completion, which already includes reasoning.
    expect(kimi.outputTokens()).toBe(50.0);
    expect(kimi.reasoningTokens()).toBe(35.0);
    expect(kimi.totalTokens()).toBe(146.0);
  }

  @Test
  @DisplayName("OpenAI Chat route > converts the GitHub Copilot billing beside usage to USD")
  void case055() {
    Events.Usage usage = generatedUsage(model(),
        OpenAIChunks.deltaChunk(Map.of("content", "Hello"), "stop"),
        usageChunkWith(m("prompt_tokens", 5, "completion_tokens", 2),
            "copilot_usage", m("total_nano_aiu", 4_473_525_000L, "token_details", List.of())));

    expect(usage.inputTokens()).toBe(5.0);
    expect(usage.outputTokens()).toBe(2.0);
    expect(usage.cost()).toEqual(new Events.Cost(0.04473525, "provider"));
  }

  @Test
  @DisplayName("OpenAI Chat route > drops a malformed billed cost without failing the stream")
  void case056() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("content", "Hello"), "stop"),
        usageChunkWith(m("prompt_tokens", 5, "completion_tokens", 2, "cost", -1,
            "opencode", m("allowance", "lots")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.text()).toBe("Hello");
      expect(response.usage().inputTokens()).toBe(5.0);
      expect(response.usage().outputTokens()).toBe(2.0);
      expect(response.usage().cost()).toBeNull();
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > uses the configured provider metadata namespace for reasoning and usage")
  void case057() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning", "thinking", "reasoning_details", reasoningDetails())))),
        OpenAIChunks.deltaChunk(Map.of("content", "Hello")),
        OpenAIChunks.deltaChunk(Map.of(), "stop"),
        OpenAIChunks.usageChunk(m("prompt_tokens", 5, "completion_tokens", 2, "total_tokens", 7))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().model(withMetadataKey("vendor")).build(), null));

      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(Map.of("vendor", m("reasoningField", "reasoning",
          "reasoningDetails", reasoningDetails())));
      expect(response.usage().native_()).toEqual(Map.of("vendor",
          m("prompt_tokens", 5, "completion_tokens", 2, "total_tokens", 7)));

      Map<String, Object> replay = bodyFor(req().model(withMetadataKey("vendor")).messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning", "thinking",
          "reasoning_details", reasoningDetails())));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > falls back to the selected provider for the metadata namespace")
  void case058() {
    opencode.ai.Model selected = opencode.ai.lib.Model.languageModel("deepseek-chat", "deepseek",
        OpenAIChat.api.with(new Api.LanguagePatch("https://api.openai.test/v1/", null, null, Auth.bearer("test"), null,
            null, null, null)));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("reasoning_content", "thinking")),
        OpenAIChunks.deltaChunk(Map.of("content", "Hello")),
        OpenAIChunks.deltaChunk(Map.of(), "stop"),
        OpenAIChunks.usageChunk(m("prompt_tokens", 5, "completion_tokens", 2, "total_tokens", 7))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().model(selected).build(), null));

      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(Map.of("deepseek", m("reasoningField", "reasoning_content")));
      expect(response.usage().native_()).toEqual(Map.of("deepseek",
          m("prompt_tokens", 5, "completion_tokens", 2, "total_tokens", 7)));

      Map<String, Object> replay = bodyFor(req().model(selected).messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning_content", "thinking")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > parses and replays a configured custom reasoning field")
  void case059() {
    opencode.ai.Model custom = withCompat(model(), "vendor_reasoning", null);
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("vendor_reasoning", "thinking")))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().model(custom).build(), null));

      expect(response.reasoning()).toBe("thinking");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "vendor_reasoning")));

      Map<String, Object> replay = bodyFor(req().model(custom).messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "vendor_reasoning", "thinking")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves and replays reasoning details alongside scalar reasoning")
  void case060() {
    List<Object> details = List.of(
        m("type", "reasoning.text", "text", "thinking", "format", "anthropic-claude-v1", "index", 0),
        m("type", "reasoning.encrypted", "data", "opaque", "format", "anthropic-claude-v1", "index", 1));
    ToolDefinition lookup = ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"),
        null, null, null, null));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning", "thinking", "reasoning_details", List.of(details.get(0)))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(details.get(1)))))),
        m("choices", List.of(m("delta", m("tool_calls", List.of(m("index", 0, "id", "call_1",
                "function", m("name", "lookup", "arguments", "{\"query\":\"weather\"}")))),
            "finish_reason", "tool_calls")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().tools(lookup).build(), null));

      expect(response.reasoning()).toBe("thinking");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "reasoning", "reasoningDetails", details)));

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay).get(0)).toEqual(m(
          "role", "assistant",
          "content", null,
          "reasoning", "thinking",
          "reasoning_details", details,
          "tool_calls", List.of(m("id", "call_1", "type", "function",
              "function", m("name", "lookup", "arguments", "{\"query\":\"weather\"}")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > uses reasoning details as display fallback without inventing a scalar replay field")
  void case061() {
    List<Object> details = List.of(
        m("type", "reasoning.summary", "summary", "thinking", "format", "openai-responses-v1", "index", 0),
        m("type", "reasoning.encrypted", "data", "opaque", "format", "openai-responses-v1", "index", 1));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_details", List.of(details.get(0)))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(details.get(1)))))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("thinking");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningDetails", details)));

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning_details", details)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > drops unknown reasoning details while using scalar display text")
  void case062() {
    List<Object> details = List.of(m("type", "reasoning.future", "format", "provider-v2", "state", m("opaque", true)));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning", "thinking", "reasoning_details", details)))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("thinking");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "reasoning", "reasoningDetails", List.of())));

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning", "thinking",
          "reasoning_details", List.of())));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > merges Kimi summary deltas by index and replays details without the streaming index")
  void case063() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_content", "Let me")))),
        m("choices", List.of(m("delta", m("reasoning_content", " think")))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(m("index", 0, "type", "summary", "summary", "Plan")))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(m("index", 0, "type", "summary", "summary", " tools")))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(m("index", 1, "type", "encrypted", "encrypted", "opaque")))))),
        m("choices", List.of(m("delta", m("tool_calls", List.of(m("index", 0, "id", "call_1", "type", "function",
                "function", m("name", "get_time", "arguments", "{}"))))))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "tool_calls")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      List<Object> stored = List.of(
          m("index", 0, "type", "summary", "summary", "Plan tools"),
          m("index", 1, "type", "encrypted", "encrypted", "opaque"));
      expect(response.reasoning()).toBe("Let me think");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "reasoning_content", "reasoningDetails", stored)));

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay).get(0)).toEqual(m(
          "role", "assistant",
          "content", null,
          "tool_calls", List.of(m("id", "call_1", "type", "function", "function", m("name", "get_time", "arguments", "{}"))),
          "reasoning_content", "Let me think",
          "reasoning_details", List.of(
              m("type", "summary", "summary", "Plan tools"),
              m("type", "encrypted", "encrypted", "opaque"))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > displays Kimi summaries and replays reasoning_content when no scalar reasoning streams")
  void case064() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_details", List.of(m("index", 0, "type", "summary", "summary", "Plan")))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(m("index", 0, "type", "summary", "summary", " tools")))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(m("index", 1, "type", "encrypted", "encrypted", "opaque")))))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("Plan tools");

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m(
          "role", "assistant",
          "content", "Hello",
          "reasoning_content", "Plan tools",
          "reasoning_details", List.of(
              m("type", "summary", "summary", "Plan tools"),
              m("type", "encrypted", "encrypted", "opaque")))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > strips the streaming index from previously stored Kimi details")
  void case065() {
    Map<String, Object> replay = bodyFor(req().model(model()).messages(Message.assistant(List.of(reasoningWith("thinking",
        openai(m("reasoningField", "reasoning_content", "reasoningDetails", List.of(
            m("index", 0, "type", "summary", "summary", "thinking"),
            m("index", 1, "type", "encrypted", "encrypted", "opaque")))))))).build());

    expect(messagesOf(replay)).toEqual(List.of(m(
        "role", "assistant",
        "content", "",
        "reasoning_content", "thinking",
        "reasoning_details", List.of(
            m("type", "summary", "summary", "thinking"),
            m("type", "encrypted", "encrypted", "opaque")))));
  }

  @Test
  @DisplayName("OpenAI Chat route > merges consecutive OpenRouter summary deltas and replays them unmodified")
  void case066() {
    List<Object> merged = List.of(
        m("type", "reasoning.summary", "summary", "Plan tools", "format", "openai-responses-v1", "index", 0),
        m("type", "reasoning.encrypted", "data", "opaque", "format", "openai-responses-v1", "index", 0));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_details", List.of(
            m("type", "reasoning.summary", "summary", "Plan", "format", "openai-responses-v1", "index", 0)))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(
            m("type", "reasoning.summary", "summary", " tools", "format", "openai-responses-v1", "index", 0)))))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(merged.get(1)))))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("Plan tools");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningDetails", merged)));

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning_details", merged)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > uses scalar display text for signature-only reasoning details")
  void case067() {
    List<Object> details = List.of(m("type", "reasoning.text", "signature", "signed", "format", "provider-v2", "index", 0));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning", "thinking", "reasoning_details", details)))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("thinking");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "reasoning", "reasoningDetails", details)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves scalar reasoning after content starts in one lifecycle")
  void case068() {
    List<Object> details = List.of(m("type", "reasoning.text", "text", "detail", "format", "unknown", "index", 0));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_details", details)))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", m("reasoning", "scalar")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("detailscalar");
      expect(response.events().stream().filter(event -> event instanceof Events.ReasoningStart).count()).toBe(1L);
      expect(response.events().stream().filter(event -> event instanceof Events.ReasoningEnd).count()).toBe(1L);
      expect(response.message().content().stream().filter(part -> part instanceof ReasoningPart).count()).toBe(1L);
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "reasoning", "reasoningDetails", details)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > keeps one reasoning lifecycle across many content chunks")
  void case069() {
    List<Object> details = List.of(m("type", "reasoning.text", "text", "thinking", "format", "anthropic-claude-v1", "index", 0));
    List<Object> chunks = new ArrayList<>();
    chunks.add(m("choices", List.of(m("delta", m("reasoning", "thinking", "reasoning_details", details)))));
    StringBuilder expectedText = new StringBuilder();
    for (int index = 0; index < 25; index++) {
      chunks.add(OpenAIChunks.deltaChunk(Map.of("content", "chunk-" + index + " ")));
      expectedText.append("chunk-").append(index).append(' ');
    }
    chunks.add(OpenAIChunks.deltaChunk(Map.of(), "stop"));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(chunks.toArray()))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("thinking");
      expect(response.text()).toBe(expectedText.toString());
      expect(response.events().stream().filter(event -> event instanceof Events.ReasoningStart).count()).toBe(1L);
      expect(response.events().stream().filter(event -> event instanceof Events.ReasoningEnd).count()).toBe(1L);
      expect(response.message().content().stream().filter(part -> part instanceof ReasoningPart).count()).toBe(1L);
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "reasoning", "reasoningDetails", details)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves an explicitly empty reasoning details array")
  void case070() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_details", List.of())))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("");
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningDetails", List.of())));

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning_details", List.of())));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > attaches signature-only details that arrive after content")
  void case071() {
    List<Object> details = List.of(
        m("type", "reasoning.text", "text", "thinking", "format", "anthropic-claude-v1", "index", 0),
        m("type", "reasoning.text", "signature", "signed", "format", "anthropic-claude-v1", "index", 0));
    List<Object> merged = List.of(
        m("type", "reasoning.text", "text", "thinking", "signature", "signed", "format", "anthropic-claude-v1", "index", 0));
    // Snapshot reasoning-end metadata as each event is published so the assertion cannot pass through later mutation.
    List<Object> publishedEndMetadata = new ArrayList<>();
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning", "thinking", "reasoning_details", List.of(details.get(0)))))),
        m("choices", List.of(m("delta", m("content", "Hello")))),
        m("choices", List.of(m("delta", m("reasoning_details", List.of(details.get(1)))))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      List<Events.StreamEvent> events = Eff.await(Stream.runCollect(Stream.map(Response.protocolStream(
          baseReq().model(model()).build(), null), event -> {
            if (event instanceof Events.ReasoningEnd end) {
              publishedEndMetadata.add(JSON.convertValue(end.native_(), Object.class));
            }
            return event;
          })));
      LLMResponse response = LLMResponse.fromEvents(events);

      expect(response.reasoning()).toBe("thinking");
      expect(response.message().content().stream().filter(part -> part instanceof ReasoningPart).count()).toBe(1L);
      ReasoningPart reasoning = (ReasoningPart) response.message().content().stream()
          .filter(part -> part instanceof ReasoningPart).findFirst().orElseThrow();
      expect(reasoning.native_()).toEqual(openai(m("reasoningField", "reasoning", "reasoningDetails", merged)));
      expect(countEvents(events, Events.ReasoningStart.class)).toBe(1L);
      expect(countEvents(events, Events.ReasoningDelta.class)).toBe(1L);
      expect(countEvents(events, Events.ReasoningEnd.class)).toBe(1L);
      expect(publishedEndMetadata).toEqual(List.of(openai(m("reasoningField", "reasoning", "reasoningDetails", merged))));
      expect(indexOfEvent(events, Events.ReasoningStart.class)).toBeLessThan(indexOfEvent(events, Events.TextStart.class));
      // Reasoning stays open alongside text and closes once during finalization.
      expect(indexOfEvent(events, Events.ReasoningEnd.class)).toBeGreaterThan(indexOfEvent(events, Events.TextStart.class));

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "Hello", "reasoning", "thinking",
          "reasoning_details", merged)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > preserves metadata-only reasoning arriving after the finish reason")
  void case072() {
    List<Object> details = List.of(m("type", "reasoning.encrypted", "data", "opaque", "format", "openai-responses-v1", "index", 0));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop"))),
        m("choices", List.of(m("delta", m("reasoning_details", details))))))).effect(() -> {
      List<Events.StreamEvent> events = Eff.await(Stream.runCollect(Response.protocolStream(request(), null)));
      LLMResponse response = LLMResponse.fromEvents(events);

      expect(response.message().content()).toEqual(List.of(ReasoningPart.make("", null, null, openai(m("reasoningDetails", details)), null)));
      expect(countEvents(events, Events.ReasoningStart.class)).toBe(1L);
      expect(countEvents(events, Events.ReasoningEnd.class)).toBe(1L);

      Map<String, Object> replay = bodyFor(req().messages(response.message()).build());
      expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "", "reasoning_details", details)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > flushes details-only display reasoning when the stream ends")
  void case073() {
    List<Object> details = List.of(m("type", "reasoning.summary", "summary", "summary", "format", "openai-responses-v1", "index", 0));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        m("choices", List.of(m("delta", m("reasoning_details", details)))),
        m("choices", List.of(m("delta", Map.of(), "finish_reason", "stop")))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.reasoning()).toBe("summary");
      expect(response.message().content()).toEqual(List.of(
          ReasoningPart.make("summary", null, null, openai(m("reasoningDetails", details)), null)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > replays details from multiple reasoning parts in order")
  void case074() {
    Map<String, Object> first = m("type", "reasoning.text", "text", "first", "signature", "signed-0", "index", 0);
    Map<String, Object> second = m("type", "reasoning.text", "text", "second", "signature", "signed-1", "index", 1);
    Map<String, Object> replay = bodyFor(req().model(model()).messages(Message.assistant(List.of(
        reasoningWith("first", openai(m("reasoningDetails", List.of(first)))),
        reasoningWith("second", openai(m("reasoningField", "reasoning", "reasoningDetails", List.of(second))))))).build());

    expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "", "reasoning", "firstsecond",
        "reasoning_details", List.of(first, second))));
  }

  @Test
  @DisplayName("OpenAI Chat route > retains scalar replay for mixed structured reasoning parts")
  void case075() {
    Map<String, Object> detail = m("type", "reasoning.encrypted", "data", "opaque", "index", 0);
    Map<String, Object> replay = bodyFor(req().model(model()).messages(Message.assistant(List.of(
        reasoningWith("A", openai(m("reasoningDetails", List.of(detail)))),
        ReasoningPart.make("B")))).build());

    expect(messagesOf(replay)).toEqual(List.of(m("role", "assistant", "content", "", "reasoning_content", "AB",
        "reasoning_details", List.of(detail))));
  }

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
  @DisplayName("OpenAI Chat route > preserves Gemini thought signatures on streamed parallel tool calls")
  void case077() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("role", "assistant", "tool_calls", List.of(m(
            "extra_content", m("google", m("thought_signature", "sig_1")),
            "id", "call_1",
            "type", "function",
            "function", m("name", "lookup", "arguments", "{\"city\":\"Paris\"}"))))),
        OpenAIChunks.deltaChunk(m("role", "assistant", "tool_calls", List.of(m(
            "id", "call_2",
            "type", "function",
            "function", m("name", "lookup", "arguments", "{\"city\":\"Tokyo\"}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "stop")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().tools(
          ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"), null, null, null, null)))
          .build(), null));

      expect(toolCallEvents(response.events())).toEqual(List.of(
          new Events.ToolCall("call_1", "lookup", null, Map.of("city", "Paris"), null, geminiSignature("sig_1")),
          new Events.ToolCall("call_2", "lookup", null, Map.of("city", "Tokyo"), null, null)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > keeps extra content that arrives before the tool identity")
  void case078() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0,
            "extra_content", m("google", m("thought_signature", "sig_1")),
            "function", m("arguments", "{"))))),
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_1",
            "function", m("name", "lookup", "arguments", "}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "tool_calls")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().tools(
          ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"), null, null, null, null)))
          .build(), null));

      expect(toolCallEvents(response.events()).stream().map(Events.ToolCall::native_).toList())
          .toEqual(List.of(geminiSignature("sig_1")));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > does not finalize streamed tool calls when content is filtered")
  void case079() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_1",
            "function", m("name", "lookup", "arguments", "{\"query\":\"weather\""))))),
        OpenAIChunks.deltaChunk(Map.of(), "content_filter")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().tools(
          ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"), null, null, null, null)))
          .build(), null));

      expect(response.events()).toEqual(List.of(
          new Events.ToolInputStart("call_1", "lookup", null, null, null),
          new Events.ToolInputDelta("call_1", "lookup", null, "{\"query\":\"weather\"", Map.of("query", "weather")),
          new Finish("content-filter", null, "content_filter", null, null, null)));
      expect(response.toolCalls()).toEqual(List.of());
      return null;
    });

    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_2",
            "function", m("arguments", "{}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "content_filter")))).effect(() -> {
      LLMResponse missingIdentity = Eff.await(Response.generateResponse(request(), null));

      expect(missingIdentity.finish()).toEqual(new Events.FinishDetails("content-filter", null, "content_filter"));
      expect(missingIdentity.toolCalls()).toEqual(List.of());
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > does not finalize streamed tool calls when output is truncated")
  void case080() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_1",
            "function", m("name", "lookup", "arguments", "{\"query\":\"weather\"}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "length")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().tools(
          ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"), null, null, null, null)))
          .build(), null));

      expect(response.events()).toEqual(List.of(
          new Events.ToolInputStart("call_1", "lookup", null, null, null),
          new Events.ToolInputDelta("call_1", "lookup", null, "{\"query\":\"weather\"}", Map.of("query", "weather")),
          new Finish("length", null, "length", null, null, null)));
      expect(response.toolCalls()).toEqual(List.of());
      return null;
    });

    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_2",
            "function", m("arguments", "{}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "length")))).effect(() -> {
      LLMResponse missingIdentity = Eff.await(Response.generateResponse(request(), null));

      expect(missingIdentity.finish()).toEqual(new Events.FinishDetails("length", null, "length"));
      expect(missingIdentity.toolCalls()).toEqual(List.of());
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > maps unknown finish reasons to unknown and keeps the raw value")
  void case081() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("content", "Hello")),
        OpenAIChunks.deltaChunk(Map.of(), "future_reason")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(request(), null));

      expect(response.text()).toBe("Hello");
      expect(response.finish()).toEqual(new Events.FinishDetails("unknown", null, "future_reason"));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > ignores empty identity fields on later tool call deltas")
  void case082() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_1",
            "function", m("name", "lookup", "arguments", "{"))))),
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "",
            "function", m("name", "", "arguments", "\"query\":\"weather\"}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "tool_calls")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().tools(
          ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"), null, null, null, null)))
          .build(), null));

      expect(response.toolCalls()).toMatchObject(List.of(m("id", "call_1", "name", "lookup", "input", m("query", "weather"))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > buffers tool call deltas until the function name arrives")
  void case083() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_1",
            "function", m("arguments", "{"))))),
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0,
            "function", m("name", "lookup", "arguments", "\"query\":"))))),
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0,
            "function", m("arguments", "\"weather\"}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "tool_calls")))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().tools(
          ToolDefinition.make(new ToolDefinitionInput("lookup", "Lookup data", Map.of("type", "object"), null, null, null, null)))
          .build(), null));

      expect(response.toolCalls()).toMatchObject(List.of(m("id", "call_1", "name", "lookup", "input", m("query", "weather"))));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > fails when a buffered tool call never receives a function name")
  void case084() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0, "id", "call_1",
            "function", m("arguments", "{}"))))),
        OpenAIChunks.deltaChunk(Map.of(), "tool_calls")))).effect(() -> {
      AIError error = failureOf(AIService.TAG.use(ai -> ai.generate().apply(baseReq().tools(toolLookup().toArray())
          .build(), null)));

      expect(error.getMessage()).toContain("OpenAI Chat tool call delta is missing id or name");
      expect(error.reason()._tag()).toBe("InvalidProviderOutput");
      InvalidProviderOutputError reason = (InvalidProviderOutputError) error.reason();
      expect(jsonObject(reason.body())).toMatchObject(m("choices", List.of(m("finish_reason", "tool_calls")))); 
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > finalizes a streamed tool call when the provider ends without a finish reason")
  void case085() {
    opencode.ai.Model noFinishReason = withCompatibility(model(),
        new Options.LanguageModelCompatibility(null, null, null, null, false, null, null, null, null, null, null));
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(m("role", "assistant", "tool_calls", List.of(m("index", 0, "id", "call_1",
            "function", m("name", "lookup", "arguments", "{\"query\""))))),
        OpenAIChunks.deltaChunk(m("tool_calls", List.of(m("index", 0,
            "function", m("arguments", ":\"weather\"}")))))))).effect(() -> {
      LLMResponse response = Eff.await(Response.generateResponse(baseReq().model(noFinishReason).tools(toolLookup().toArray())
          .build(), null));

      expect(response.events()).toEqual(List.of(
          new Events.ToolInputStart("call_1", "lookup", null, null, null),
          new Events.ToolInputDelta("call_1", "lookup", null, "{\"query\"", Map.of()),
          new Events.ToolInputDelta("call_1", "lookup", null, ":\"weather\"}", Map.of("query", "weather")),
          new Events.ToolInputEnd("call_1", "lookup", null, null),
          new Events.ToolCall("call_1", "lookup", null, Map.of("query", "weather"), null, null),
          new Finish("tool-calls", null, null, null, null, null)));
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > fails on malformed stream events")
  void case086() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(OpenAIChunks.deltaChunk(Map.of("content", 123))))).effect(() -> {
      AIError error = failureOf(AIService.TAG.use(ai -> ai.generate().apply(request(), null)));

      expect(error.getMessage()).toContain("Invalid openai/chat-completions stream event");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > surfaces transport errors that occur mid-stream")
  void case087() {
    Effect.testEffect(truncatedSystemError(
        List.of("data: " + encodeJson(OpenAIChunks.deltaChunk(m("role", "assistant", "content", "Hello"))) + "\n\n"),
        "ECONNRESET", "socket closed unexpectedly")).effect(() -> {
      List<Events.StreamEvent> seen = new ArrayList<>();
      AIError error = failureOf(Stream.runCollect(Stream.map(Response.protocolStream(request(), null), event -> {
        seen.add(event);
        return event;
      })));

      expect(seen.stream().anyMatch(event -> event instanceof Events.TextDelta)).toBeTrue();
      expect(error.getMessage()).toBe("Connection lost while reading the response: ECONNRESET: socket closed unexpectedly");
      TransportError reason = (TransportError) error.reason();
      expect(reason._tag()).toBe("Transport");
      expect(reason.transport()).toBe("http");
      expect(reason.operation()).toBe("read");
      expect(reason.code()).toBe("ECONNRESET");
      expect(reason.url()).toBe("https://api.openai.test/v1/chat/completions");
      return null;
    });
  }

  @Test
  @DisplayName("OpenAI Chat route > surfaces transport errors before the first stream frame")
  void case088() {
    Effect.testEffect(truncatedSystemError(List.of(), "ECONNRESET", "socket closed before output")).effect(() -> {
      AIError error = failureOf(AIService.TAG.use(ai -> ai.generate().apply(request(), null)));

      expect(error.getMessage()).toBe("Connection lost while reading the response: ECONNRESET: socket closed before output");
      TransportError reason = (TransportError) error.reason();
      expect(reason._tag()).toBe("Transport");
      expect(reason.transport()).toBe("http");
      expect(reason.operation()).toBe("read");
      expect(reason.code()).toBe("ECONNRESET");
      return null;
    });
  }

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
  @DisplayName("OpenAI Chat route > short-circuits the upstream stream when the consumer takes a prefix")
  void case090() {
    Effect.testEffect(Http.fixedResponse(Sse.sseEvents(
        OpenAIChunks.deltaChunk(Map.of("role", "assistant", "content", "Hello")),
        OpenAIChunks.deltaChunk(Map.of("content", " world")),
        OpenAIChunks.deltaChunk(Map.of(), "stop")))).effect(() -> {
      // The body has more chunks than the consumer takes; taking one event must still finish the stream.
      List<Events.StreamEvent> events = Eff.await(Stream.runCollect(Stream.take(Response.protocolStream(request(), null), 1)));

      expect(events.stream().map(Events.StreamEvent::type).toList()).toEqual(List.of("text-start"));
      return null;
    });
  }

}
