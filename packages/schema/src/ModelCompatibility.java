package opencode.schema;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Upstream {@code schema/src/model-compatibility.ts} (no namespace export). */
public final class ModelCompatibility {
    private ModelCompatibility() {}

    /** {@code "reasoning" | "reasoning_content" | "reasoning_text" | (string & {})}. */
    public static final Schema<Object> ReasoningField = Schema.<Object>union(
        Schema.literals("reasoning", "reasoning_content", "reasoning_text"),
        Schema.string()).annotate("identifier", "Model.ReasoningField");

    public static final Schema<Object> MaxTokensField =
        Schema.literals("max_completion_tokens", "max_tokens").annotate("identifier", "Model.MaxTokensField");

    /** Where a System One decision host reads media, from models.dev {@code compatibility.media_input}. */
    public static final Schema<Object> MediaInput =
        Schema.literals("assets", "state", "root").annotate("identifier", "Model.MediaInput");

    public static final Schema<Object> CacheFormat =
        Schema.literals("anthropic", "alibaba").annotate("identifier", "Model.CacheFormat");

    public record Compatibility(Object reasoningField, Boolean requireReasoning, Object maxTokensField,
                         Boolean requireFinishReason, Boolean requireAssistantAfterTool,
                         Boolean supportsPromptCacheKey, Boolean streamUsage, Object cacheFormat,
                         Boolean requireSignature, Boolean supportsThinkingBlockBinding,
                         Boolean supportsEffortUpdates, Boolean supportsSystemUpdates, Object mediaInput)
        implements Schema.Codec {}

    /** Upstream {@code Compatibility} (record {@code Compatibility} in Java). */
    public static final Schema<Rec> Compatibility = Schema.struct(
        // OpenAI Chat: assistant-message field that carries reasoning. Unset uses the streamed field, else `reasoning_content`.
        "reasoningField", optional(ReasoningField),
        // OpenAI Chat: send the reasoning field on every prior assistant message, even when empty.
        "requireReasoning", optional(Schema.bool()),
        // OpenAI Chat: body field for the output token limit. Unset detects it from the provider.
        "maxTokensField", optional(MaxTokensField),
        // OpenAI Chat: fail a stream that ends without `finish_reason`. Defaults to true.
        "requireFinishReason", optional(Schema.bool()),
        // OpenAI Chat: insert an assistant message between a tool result and the next user message.
        "requireAssistantAfterTool", optional(Schema.bool()),
        // OpenAI Chat, OpenAI Responses and Mistral: whether the endpoint accepts `prompt_cache_key`.
        "supportsPromptCacheKey", optional(Schema.bool()),
        // OpenAI Chat: request usage in the stream with `stream_options.include_usage`. Defaults to true.
        "streamUsage", optional(Schema.bool()),
        // Prompt-cache marker syntax the endpoint accepts. Overrides the route default.
        "cacheFormat", optional(CacheFormat),
        // Anthropic Messages: drop prior thinking blocks without a signature. Unset detects from the provider.
        "requireSignature", optional(Schema.bool()),
        // Anthropic Messages and Bedrock Converse: thinking-prefix mismatch controls. Overrides model-ID detection.
        "supportsThinkingBlockBinding", optional(Schema.bool()),
        // Anthropic Messages and OpenAI Responses: per-message effort updates. Overrides model-ID detection.
        "supportsEffortUpdates", optional(Schema.bool()),
        // Anthropic Messages: accepts system messages mid-conversation. Overrides model-ID detection.
        "supportsSystemUpdates", optional(Schema.bool()),
        // System One: where the decision host reads media. Unset keeps the route default.
        "mediaInput", optional(MediaInput)).annotate("identifier", "Model.Compatibility");

    private static final Set<String> modelOnly =
        Set.of("supportsThinkingBlockBinding", "supportsEffortUpdates", "supportsSystemUpdates");

    private static Map<String, Schema<?>> providerFields() {
        Map<String, Schema<?>> m = new LinkedHashMap<>();
        Compatibility.fields().forEach((k, v) -> {
            if (!modelOnly.contains(k)) m.put(k, v);
        });
        return m;
    }

    /** Provider defaults inherited by its models. Model-version features stay model-only. */
    public static final Schema<Rec> ProviderCompatibility =
        Schema.struct(providerFields()).annotate("identifier", "Provider.Compatibility");
}
