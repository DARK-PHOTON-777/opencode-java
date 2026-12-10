package opencode.ai;

import effect4j.Effect;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

/**
 * Upstream {@code decision.ts}: the input, questions, answers, model and call API of a decision request.
 *
 * <p>Schemas are {@link Schema} values; the decoded parts, questions and answers are the records below, with the upstream
 * field names. A question's {@code type} tag selects its record; answers mirror it with an extra {@code error} case.
 */
public final class Decision {
    private Decision() {}

    // ---------------------------------------------------------------------------
    // Input
    // ---------------------------------------------------------------------------

    /**
     * Stand-in for {@code Media.AssetSchema} until the media port defines it: a decoded asset is a {@link Media.Asset}.
     */
    static final Schema<Object> ASSET = Schema.declare(value -> value instanceof Media.Asset, "Media.Asset");

    public static final Schema<Rec> DecisionTextPart =
            Schema.struct("type", Schema.literal("text"), "text", Schema.string());
    public static final Schema<Rec> DecisionJsonPart =
            Schema.struct("type", Schema.literal("json"), "value", Schema.json());
    public static final Schema<Rec> DecisionMediaPart = Schema.struct(
            "type", Schema.literal("media"),
            "media", ASSET,
            "filename", Schema.optional(Schema.string()));
    public static final Schema<Object> DecisionPartSchema =
            Schema.union(erase(DecisionTextPart), erase(DecisionJsonPart), erase(DecisionMediaPart))
                    .pipe(Schema.toTaggedUnion("type"));

    /** Views a struct schema as {@code Schema<Object>} so the part schemas unify into one union. */
    @SuppressWarnings("unchecked")
    static Schema<Object> erase(Schema<?> schema) {
        return (Schema<Object>) schema;
    }

    /** A decoded decision part (upstream {@code DecisionPart}). */
    public sealed interface DecisionPart permits TextPart, JsonPart, MediaPart {
        String type();
    }

    public record TextPart(String text) implements DecisionPart {
        @Override
        public String type() {
            return "text";
        }
    }

    public record JsonPart(Object value) implements DecisionPart {
        @Override
        public String type() {
            return "json";
        }
    }

    public record MediaPart(Media.Asset media, String filename) implements DecisionPart {
        @Override
        public String type() {
            return "media";
        }
    }

    /** A media part as input: {@code media} may be plain data, with {@code mediaType} naming its type when it can't. */
    public record DecisionMediaPartInput(Object media, String mediaType, String filename) {}

    /** A part as input: a decoded part, or a media part with plain data (upstream {@code DecisionPartInput}). */
    public interface DecisionPartInput {}

    // ---------------------------------------------------------------------------
    // Questions
    // ---------------------------------------------------------------------------

    /** Choice values are typed: {@code true} and {@code "true"} are different values. */
    public static final Schema<Object> ChoiceValue = Schema.union(Schema.string(), Schema.bool());

    public static final Schema<Rec> PredicateQuestion = Schema.struct(
            "name", Schema.string(),
            "type", Schema.literal("predicate"),
            "instructions", Schema.string(),
            // What counts as true and as false, for statements the instructions alone leave ambiguous.
            "criteria", Schema.optional(Schema.struct(
                    "true", Schema.optional(Schema.string()),
                    "false", Schema.optional(Schema.string()))));

    public static final Schema<Rec> ChoiceQuestion = Schema.struct(
            "name", Schema.string(),
            "type", Schema.literal("choice"),
            "instructions", Schema.string(),
            "choices", Schema.array(Schema.struct(
                    "value", ChoiceValue,
                    "description", Schema.optional(Schema.string()))));

    public static final Schema<Rec> ScoreQuestion = Schema.struct(
            "name", Schema.string(),
            "type", Schema.literal("score"),
            "instructions", Schema.string(),
            "levels", Schema.array(Schema.struct(
                    "label", Schema.string(),
                    "description", Schema.optional(Schema.string()))));

    /** A decision question, tagged by {@code type} (upstream {@code DecisionQuestion}). */
    public sealed interface DecisionQuestion permits PredicateQuestionRecord, ChoiceQuestionRecord, ScoreQuestionRecord {
        String name();

        String type();
    }

    /** A predicate question: a true or false statement. */
    public record PredicateQuestionRecord(String name, String instructions, Criteria criteria)
            implements DecisionQuestion {
        @Override
        public String type() {
            return "predicate";
        }

        /** What counts as true and as false, for statements the instructions alone leave ambiguous. */
        public record Criteria(String trueText, String falseText) {}
    }

    /** A choice question: one of several typed values. */
    public record ChoiceQuestionRecord(String name, String instructions, List<Choice> choices)
            implements DecisionQuestion {
        @Override
        public String type() {
            return "choice";
        }

        public record Choice(Object value, String description) {}
    }

    /** A score question: an ordered scale of labelled levels. */
    public record ScoreQuestionRecord(String name, String instructions, List<Level> levels) implements DecisionQuestion {
        @Override
        public String type() {
            return "score";
        }

        public record Level(String label, String description) {}
    }

    /** Questions of one request (upstream {@code DecisionQuestionList}): non-empty, with unique names. */
    public static final Schema<List<Object>> DecisionQuestionList = Schema.array(
                    Schema.union(erase(PredicateQuestion), erase(ChoiceQuestion), erase(ScoreQuestion))
                    .pipe(Schema.toTaggedUnion("type")))
            .check(Schema.isMinLength(1));

    /** The uniqueness refinement of {@link #DecisionQuestionList}: "Decision question names must be unique". */
    static void requireUniqueNames(List<DecisionQuestion> questions) {
        if (questions.stream().map(DecisionQuestion::name).distinct().count() != questions.size()) {
            throw new IllegalArgumentException("Decision question names must be unique");
        }
    }

