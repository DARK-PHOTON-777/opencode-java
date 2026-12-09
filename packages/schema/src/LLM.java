package opencode.schema;

import effect4j.Schema;

/** Upstream {@code export * as LLM from "./llm.js"}. */
public final class LLM {
    private LLM() {}

    public static final Schema<Object> FinishReason =
        Schema.literals("stop", "length", "tool-calls", "content-filter", "error", "unknown");
}
