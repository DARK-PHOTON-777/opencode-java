package opencode.ai.protocols;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of ai/test/provider/openai-compatible-chat.test.ts. 28 cases; bodies pending (see status file). */
class OpenAICompatibleChatTest {
  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > serializes user and tool video for unknown compatible providers")
  void case001() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > prepares generic Chat target")
  void case002() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > matches AI SDK compatible basic request body fixture")
  void case003() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > places cache breakpoints only when compatibility declares the format")
  void case004() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > configures the max tokens request field")
  void case005() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > enables ZAI tool streaming except for GLM 4.5 models")
  void case006() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > matches AI SDK compatible tool request body fixture")
  void case007() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > normalizes tool call IDs for the selected model family")
  void case008() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > bridges tool results for Mistral-family models and honors compatibility overrides")
  void case009() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > requires reasoning for DeepSeek models, providers, and endpoints unless explicitly overridden")
  void case010() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > posts to the configured compatible endpoint and parses text usage")
  void case011() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > ignores events after the done sentinel")
  void case012() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > ignores bare null frames between deltas")
  void case013() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > accepts nullable usage and preserves provider fields")
  void case014() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > assembles indexless parallel tool calls across sparse chunks")
  void case015() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > rejects a stream without a required finish reason")
  void case016() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > infers stop when finish reasons are optional")
  void case017() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > normalizes the end finish reason to stop")
  void case018() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > classifies provider error finish reasons")
  void case019() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > preserves explicit provider error events")
  void case020() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > maps Z.AI's model_context_window_exceeded finish to a length finish")
  void case021() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > preserves content-filter finishes in the common reason algebra")
  void case022() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > maps Z.AI's sensitive finish to a content-filter finish")
  void case023() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > names the content filter that blocked a response")
  void case024() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > preserves late text and reasoning for replay without changing the finished tool call")
  void case025() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > replays the latest reasoning_opaque with the concatenated reasoning text")
  void case026() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > keeps a reasoning_opaque that arrives without reasoning text")
  void case027() {}

  @Test
  @Disabled("needs: ai/src/protocols/openai-chat.ts (route/client, route/transport, ai test lib, providers unported)")
  @DisplayName("OpenAI-compatible Chat route > rejects tool changes after a terminal chunk")
  void case028() {}

}
