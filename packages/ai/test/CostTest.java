package opencode.ai;

import static effect4j.test.Expect.closeTo;
import static effect4j.test.Expect.expect;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Upstream {@code packages/ai/test/cost.test.ts}: {@code describe("estimateCost")} with one {@code test.each}. */
@DisplayName("estimateCost")
class CostTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode j(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** The four {@code cases} rows: name, cost, usage (JSON form of {@code new Usage({...})}), expected USD. */
    static Stream<Arguments> cases() {
        return Stream.of(
                Arguments.of(
                        "per-token prices with cache reads, the first cache write lifetime and reasoning at the output price",
                        j("{\"text\":{\"input\":{\"price\":2,\"cache\":{\"read\":0.2,\"write\":{\"5m\":2.5,\"1h\":4}}},"
                                + "\"output\":{\"price\":10}}}"),
                        j("{\"inputTokens\":1000,\"nonCachedInputTokens\":600,\"cacheReadInputTokens\":300,"
                                + "\"cacheWriteInputTokens\":100,\"outputTokens\":500,\"reasoningTokens\":200}"),
                        (600 * 2 + 300 * 0.2 + 100 * 2.5 + 500 * 10) / 1_000_000.0),
                Arguments.of(
                        "an override whose context condition holds",
                        j("{\"text\":{\"input\":{\"price\":2,\"overrides\":[{\"when\":{\"context\":{\"gt\":1000}},\"price\":4}]},"
                                + "\"output\":{\"price\":10,\"overrides\":[{\"when\":{\"context\":{\"gt\":1000}},\"price\":15}]}}}"),
                        j("{\"inputTokens\":2000,\"outputTokens\":100}"),
                        (2000 * 4 + 100 * 15) / 1_000_000.0),
                Arguments.of(
                        "a matching multiplier on text, one naming an unknown condition skipped, web search per 1,000 unscaled",
                        j("{\"text\":{\"input\":{\"price\":2},\"output\":{\"price\":10}},\"webSearch\":{\"price\":10},"
                                + "\"multipliers\":[{\"when\":{\"serviceTier\":{\"equals\":\"priority\"}},\"factor\":{\"text\":2}},"
                                + "{\"when\":{\"not\":{\"region\":{\"equals\":\"global\"}}},\"factor\":1.1}]}"),
                        j("{\"inputTokens\":1000,\"outputTokens\":100,\"webSearches\":3}"),
                        ((1000 * 2 + 100 * 10) * 2) / 1_000_000.0 + (3 * 10) / 1000.0),
                Arguments.of(
                        "per-image output and per-second audio input",
                        j("{\"image\":{\"output\":{\"price\":0.04,\"unit\":\"image\"}},"
                                + "\"audio\":{\"input\":{\"price\":0.001,\"unit\":\"second\"}}}"),
                        j("{\"image\":{\"output\":{\"images\":2}},\"audio\":{\"input\":{\"seconds\":30}}}"),
                        2 * 0.04 + 30 * 0.001));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void estimateCostCase(String name, JsonNode cost, JsonNode usage, double usd) {
        Map<String, Object> facts = new HashMap<>();
        facts.put("context", usage.get("inputTokens") == null ? null : usage.get("inputTokens").asDouble());
        facts.put("serviceTier", "priority");
        facts.put("batch", false);
        expect(Cost.estimateCost(cost, usage, facts)).toEqual(closeTo(usd, 12));
    }
}
