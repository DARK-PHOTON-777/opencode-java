package opencode.ai.protocols;

// Port of ai/src/protocols/system-one.ts (`export const SystemOne = { Answer, Response, encodeBody, encodeQuestions,
// toAnswer, toResponse, protocol, api }`).
//
// System One's decision API: questions keyed by name, media placed where the model's `mediaInput` says, and answers
// mapped back to the request's question order. Schema structs are read as Jackson trees with the same field rules.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Effect;
import effect4j.Http;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.Api;
import opencode.ai.Decision.ChoiceAnswerRecord;
import opencode.ai.Decision.ChoiceQuestionRecord;
import opencode.ai.Decision.DecisionAnswer;
import opencode.ai.Decision.DecisionErrorAnswerRecord;
import opencode.ai.Decision.DecisionModelCompatibility;
import opencode.ai.Decision.DecisionPart;
import opencode.ai.Decision.DecisionQuestion;
import opencode.ai.Decision.DecisionRequest;
import opencode.ai.Decision.DecisionResponse;
import opencode.ai.Decision.JsonPart;
import opencode.ai.Decision.MediaPart;
import opencode.ai.Decision.PredicateAnswerRecord;
import opencode.ai.Decision.PredicateQuestionRecord;
import opencode.ai.Decision.ScoreAnswerRecord;
import opencode.ai.Decision.ScoreQuestionRecord;
import opencode.ai.Decision.TextPart;
import opencode.ai.Media;
import opencode.ai.protocols.utils.MediaUsage;
import opencode.ai.route.Decision.ResponseContext;
import opencode.ai.route.MediaProtocol;
import opencode.ai.schema.Errors.AIError;
import opencode.ai.schema.Events.Cost;
import opencode.ai.schema.Events.Usage;
import opencode.ai.schema.Options;

public final class SystemOne {
    private SystemOne() {}

    public static final String DEFAULT_BASE_URL = "https://api.typesafe.ai/v1";
    static final String ID = "system-one";
    static final String NAME = "System One";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final MediaProtocol.Identity DOCUMENT_ROUTE =
            MediaProtocol.identity(ID, NAME, "typesafe-ai");

    /** Upstream {@code audioFormats}: OpenRouter's {@code input_audio} names for MIME subtypes that aren't one. */
    static final Map<String, String> AUDIO_FORMATS = Map.of(
            "x-wav", "wav", "wave", "wav", "vnd.wave", "wav", "x-m4a", "m4a", "x-aiff", "aiff", "x-flac", "flac");

    /** The System One body without {@code model}; media goes where the model's {@code mediaInput} says, else fallback. */
    public static Effect<Map<String, Object>, AIError> encodeBody(DecisionRequest request, String fallback) {
        return encodeQuestions(request.questions()).flatMap(questions -> {
            String compat = mediaInputOf(request);
            return placeMedia(request, compat == null ? fallback : compat).map(placed -> {
                Map<String, Object> body = new LinkedHashMap<>();
                Map<String, Object> merged = Options.mergeJsonRecords(OpenAIEmbeddings.asJson(request.native_()),
                        request.http() == null || request.http().body() == null ? null : request.http().body());
                if (merged != null) body.putAll(merged);
                body.putAll(placed);
                body.put("questions", questions);
                return body;
            });
        });
    }

    private static String mediaInputOf(DecisionRequest request) {
        Object compatibility = request.model().fields() == null ? null : request.model().fields().get("compatibility");
        if (compatibility instanceof DecisionModelCompatibility c) return c.mediaInput();
        if (compatibility instanceof Map<?, ?> map && map.get("mediaInput") instanceof String s) return s;
        return null;
    }

