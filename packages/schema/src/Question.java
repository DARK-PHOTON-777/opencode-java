package opencode.schema;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.List;

/** Upstream {@code export * as Question from "./question.js"}. */
public final class Question {
    private Question() {}

    private static final Schema<Rec> Option = Schema.struct(
        "label", Schema.string().annotate("description", "Display text (1-5 words, concise)"),
        "description", Schema.string().annotate("description", "Explanation of choice"));

    public record Prompt(String question, String header, List<Rec> options, Boolean multiple) implements Schema.Codec {}

    public static final Schema<Rec> Prompt = Schema.struct(
        "question", Schema.string().annotate("description", "Complete question"),
        "header", Schema.string().annotate("description", "Very short label (max 30 chars)"),
        "options", Schema.array(Option).annotate("description", "Available choices"),
        "multiple", optional(Schema.bool()).annotate("description", "Allow selecting multiple choices"))
        .annotate("identifier", "Question.Prompt");

    /** {@code Answer = ReadonlyArray<string>}. */
    public static final Schema<List<String>> Answer =
        Schema.array(Schema.string()).annotate("identifier", "Question.Answer");
}
