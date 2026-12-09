package opencode.ai.protocols.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Mirrors test/tool-schema-projection.test.ts (9 cases). */
@DisplayName("tool schema projections")
class ToolSchemaProjectionTest {

    static Map<String, Object> m(Object... keyValues) {
        var out = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keyValues.length; i += 2) out.put((String) keyValues[i], keyValues[i + 1]);
        return out;
    }

    static List<Object> l(Object... items) {
        return Arrays.asList(items);
    }

    @Test
    @DisplayName("only normalizes typed empty input structs, preserving raw schemas and output schemas")
    @Disabled("needs: packages/ai/src/tool.ts (tool, toDefinitions)")
    void onlyNormalizesTypedEmptyInputStructs() {}

    @Test
    @DisplayName("retains empty input descriptions and preserves named outputs and explicit raw schemas")
    @Disabled("needs: packages/ai/src/tool.ts (tool, toDefinitions) and Schema annotations")
    void retainsEmptyInputDescriptions() {}

    @Test
    @DisplayName("normalizes inputs whose encoded side is an empty struct")
    @Disabled("needs: packages/ai/src/tool.ts (toDefinitions) and effect Schema decodeTo/SchemaGetter")
    void normalizesInputsWhoseEncodedSideIsEmptyStruct() {}

    @Test
    @DisplayName("moonshot strips $ref siblings and converts tuple arrays to a schema object")
    void moonshotStripsRefSiblingsAndConvertsTuples() {
        var input = m(
                "type", "object",
                "properties", m(
                        "linked", m("$ref", "#/$defs/Linked", "description", "drop me"),
                        "tuple", m("type", "array", "items", l(m("type", "string"), m("type", "number"))),
                        "prefixTuple", m("type", "array", "prefixItems", l(m("type", "boolean"), m("type", "string"))),
                        "closedTuple", m(
                                "type", "array",
                                "prefixItems", l(m("type", "string"), m("type", "number")),
                                "items", false),
                        "restTuple", m(
                                "type", "array",
                                "prefixItems", l(m("type", "string")),
                                "items", m("type", "number")),
                        "prefixItems", m("type", "string"),
                        "unevaluatedItems", m("type", "boolean"),
                        "items", m("type", "array", "items", m("type", "string")),
                        "cart", m(
                                "type", "object",
                                "default", m("items", l("a", "b"), "$ref", "#/literal", "count", 1),
                                "const", m("enum", l("literal")),
                                "examples", l(m("items", l("x", "y"))))),
                "dependentRequired", m("items", l("cart")),
                "dependencies", m("items", l("cart"), "prefixItems", m("required", l("items"))));

        var expected = m(
                "type", "object",
                "properties", m(
                        "linked", m("$ref", "#/$defs/Linked"),
                        "tuple", m("type", "array", "items", m("anyOf", l(m("type", "string"), m("type", "number")))),
                        "prefixTuple", m("type", "array", "items", m("anyOf", l(m("type", "boolean"), m("type", "string")))),
                        "closedTuple", m("type", "array", "items", m("anyOf", l(m("type", "string"), m("type", "number")))),
                        "restTuple", m("type", "array", "items", m("anyOf", l(m("type", "string"), m("type", "number")))),
                        "prefixItems", m("type", "string"),
                        "unevaluatedItems", m("type", "boolean"),
                        "items", m("type", "array", "items", m("type", "string")),
                        "cart", m(
                                "type", "object",
                                "default", m("items", l("a", "b"), "$ref", "#/literal", "count", 1),
                                "const", m("enum", l("literal")),
                                "examples", l(m("items", l("x", "y"))))),
                "dependentRequired", m("items", l("cart")),
                "dependencies", m("items", l("cart"), "prefixItems", m("required", l("items"))));

        assertThat(ToolSchema.moonshot(input)).isEqualTo(expected);
    }

    @Test
    @DisplayName("moonshot derives a type for untyped enums")
    void moonshotDerivesTypeForUntypedEnums() {
        var input = m(
                "type", "object",
                "properties", m(
                        "kind", m("description", "The kind of flag", "enum", l("boolean", "string")),
                        "level", m("enum", l(1, 2.5)),
                        "optional", m("enum", l(null, "a")),
                        "choice", m("anyOf", l(m("enum", l(true, false)), m("type", "null"))),
                        "list", m("type", "array", "items", m("enum", l("x"))),
                        "map", m("type", "object", "additionalProperties", m("enum", l("y"))),
                        "typed", m("type", "string", "enum", l("a", null)),
                        "mixed", m("enum", l("a", 1))),
                "$defs", m("Mode", m("enum", l("fast"))));

        var expected = m(
                "type", "object",
                "properties", m(
                        "kind", m("type", "string", "description", "The kind of flag", "enum", l("boolean", "string")),
                        "level", m("type", "number", "enum", l(1, 2.5)),
                        "optional", m("type", l("string", "null"), "enum", l(null, "a")),
                        "choice", m("anyOf", l(m("type", "boolean", "enum", l(true, false)), m("type", "null"))),
                        "list", m("type", "array", "items", m("type", "string", "enum", l("x"))),
                        "map", m("type", "object", "additionalProperties", m("type", "string", "enum", l("y"))),
                        "typed", m("type", "string", "enum", l("a", null)),
                        "mixed", m("enum", l("a", 1))),
                "$defs", m("Mode", m("type", "string", "enum", l("fast"))));

        assertThat(ToolSchema.moonshot(input)).isEqualTo(expected);
    }

    @Test
    @DisplayName("declares every tool schema root as an object")
    @Disabled("needs: packages/ai/src/route/client.ts (compileRequest), protocols/openai-chat, route/auth")
    void declaresEveryToolSchemaRootAsObject() {}

    @Test
    @DisplayName("selects tool schema handling from the model name unless compatibility is explicit")
    @Disabled("needs: packages/ai/src/route/client.ts (compileRequest), protocols/openai-chat, LanguageModel.make")
    void selectsToolSchemaHandlingFromModelName() {}

    @Test
    @DisplayName("applies model compatibility without changing schema semantics")
    @Disabled("needs: packages/ai/src/route/client.ts (compileRequest), protocols/openai-chat, LanguageModel.make")
    void appliesModelCompatibilityWithoutChangingSemantics() {}
}