    // ---------------------------------------------------------------------------
    // Answers
    // ---------------------------------------------------------------------------

    /** A probability in 0..1. */
    public static final Schema<Number> Probability = Schema.number().check(Schema.isBetween(0, 1));

    public static final Schema<Rec> PredicateAnswer = Schema.struct(
            "name", Schema.string(),
            "type", Schema.literal("predicate"),
            "probability", Probability);

    public static final Schema<Rec> ChoiceAnswer = Schema.struct(
            "name", Schema.string(),
            "type", Schema.literal("choice"),
            "choice", ChoiceValue,
            "probabilities", Schema.array(Schema.struct("value", ChoiceValue, "probability", Probability)),
            "confidence", Probability);

    /** {@code score} is the probability-weighted level index; {@code probabilities} has one entry per level. */
    public static final Schema<Rec> ScoreAnswer = Schema.struct(
            "name", Schema.string(),
            "type", Schema.literal("score"),
            "score", Schema.number(),
            "probabilities", Schema.array(Schema.struct(
                    "value", Schema.integer(), "label", Schema.string(), "probability", Probability)),
            "confidence", Probability);

    /** Why a question has no answer: the host refused it, or gave a reason this package does not recognize. */
    public static final Schema<Object> DecisionErrorReason = Schema.literals("refusal", "unknown");

    /** This one question has no answer; the other answers still came back. */
    public static final Schema<Rec> DecisionErrorAnswer = Schema.struct(
            "name", Schema.string(),
            "type", Schema.literal("error"),
            "reason", DecisionErrorReason,
            // The host's own reason, when it differs from `reason`.
            "raw", Schema.optional(Schema.string()),
            "message", Schema.optional(Schema.string()));

    /** An answer, tagged by {@code type} (upstream {@code DecisionAnswer}). */
    public sealed interface DecisionAnswer permits PredicateAnswerRecord, ChoiceAnswerRecord, ScoreAnswerRecord,
            DecisionErrorAnswerRecord {
        String name();

        String type();
    }

    public record PredicateAnswerRecord(String name, double probability) implements DecisionAnswer {
        @Override
        public String type() {
            return "predicate";
        }
    }

    public record ChoiceAnswerRecord(String name, Object choice, List<ChoiceProbability> probabilities,
                                     double confidence) implements DecisionAnswer {
        @Override
        public String type() {
            return "choice";
        }

        public record ChoiceProbability(Object value, double probability) {}
    }

    public record ScoreAnswerRecord(String name, double score, List<ScoreProbability> probabilities, double confidence)
            implements DecisionAnswer {
        @Override
        public String type() {
            return "score";
        }

        public record ScoreProbability(int value, String label, double probability) {}
    }

    public record DecisionErrorAnswerRecord(String name, String reason, String raw, String message)
            implements DecisionAnswer {
        @Override
        public String type() {
            return "error";
        }
    }

    // ---------------------------------------------------------------------------
    // Model
    // ---------------------------------------------------------------------------

    /** Host quirks a protocol adapts to, like {@code LanguageModelCompatibility} for language models. */
    public record DecisionModelCompatibility(String mediaInput) {
        /** Upstream {@code DecisionModelCompatibility.make}: accepts the record or its input fields. */
        public static DecisionModelCompatibility make(Object input) {
            return input instanceof DecisionModelCompatibility c ? c : new DecisionModelCompatibility((String) input);
        }
    }

    /** A model on a decision API: the plain {@code Model} record of kind {@code decision}. */
    public static final Schema<Object> DecisionModelSchema =
            Schema.declare(value -> Model.isModel(value, "decision"), "Decision.Model");

    // ---------------------------------------------------------------------------
    // Request and response
    // ---------------------------------------------------------------------------

    /** A normalized decision request, the plain object {@code Decision.request(...)} returns. */
    public record DecisionRequest(Model model, List<DecisionPart> input, List<DecisionQuestion> questions,
                                  Map<String, Map<String, Object>> native_, Options.RequestHttpOptions http) {}

    /** Input accepted by {@code Decision.request} and {@code generate}: parts or one plain JSON value. */
    public record DecisionRequestInput(Model model, Object input, List<DecisionQuestion> questions,
                                       Map<String, Map<String, Object>> native_, Options.RequestHttpOptions http) {}

    /** The decision response (upstream {@code DecisionResponse}). */
    public record DecisionResponse(List<DecisionAnswer> answers, Usage usage, Map<String, Map<String, Object>> native_) {}

    /** Normalize decision request input into a plain {@link DecisionRequest}; a plain object input becomes one json part. */
    public static DecisionRequest request(DecisionRequestInput input) {
        List<DecisionPart> parts;
        if (input.input() instanceof List<?> list) {
            parts = new ArrayList<>();
            for (Object part : list) parts.add(decisionPart(part));
        } else {
            parts = List.of(new JsonPart(input.input()));
        }
        return new DecisionRequest(input.model(), parts, input.questions(), input.native_(), input.http());
    }

    /** A media part becomes a media asset through {@code Media.make}; other parts are already decoded. */
    private static DecisionPart decisionPart(Object part) {
        if (part instanceof DecisionPart decoded) return decoded;
        if (part instanceof DecisionMediaPartInput media) {
            return new MediaPart(Media.make(media.media(), media.mediaType()), media.filename());
        }
        throw new IllegalArgumentException("Unknown decision part: " + part);
    }

    /** Calls the decision API on the model in the AI service (upstream {@code generate}). */
    public static Effect<DecisionResponse, AIError> generate(DecisionRequestInput input) {
        return Effect.suspend(() -> AIService.TAG.use(ai -> ai.decision().generate(request(input))));
    }
}
