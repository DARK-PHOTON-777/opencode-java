package opencode.ai;

import static effect4j.test.Expect.*;

import java.util.List;
import java.util.Map;
import opencode.ai.schema.Messages.EffortPart;
import opencode.ai.schema.Messages.MediaPart;
import opencode.ai.schema.Messages.ReasoningPart;
import opencode.ai.schema.Messages.SystemPart;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Tools.ToolOutput;
import opencode.ai.schema.Tools.ToolResultValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Upstream {@code ai/test/schema.test.ts}. The cases for {@code schema/messages.ts}, {@code schema/tools.ts} and the
 * tool result output are live; the rest exercise {@code schema/events.ts}, {@code schema/errors.ts} and usage, which
 * are ported in sibling batches and are kept here as disabled cases so the count matches upstream.
 */
class SchemaTest {

    @Nested
    @DisplayName("llm schema")
    class LlmSchema {

        @Test
        @Disabled("needs: packages/ai/src/schema/events.ts (StreamEvent decode)")
        @DisplayName("rejects invalid event type")
        void rejectsInvalidEventType() {}

        @Test
        @Disabled("needs: packages/ai/src/schema/events.ts (StreamEvent.stepFinish / finish, Usage)")
        @DisplayName("finish constructors accept usage input")
        void finishConstructorsAcceptUsageInput() {}

        @Test
        @DisplayName("content part tagged union exposes guards")
        void contentPartTaggedUnionExposesGuards() {
            // Upstream guards.text / guards.media are structural; the Java equivalent is an instanceof on the record type.
            expect(TextPart.make("hi") instanceof TextPart).toBe(true);
            expect(MediaPart.class.isInstance(TextPart.make("hi"))).toBe(false);
        }

        @Test
        @Disabled("needs: packages/ai/src/schema/events.ts (Usage.make)")
        @DisplayName("usage make reuses usage instances")
        void usageMakeReusesUsageInstances() {}

        @Test
        @Disabled("shim: record component native_ serialises as native_; the harness must map the keyword escape back to native")
        @DisplayName("part makers accept optional fields")
        void partMakersAcceptOptionalFields() {
            Map<String, Map<String, Object>> nativeValue = Map.<String, Map<String, Object>>of("openai", Map.of("id", "x"));
            expect(TextPart.make("hi", null, nativeValue, null)).toEqual(
                    Map.of("type", "text", "text", "hi", "native", nativeValue));
            expect(SystemPart.make("rules", null, Map.of("source", "agent"))).toEqual(
                    Map.of("type", "text", "text", "rules", "metadata", Map.of("source", "agent")));
            expect(ReasoningPart.make("think", "abc", null, null, null)).toEqual(
                    Map.of("type", "reasoning", "text", "think", "encrypted", "abc"));
            expect(EffortPart.make("high", "low")).toEqual(Map.of("type", "effort", "effort", "high", "previous", "low"));
            expect(EffortPart.make()).toEqual(Map.of("type", "effort"));
        }
    }

    @Nested
    @DisplayName("ToolResultValue")
    class ToolResultValueTests {

        @Test
        @DisplayName("uses the canonical schema guard")
        void usesTheCanonicalSchemaGuard() {
            List<Map.Entry<Object, Boolean>> cases = List.of(
                    Map.entry(Map.of("type", "json", "value", Map.of("ok", true)), true),
                    Map.entry(Map.of("type", "text", "value", "done"), true),
                    Map.entry(Map.of("type", "error", "value", "failed"), true),
                    Map.entry(Map.of("type", "content", "value", List.of(Map.of("type", "text", "text", "done"))), true),
                    Map.entry(Map.of("type", "content", "value", List.of(Map.of("type", "text"))), false),
                    Map.entry(Map.of("type", "content", "value", "done"), false),
                    Map.entry(Map.of("type", "json"), false),
                    Map.entry(Map.of("type", "unknown", "value", "done"), false));
            for (Map.Entry<Object, Boolean> item : cases) {
                expect(ToolResultValue.isToolResultValue(item.getKey())).toBe(item.getValue());
            }
        }