    /** Each question keyed by its name, by kind: predicates are {@code noul}, scores and choices are lists or keys. */
    public static Effect<Map<String, Object>, AIError> encodeQuestions(List<DecisionQuestion> questions) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (DecisionQuestion question : questions) {
            if (question instanceof PredicateQuestionRecord predicate) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("type", "noul");
                item.put("instructions", predicate.instructions());
                if (predicate.criteria() != null) {
                    Map<String, Object> criteria = new LinkedHashMap<>();
                    criteria.put("trueText", predicate.criteria().trueText());
                    criteria.put("falseText", predicate.criteria().falseText());
                    item.put("criteria", criteria);
                }
                out.put(predicate.name(), item);
            } else if (question instanceof ScoreQuestionRecord score) {
                List<String> criteria = new ArrayList<>();
                for (ScoreQuestionRecord.Level level : score.levels()) {
                    criteria.add(level.description() == null ? level.label() : level.label() + ": " + level.description());
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("type", "score");
                item.put("instructions", score.instructions());
                item.put("criteria", criteria);
                out.put(score.name(), item);
            } else if (question instanceof ChoiceQuestionRecord choice) {
                // Options are map keys, so `true` is sent as "true" and mapped back by `choiceValue`.
                List<String> keys = new ArrayList<>();
                for (ChoiceQuestionRecord.Choice option : choice.choices()) keys.add(String.valueOf(option.value()));
                if (new java.util.HashSet<>(keys).size() != keys.size())
                    return Effect.fail(Shared.invalidRequest("Decision choice options are sent as string keys; \""
                            + choice.name() + "\" has a boolean and a string with the same text"));
                Map<String, Object> criteria = new LinkedHashMap<>();
                for (ChoiceQuestionRecord.Choice option : choice.choices()) {
                    criteria.put(String.valueOf(option.value()), option.description() == null ? "" : option.description());
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("type", "choice");
                item.put("instructions", choice.instructions());
                item.put("criteria", criteria);
                out.put(choice.name(), item);
            }
        }
        return Effect.succeed(out);
    }

    /** A lone text or JSON part is the state itself; several are a list. */
    static Object state(List<Object> items) {
        return items.size() == 1 ? items.get(0) : items;
    }

    /** A text or JSON part as plain state; a media part has none. */
    static Object plain(DecisionPart part) {
        if (part instanceof TextPart text) return text.text();
        if (part instanceof JsonPart json) return json.value();
        return null;
    }

    /** A media part as a Chat Completions content part; {@code files} sends other media, such as PDFs, as file parts. */
    static Effect<Object, AIError> stateItem(DecisionPart part, boolean files) {
        if (!(part instanceof MediaPart media)) return Effect.succeed(plain(part));
        Media.Asset asset = media.media();
        if (!files && !isMedia(asset.kind()))
            return Effect.fail(unsupported(asset, "images, audio and video"));
        return Shared.requireInlineMedia(NAME, asset).map(inline -> {
            Map<String, Object> out = new LinkedHashMap<>();
            switch (asset.kind()) {
                case IMAGE -> {
                    out.put("type", "image_url");
                    out.put("image_url", Map.of("url", inline.dataUrl()));
                }
                case VIDEO -> {
                    out.put("type", "video_url");
                    out.put("video_url", Map.of("url", inline.dataUrl()));
                }
                case AUDIO -> {
                    String format = inline.mime().substring("audio/".length()).toLowerCase(java.util.Locale.ROOT);
                    out.put("type", "input_audio");
                    out.put("input_audio", Map.of("data", inline.base64(), "format",
                            AUDIO_FORMATS.getOrDefault(format, format)));
                }
                default -> {
                    Map<String, Object> file = new LinkedHashMap<>();
                    file.put("file_data", inline.dataUrl());
                    if (media.filename() != null) file.put("filename", media.filename());
                    out.put("type", "file");
                    out.put("file", file);
                }
            }
            return out;
        });
    }

    static boolean isMedia(Media.Kind kind) {
        return kind == Media.Kind.IMAGE || kind == Media.Kind.AUDIO || kind == Media.Kind.VIDEO;
    }

    static AIError unsupported(Media.Asset asset, String accepted) {
        return Shared.unsupportedOperation("decision.media", NAME + " takes " + accepted + " here; got "
                + asset.mediaType(), null, null, null);
    }

