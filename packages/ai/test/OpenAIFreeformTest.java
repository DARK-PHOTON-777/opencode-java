package opencode.ai.protocols;

// Port of ai/test/openai-freeform.test.ts (describe "OpenAI freeform tools" and
// "OpenAI freeform tools with other parameters"). Test cases mirror upstream one-for-one.

import static effect4j.test.Expect.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import opencode.ai.protocols.OpenAIFreeform.Custom;
import opencode.ai.protocols.OpenAIFreeform.Parsed;
import opencode.ai.protocols.utils.ToolStream;
import opencode.ai.protocols.utils.ToolStream.PendingTool;
import opencode.ai.schema.Events;
import opencode.ai.schema.Tools.ToolDefinition;
import opencode.ai.schema.Tools.ToolDefinitionInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class OpenAIFreeformTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode js(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception ex) {
            throw new IllegalArgumentException(ex);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(String text) {
        return JSON.convertValue(js(text), Map.class);
    }

    private static final JsonNode INPUT_SCHEMA = js(
            "{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\"}},\"required\":[\"code\"],\"additionalProperties\":false}");

    /** `new Freeform.Text(field)` as the tool's freeform map. */
    private static Map<String, Object> text(String field) {
        return field == null ? Map.of("type", "text") : Map.of("type", "text", "field", field);
    }

    private static Map<String, Object> regex(String pattern, String field) {
        return Map.of("type", "regex", "pattern", pattern, "field", field);
    }

    private static Map<String, Object> lark(String grammar, String field) {
        return Map.of("type", "lark", "grammar", grammar, "field", field);
    }

    /** `tool(input)` with the upstream defaults: name "run", a text freeform, and the `code` schema. */
    private static ToolDefinition tool() {
        return tool(INPUT_SCHEMA, text(null), null);
    }

    private static ToolDefinition tool(JsonNode schema, Map<String, Object> freeform, Map<String, Object> nat) {
        return ToolDefinition.of(new ToolDefinitionInput("run", "Run code", obj(schema.toString()), null, freeform, null, nat));
    }

    private static final List<String> ALL_FORMATS = List.of("text", "lark", "regex");

    /** The formats a model that takes every kind of freeform tool lists. */
    private static Custom resolve(ToolDefinition definition, List<String> formats) {
        return OpenAIFreeform.resolve(definition, formats);
    }

    private static Custom resolve(ToolDefinition definition) {
        return resolve(definition, ALL_FORMATS);
    }

    private static final Custom CUSTOM = new Custom("code", text(null), null);
    private static final Map<String, Custom> CUSTOMS = Map.of("run", CUSTOM);

    private static final List<String> RAW = List.of(
            "say \"hi\"\n\tdone\\",
            "na\u00efve \uD83D\uDE00 \u2028",
            "\u0000 }{ ]");

    private static final String PREFIX = OpenAIFreeform.PREFIX;

    @Nested
    @DisplayName("OpenAI freeform tools")
    class Basic {
        @Test
        @DisplayName("resolves a freeform tool to its string field")
        void resolvesAFreeformToolToItsStringField() {
            expect(resolve(tool())).toEqual(CUSTOM);
            expect(resolve(tool(INPUT_SCHEMA, null, null))).toBeUndefined();
            expect(resolve(tool(INPUT_SCHEMA, text(null), Map.of("openai", Map.of())))).toBeUndefined();
            expect(resolve(tool(js("{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"number\"}},\"required\":[\"code\"]}"),
                    text(null), null))).toBeUndefined();
            expect(resolve(tool(js("{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\"}},\"required\":[]}"),
                    text(null), null))).toBeUndefined();
            // Naming the only field changes nothing.
            expect(resolve(tool(INPUT_SCHEMA, text("code"), null))).toEqual(
                    new Custom("code", text("code"), null));
        }

        @Test
        @DisplayName("only sends a format the model accepts, and none when the model doesn't say")
        void onlySendsAFormatTheModelAccepts() {
            expect(resolve(tool(), List.of("text", "lark"))).toEqual(CUSTOM);
            expect(OpenAIFreeform.resolve(tool(), List.of())).toBeUndefined();
            expect(resolve(tool(), List.of())).toBeUndefined();
            expect(resolve(tool(), List.of("regex"))).toBeUndefined();
        }

        @Test
        @DisplayName("converts between raw text and the JSON input")
        void convertsBetweenRawTextAndTheJsonInput() {
            for (String raw : RAW) {
                Parsed parsed = OpenAIFreeform.parse(CUSTOM, raw);
                expect(obj(parsed.input())).toEqual(Map.of("code", raw));
                expect(OpenAIFreeform.toRaw(CUSTOM, Map.of("code", raw), null)).toBe(raw);
            }
            expect(OpenAIFreeform.parse(null, "x").input()).toBe("{\"input\":\"x\"}");
            expect(OpenAIFreeform.toRaw(CUSTOM, Map.of("code", 1), null)).toBe("{\"code\":1}");
        }

        @Test
        @DisplayName("streams raw chunks as JSON fragments that add up to the input")
        void streamsRawChunksAsJsonFragmentsThatAddUpToTheInput() {
            for (String raw : RAW) {
                // Split at every code unit, including inside surrogate pairs and escape-worthy characters.
                List<String> fragments = new ArrayList<>();
                fragments.add(OpenAIFreeform.streamStart(CUSTOM));
                for (int i = 0; i < raw.length(); i++) fragments.add(OpenAIFreeform.streamDelta(String.valueOf(raw.charAt(i))));
                PendingTool started = new PendingTool("call_1", "run", null, String.join("", fragments), null, null);
                var tools = ToolStream.start(ToolStream.<String>empty(), "ctc_1", started);
                var closed = OpenAIFreeform.close(tools, List.of("ctc_1"), CUSTOMS, "openai", raw);
                expect(closed.events()).toHaveLength(1);
                expect(closed.events().get(0)).toBeInstanceOf(Events.ToolInputDelta.class);
                expect(((Events.ToolInputDelta) closed.events().get(0)).text()).toBe("\"}");
                expect(obj(closed.tools().get("ctc_1").input())).toEqual(Map.of("code", raw));
            }
        }

        @Test
        @DisplayName("takes the final input when it disagrees with the streamed one")
        void takesTheFinalInputWhenItDisagreesWithTheStreamedOne() {
            var tools = ToolStream.start(ToolStream.<String>empty(), "ctc_1",
                    new PendingTool("call_1", "run", null, OpenAIFreeform.streamStart(CUSTOM, "partial"), null, null));
            var closed = OpenAIFreeform.close(tools, List.of("ctc_1", "missing"), CUSTOMS, "openai", "different");
            expect(closed.events()).toEqual(List.of());
            expect(obj(closed.tools().get("ctc_1").input())).toEqual(Map.of("code", "different"));
            expect(OpenAIFreeform.close(tools, List.of("ctc_1"), CUSTOMS, "openai", null).events().stream()
                    .filter(event -> event instanceof Events.ToolInputDelta).count()).toBe(1L);
        }

        @Test
        @DisplayName("keeps an item id only while the call type is unchanged")
        void keepsAnItemIdOnlyWhileTheCallTypeIsUnchanged() {
            Map<String, Map<String, Object>> customCall = Map.of("openai", OpenAIFreeform.metadata("ctc_1", true));
            Map<String, Map<String, Object>> functionCall = Map.of("openai", OpenAIFreeform.metadata("fc_1", false));
            expect(OpenAIFreeform.keepsItemID(customCall, "openai", true)).toBe(true);
            expect(OpenAIFreeform.keepsItemID(customCall, "openai", false)).toBe(false);
            expect(OpenAIFreeform.keepsItemID(functionCall, "openai", false)).toBe(true);
            expect(OpenAIFreeform.keepsItemID(functionCall, "openai", true)).toBe(false);
            expect(OpenAIFreeform.keepsItemID(null, "openai", false)).toBe(true);
        }
    }

    @Nested
    @DisplayName("OpenAI freeform tools with other parameters")
    class WithOtherParameters {
        private final JsonNode executeSchema = js("{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\"},"
                + "\"timeout\":{\"type\":\"integer\",\"exclusiveMinimum\":0,\"description\":\"How long to wait.\"},"
                + "\"background\":{\"type\":\"boolean\"}},\"required\":[\"code\"]}");
        private final Map<String, Object> format = text("code");
        private final Custom options = resolve(tool(executeSchema, format, null));

        private Parsed parsed(String raw, Custom definition) {
            Parsed result = OpenAIFreeform.parse(definition, raw);
            return new Parsed(JSON.valueToTree(obj(result.input())).toString(), result.header());
        }

        private Parsed parsed(String raw) {
            return parsed(raw, options);
        }

        @Test
        @DisplayName("sends an order-free grammar and a description built from the schema")
        void sendsAnOrderFreeGrammarAndADescriptionBuiltFromTheSchema() {
            expect(options.options().grammar()).toBe(String.join("\n",
                    "start: ff_line ff_body | ff_plain",
                    "ff_line: \"// @options:\" \" \"* \"{\" \" \"* ff_pair (\" \"* \",\" \" \"* ff_pair)* \" \"* \"}\" \"\\n\"",
                    "ff_pair: \"\\\"timeout\\\"\" \" \"* \":\" \" \"* /[1-9][0-9]*/ | \"\\\"background\\\"\" \" \"* \":\" \" \"* (\"true\" | \"false\")",
                    "ff_body: /[\\s\\S]+/",
                    "ff_plain: /(?:[^\\/]|\\/[^\\/]|\\/\\/[^ ]|\\/\\/ [^@]|\\/\\/ @[^o]|\\/\\/ @o[^p]|\\/\\/ @op[^t]|\\/\\/ @opt[^i]|\\/\\/ @opti[^o]|\\/\\/ @optio[^n]|\\/\\/ @option[^s]|\\/\\/ @options[^:])[\\s\\S]*|\\/|\\/\\/|\\/\\/ |\\/\\/ @|\\/\\/ @o|\\/\\/ @op|\\/\\/ @opt|\\/\\/ @opti|\\/\\/ @optio|\\/\\/ @option|\\/\\/ @options/"));
            expect(OpenAIFreeform.description(tool(), options)).toBe(String.join("\n",
                    "Run code",
                    "",
                    "To set the parameters below, start with a `// @options:` line holding a JSON object of them, then write `code` from the next line. Leave the line out to use the defaults.",
                    "- `timeout` (integer): How long to wait.",
                    "- `background` (boolean)",
                    "For example:",
                    "// @options: {\"background\": true}",
                    "<code>"));
        }

        @Test
        @DisplayName("reads keys in any order, with spaces, and replays the line as written")
        void readsKeysInAnyOrderWithSpacesAndReplaysTheLineAsWritten() {
            String[][] cases = {
                {"// @options: {\"timeout\":5000}\nawait build()", "{\"code\":\"await build()\",\"timeout\":5000}", "// @options: {\"timeout\":5000}"},
                {"// @options: { \"timeout\": 1, \"background\": true }\nx", "{\"code\":\"x\",\"timeout\":1,\"background\":true}", "// @options: { \"timeout\": 1, \"background\": true }"},
                {"// @options:{\"background\" :false,\"timeout\":2}\r\nx", "{\"code\":\"x\",\"timeout\":2,\"background\":false}", "// @options:{\"background\" :false,\"timeout\":2}\r"},
                {"await build()", "{\"code\":\"await build()\"}", null},
            };
            for (String[] c : cases) {
                String raw = c[0];
                Parsed result = parsed(raw);
                expect(obj(result.input())).toEqual(obj(c[1]));
                expect(result.header()).toBe(c[2]);
                expect(OpenAIFreeform.toRaw(options, obj(result.input()), result.header())).toBe(raw);
            }
        }

        @Test
        @DisplayName("writes a fresh line when the input no longer matches the saved one, or there is none")
        void writesAFreshLineWhenTheInputNoLongerMatchesTheSavedOne() {
            String header = "// @options: { \"background\": true }";
            expect(OpenAIFreeform.toRaw(options, Map.of("code", "x", "background", true, "timeout", 9), header))
                    .toBe("// @options: {\"timeout\":9,\"background\":true}\nx");
            expect(OpenAIFreeform.toRaw(options, Map.of("code", "x", "background", true), null))
                    .toBe("// @options: {\"background\":true}\nx");
            expect(OpenAIFreeform.toRaw(options, Map.of("code", "x"), header)).toBe("x");
        }

        @Test
        @DisplayName("leaves a line that isn't a JSON object as raw text, so it fails as malformed JSON")
        void leavesALineThatIsntAJsonObjectAsRawText() {
            expect(OpenAIFreeform.parse(options, "// @options: {timeout: 1}\nx").input())
                    .toBe("// @options: {timeout: 1}\nx");
            // The tool's own schema checks keys and values, as for a JSON call.
            Parsed quoted = parsed("// @options: {\"timeout\":\"5\"}\nx");
            expect(obj(quoted.input())).toEqual(Map.of("code", "x", "timeout", "5"));
            expect(quoted.header()).toBe("// @options: {\"timeout\":\"5\"}");
            // A line with nothing after it is plain text, not a call with empty code.
            expect(obj(parsed("// @options: {\"background\":true}").input()))
                    .toEqual(Map.of("code", "// @options: {\"background\":true}"));
        }

        @Test
        @DisplayName("takes number, string and enum values")
        void takesNumberStringAndEnumValues() {
            Custom definition = resolve(tool(js("{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\"},"
                    + "\"ratio\":{\"type\":\"number\"},\"cwd\":{\"type\":\"string\"},"
                    + "\"mode\":{\"type\":\"string\",\"enum\":[\"fast\",\"safe\"]}},\"required\":[\"code\"]}"), format, null));
            expect(definition.options().grammar()).toContain(
                    "\"\\\"ratio\\\"\" \" \"* \":\" \" \"* /-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?/");
            expect(definition.options().grammar()).toContain(
                    "\"\\\"cwd\\\"\" \" \"* \":\" \" \"* /\"(?:[^\"\\\\\\x00-\\x1f]|\\\\[\"\\\\\\/bfnrt]|\\\\u[0-9a-fA-F]{4})*\"/");
            expect(definition.options().grammar()).toContain(
                    "\"\\\"mode\\\"\" \" \"* \":\" \" \"* (\"\\\"fast\\\"\" | \"\\\"safe\\\"\")");
            String raw = "// @options: {\"mode\": \"safe\", \"ratio\": 1.5e2, \"cwd\": \"C:\\\\src\"}\nls";
            expect(obj(parsed(raw, definition).input())).toMatchObject(
                    Map.of("code", "ls", "mode", "safe", "ratio", 150, "cwd", "C:\\src"));
        }

        @Test
        @DisplayName("requires the line when a parameter is required")
        void requiresTheLineWhenAParameterIsRequired() {
            Custom definition = resolve(tool(js("{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\"},"
                    + "\"path\":{\"type\":\"string\"}},\"required\":[\"code\",\"path\"]}"), format, null));
            expect(definition.options().grammar().split("\n")[0]).toBe("start: ff_line ff_body");
            expect(obj(parsed("// @options: {\"path\": \"a.ts\"}\nx", definition).input()))
                    .toMatchObject(Map.of("code", "x", "path", "a.ts"));
        }

        @Test
        @DisplayName("composes a tool's own grammar as the body")
        void composesAToolsOwnGrammarAsTheBody() {
            String grammar = String.join("\n", "start: patch LF", "patch: \"*** \" /(.+)/", "%import common.LF");
            Custom definition = resolve(tool(executeSchema, lark(grammar, "code"), null));
            String[] lines = definition.options().grammar().split("\n");
            expect(lines[0]).toBe("start: ff_line fb_start | fb_start");
            expect(java.util.Arrays.asList(lines).subList(lines.length - 3, lines.length)).toEqual(List.of(
                    "fb_start: patch LF",
                    "patch: \"*** \" /(.+)/",
                    "%import common.LF"));
        }

        @Test
        @DisplayName("parses the line without a grammar for a model that only takes text")
        void parsesTheLineWithoutAGrammarForAModelThatOnlyTakesText() {
            Custom definition = resolve(tool(executeSchema, format, null), List.of("text"));
            expect(OpenAIFreeform.grammar(definition)).toBeUndefined();
            expect(definition.options().description()).toBe(options.options().description());
            expect(obj(parsed("// @options: {\"background\": true}\nx", definition).input()))
                    .toMatchObject(Map.of("code", "x", "background", true));
            // Without Lark, only a raw text body can share the wire with the line.
            expect(resolve(tool(executeSchema, regex("x", "code"), null), List.of("text", "regex")))
                    .toBeUndefined();
        }

        @Test
        @DisplayName("stays a JSON tool when a parameter can't go on the line")
        void staysAJsonToolWhenAParameterCantGoOnTheLine() {
            for (String property : List.of("{\"type\":\"object\"}", "{\"type\":[\"string\",\"null\"]}", "{\"enum\":[]}")) {
                JsonNode schema = js("{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\"},\"env\":" + property
                        + "},\"required\":[\"code\"]}");
                expect(resolve(tool(schema, format, null))).toBeUndefined();
            }
            expect(resolve(tool(executeSchema, text("script"), null))).toBeUndefined();
        }

        @Test
        @DisplayName("closes a streamed call with the parsed input and its line in the metadata")
        void closesAStreamedCallWithTheParsedInputAndItsLineInTheMetadata() {
            String raw = "// @options: {\"background\": true}\nx";
            var started = ToolStream.start(ToolStream.<Integer>empty(), 0, new PendingTool("call_1", "run", null,
                    OpenAIFreeform.streamStart(options, raw), null,
                    Map.of("openai", Map.of("itemId", "ctc_1", "custom", true))));
            var closed = OpenAIFreeform.close(started, List.of(0), Map.of("run", options), "openai", null);
            expect(closed.events()).toHaveLength(1);
            expect(closed.events().get(0)).toBeInstanceOf(Events.ToolInputDelta.class);
            expect(((Events.ToolInputDelta) closed.events().get(0)).text()).toBe("\"}");
            expect(obj(closed.tools().get(0).input())).toEqual(Map.of("code", "x", "background", true));
            expect(closed.tools().get(0).native_()).toEqual(Map.of("openai", Map.of(
                    "itemId", "ctc_1", "custom", true, "header", "// @options: {\"background\": true}")));
        }
    }
}