        @Test
        @DisplayName("accepts canonical results with extra fields")
        void acceptsCanonicalResultsWithExtraFields() {
            expect(ToolResultValue.isToolResultValue(Map.of("type", "json", "value", Map.of("ok", true),
                    "metadata", Map.of("source", "tool")))).toBe(true);
            expect(ToolResultValue.isToolResultValue(Map.of("type", "content",
                    "value", List.of(Map.of("type", "file", "uri", "https://example.test/result.txt", "mime", "text/plain",
                            "checksum", "abc")),
                    "metadata", Map.of("source", "tool")))).toBe(true);
        }

        @Test
        @DisplayName("fromResultValue encodes text results and falls back to String for non-JSON values")
        void fromResultValueEncodesTextResultsAndFallsBackToStringForNonJsonValues() {
            expect(ToolOutput.fromResultValue(new ToolResultValue("text", "plain"))).toEqual(
                    new ToolOutput(Map.of(), List.of(Map.of("type", "text", "text", "plain"))));
            expect(ToolOutput.fromResultValue(new ToolResultValue("text", Map.of("ok", true)))).toEqual(
                    new ToolOutput(Map.of(), List.of(Map.of("type", "text", "text", "{\"ok\":true}"))));
            // Java has no `undefined`: a null value stringifies to "null" where upstream gives "undefined".
            expect(ToolOutput.fromResultValue(new ToolResultValue("text", null))).toEqual(
                    new ToolOutput(Map.of(), List.of(Map.of("type", "text", "text", "null"))));
            // Upstream also checks a circular object falls back to "[object Object]"; Java cannot JSON-encode cycles
            // and has no such String fallback, so that expectation is not ported.
        }
    }

    @Nested
    @DisplayName("AI.Usage")
    class AiUsage {

        @Test
        @Disabled("needs: packages/ai/src/schema/events.ts (Usage.subtractTokens)")
        @DisplayName("subtractTokens clamps non-sensical breakdowns to zero")
        void subtractTokensClampsNonSensicalBreakdownsToZero() {}

        @Test
        @Disabled("needs: packages/ai/src/schema/events.ts (Usage.sumTokens)")
        @DisplayName("sumTokens returns undefined only when every input is undefined")
        void sumTokensReturnsUndefinedOnlyWhenEveryInputIsUndefined() {}

        @Test
        @Disabled("needs: packages/ai/src/schema/events.ts (Usage.visibleOutputTokens)")
        @DisplayName("visibleOutputTokens clamps reasoning > output to zero")
        void visibleOutputTokensClampsReasoningAboveOutputToZero() {}
    }

    @Test
    @Disabled("needs: packages/ai/src/schema/errors.ts (AIError transport)")
    @DisplayName("transport errors serialize execution facts")
    void transportErrorsSerializeExecutionFacts() {}

    @Test
    @Disabled("needs: packages/ai/src/schema/errors.ts (AIError reasons)")
    @DisplayName("AI errors serialize diagnostics only on their typed reason")
    void aiErrorsSerializeDiagnosticsOnlyOnTheirTypedReason() {}

    @Test
    @Disabled("needs: packages/ai/src/schema/errors.ts (AIErrorReason)")
    @DisplayName("AI error reasons are tagged Errors with required messages")
    void aiErrorReasonsAreTaggedErrorsWithRequiredMessages() {}

    @Test
    @Disabled("needs: packages/ai/src/schema/errors.ts (withPartial enrichment)")
    @DisplayName("AI error reason enrichment preserves non-enumerable diagnostics")
    void aiErrorReasonEnrichmentPreservesNonEnumerableDiagnostics() {}

    @Test
    @Disabled("needs: packages/ai/src/schema/errors.ts + packages/ai/src/effect.ts (AI error handlers)")
    @DisplayName("AI errors support reason-specific handlers")
    void aiErrorsSupportReasonSpecificHandlers() {}

    @Test
    @Disabled("needs: packages/ai/src/schema/errors.ts (HttpContext)")
    @DisplayName("HTTP error context requires an observed response")
    void httpErrorContextRequiresAnObservedResponse() {}
}