    /** Places media per the compatibility's {@code mediaInput}: state, chat messages, root lists, or image references. */
    static Effect<Map<String, Object>, AIError> placeMedia(DecisionRequest request, String mediaInput) {
        List<DecisionPart> parts = request.input();
        List<Media.Asset> media = new ArrayList<>();
        for (DecisionPart part : parts) {
            if (part instanceof MediaPart m) media.add(m.media());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (media.isEmpty()) {
            out.put("state", state(plainParts(parts)));
            return Effect.succeed(out);
        }
        if ("state".equals(mediaInput)) {
            return Effect.forEach(parts, part -> stateItem(part, true)).map(items -> {
                out.put("state", items);
                return out;
            });
        }
        if ("state.messages".equals(mediaInput)) {
            return Effect.forEach(parts, part -> part instanceof MediaPart
                    ? stateItem(part, false)
                    : Effect.succeed(Map.of("type", "text", "text", part instanceof TextPart t ? t.text()
                            : Shared.encodeJson(((JsonPart) part).value())))).map(content -> {
                Map<String, Object> message = new LinkedHashMap<>();
                message.put("role", "user");
                message.put("content", content);
                out.put("state", Map.of("messages", List.of(message)));
                return out;
            });
        }
        if ("root".equals(mediaInput)) {
            Map<Media.Kind, String> lists = new LinkedHashMap<>();
            lists.put(Media.Kind.IMAGE, "images");
            lists.put(Media.Kind.AUDIO, "audio");
            lists.put(Media.Kind.VIDEO, "videos");
            for (Media.Asset asset : media) {
                if (!lists.containsKey(asset.kind())) return Effect.fail(unsupported(asset, "images, audio and video"));
            }
            return Effect.forEach(media, asset -> Shared.requireInlineMedia(NAME, asset)).map(inline -> {
                List<Object> parts2 = new ArrayList<>();
                for (DecisionPart part : parts) if (!(part instanceof MediaPart)) parts2.add(plain(part));
                out.put("state", state(parts2));
                for (Map.Entry<Media.Kind, String> list : lists.entrySet()) {
                    List<String> items = new ArrayList<>();
                    for (int index = 0; index < media.size(); index++) {
                        if (media.get(index).kind() == list.getKey()) items.add(inline.get(index).dataUrl());
                    }
                    if (!items.isEmpty()) out.put(list.getValue(), items);
                }
                return out;
            });
        }
        for (Media.Asset asset : media) {
            if (asset.kind() != Media.Kind.IMAGE) return Effect.fail(unsupported(asset, "images"));
        }
        return Effect.forEach(media, asset -> Shared.requireInlineMedia(NAME, asset)).map(inline -> {
            // Every occurrence of a reference string in the body is replaced with its image, so it is not ordinary text.
            List<Object> items = new ArrayList<>();
            int next = 0;
            for (DecisionPart part : parts) {
                if (part instanceof MediaPart) {
                    items.add("<image-" + (next + 1) + ">");
                    next++;
                } else {
                    items.add(plain(part));
                }
            }
            Map<String, Object> assets = new LinkedHashMap<>();
            for (int index = 0; index < inline.size(); index++) {
                Map<String, Object> image = new LinkedHashMap<>();
                image.put("type", "image");
                image.put("format", inline.get(index).mime().substring("image/".length()));
                image.put("data_base64", inline.get(index).base64());
                assets.put("<image-" + (index + 1) + ">", image);
            }
            out.put("state", items);
            out.put("assets", assets);
            return out;
        });
    }

    private static List<Object> plainParts(List<DecisionPart> parts) {
        List<Object> items = new ArrayList<>();
        for (DecisionPart part : parts) {
            Object value = plain(part);
            if (value != null) items.add(value);
        }
        return items;
    }

    /** The answers keyed by question name, mapped back to the request's question order. */
    public static Effect<DecisionResponse, AIError> toResponse(JsonNode data, DecisionRequest request, String metadataKey,
            MediaProtocol.Text output) {
        return Effect.suspend(() -> {
            List<String> names = new ArrayList<>();
            for (DecisionQuestion question : request.questions()) names.add(question.name());
            JsonNode answers = data.get("answers");
            if (answers == null || answers.size() != names.size()
                    || !names.stream().allMatch(name -> answers.has(name)))
                return Effect.fail(output.invalid("System One answers do not match the requested questions", null));
            List<DecisionAnswer> out = new ArrayList<>();
            for (DecisionQuestion question : request.questions()) {
                out.add(toAnswer(question, answers.get(question.name())));
            }
            JsonNode usage = data.get("usage");
            Usage decodedUsage = null;
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("model", data.get("model").asText());
            if (usage != null) {
                Integer input = usage.get("input_tokens") == null ? null : usage.get("input_tokens").asInt();
                Integer outputTokens = usage.get("output_tokens") == null ? null : usage.get("output_tokens").asInt();
                Double cost = usage.get("cost") == null ? null : usage.get("cost").asDouble();
                decodedUsage = new Usage(null,
                        MediaUsage.dbl(input), MediaUsage.dbl(outputTokens),
                        null, null, null, null,
                        MediaUsage.dbl(Shared.totalTokens(input, outputTokens, null)),
                        null, null, null, null, null,
                        cost == null ? null : new Cost(cost, "provider"),
                        null);
                metadata.put("usage", MAPPER.convertValue(usage, Map.class));
            }
            if (data.get("id") != null) metadata.put("responseId", data.get("id").asText());
            if (data.get("provider") != null) metadata.put("provider", data.get("provider").asText());
            JsonNode providerMetadata = data.get("provider_metadata");
            if (providerMetadata != null && providerMetadata.get(metadataKey) != null) {
                metadata.putAll(MAPPER.convertValue(providerMetadata.get(metadataKey), Map.class));
            }
            Map<String, Map<String, Object>> native_ = Map.of(metadataKey, metadata);
            return Effect.succeed(new DecisionResponse(out, decodedUsage, native_));
        });
    }

    /** Maps one System One answer to the question it answers. */
    public static DecisionAnswer toAnswer(DecisionQuestion question, JsonNode answer) {
        String type = answer.get("type").asText();
        if ("refusal".equals(type)) {
            JsonNode message = answer.get("message");
            return new DecisionErrorAnswerRecord(question.name(), "refusal", null,
                    message == null ? null : message.asText());
        }
        if ("noul".equals(type)) return new PredicateAnswerRecord(question.name(), answer.get("noul").asDouble());
        if ("choice".equals(type)) {
            List<ChoiceQuestionRecord.Choice> choices = question instanceof ChoiceQuestionRecord c ? c.choices() : List.of();
            List<ChoiceAnswerRecord.ChoiceProbability> probabilities = new ArrayList<>();
            for (Map.Entry<String, Double> entry : probabilityMap(answer.get("probabilities")).entrySet()) {
                probabilities.add(new ChoiceAnswerRecord.ChoiceProbability(choiceValue(choices, entry.getKey()),
                        entry.getValue()));
            }
            probabilities.sort(Comparator.comparingInt(p -> rank(choices, String.valueOf(p.value()))));
            return new ChoiceAnswerRecord(question.name(), choiceValue(choices, answer.get("choice").asText()),
                    probabilities, answer.get("confidence").asDouble());
        }
        List<ScoreQuestionRecord.Level> levels = question instanceof ScoreQuestionRecord s ? s.levels() : List.of();
        List<ScoreAnswerRecord.ScoreProbability> probabilities = new ArrayList<>();
        for (Map.Entry<String, Double> entry : probabilityMap(answer.get("probabilities")).entrySet()) {
            int value = Integer.parseInt(entry.getKey().trim());
            String label = value >= 0 && value < levels.size() ? levels.get(value).label() : entry.getKey();
            probabilities.add(new ScoreAnswerRecord.ScoreProbability(value, label, entry.getValue()));
        }
        probabilities.sort(Comparator.comparingInt(ScoreAnswerRecord.ScoreProbability::value));
        return new ScoreAnswerRecord(question.name(), answer.get("score").asDouble(), probabilities,
                answer.get("confidence").asDouble());
    }

    private static Map<String, Double> probabilityMap(JsonNode node) {
        Map<String, Double> out = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> out.put(entry.getKey(), entry.getValue().asDouble()));
        return out;
    }

    /** The choice value for a key: the option whose string form is the key, or the key itself. */
    static Object choiceValue(List<ChoiceQuestionRecord.Choice> choices, String key) {
        for (ChoiceQuestionRecord.Choice choice : choices) {
            if (String.valueOf(choice.value()).equals(key)) return choice.value();
        }
        return key;
    }

    private static int rank(List<ChoiceQuestionRecord.Choice> choices, String key) {
        for (int index = 0; index < choices.size(); index++) {
            if (String.valueOf(choices.get(index).value()).equals(key)) return index;
        }
        return choices.size();
    }

    /** The protocol: System One reads the decision document and answers each question in request order. */
    public static final opencode.ai.route.Decision.Protocol protocol = new opencode.ai.route.Decision.Protocol() {
        @Override
        public String id() {
            return ID;
        }

        @Override
        public String name() {
            return NAME;
        }

        @Override
        public Boolean inlineMedia() {
            return true;
        }

        @Override
        public Effect<Map<String, Object>, AIError> bodyFrom(DecisionRequest request) {
            return encodeBody(request, "assets").map(body -> {
                Map<String, Object> out = new LinkedHashMap<>(body);
                out.put("model", request.model().id());
                return out;
            });
        }

        @Override
        public Effect<DecisionResponse, AIError> responseDecode(Http.Response response, ResponseContext context) {
            return DOCUMENT_ROUTE.text(response).flatMap(output -> {
                JsonNode data;
                try {
                    data = MAPPER.readTree(output.body());
                } catch (Exception cause) {
                    return Effect.fail(output.invalid(NAME + " returned an invalid response", cause));
                }
                if (data == null || data.get("model") == null || data.get("answers") == null
                        || !data.get("answers").isObject())
                    return Effect.fail(output.invalid(NAME + " returned an invalid response", null));
                return toResponse(data, context.request(), context.metadataKey(), output);
            });
        }
    };

    /** The API any host of this format binds with its own base URL and auth. */
    public static final Api.Decision api = Api.http(new Api.DecisionInput(ID, protocol, "/systemone", null, null));
}
