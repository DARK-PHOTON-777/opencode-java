package opencode.core.tool;

import static effect4j.test.Expect.expect;

import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/** Mirrors test/tool-model-policy.test.ts (describe modelTools, and describe SessionContext.select model tool policy). */
@DisplayName("tool-model-policy")
class ToolModelPolicyTest {

    private static Rec makeModel(String providerID, String id, String modelID) {
        return Rec.of("providerID", providerID, "id", id, "modelID", modelID == null ? id : modelID);
    }

    private static Rec makeModel(String providerID, String id) {
        return makeModel(providerID, id, null);
    }

    /** Sorted hidden/direct lists, as the upstream helper returns them. */
    private static List<List<String>> policy(Rec model, boolean websearch, boolean fullCodeMode) {
        ModelPolicy.ModelTools result = ModelPolicy.modelTools(model, websearch, fullCodeMode);
        List<String> direct = new ArrayList<>(result.direct());
        List<String> hidden = new ArrayList<>(result.hidden());
        Collections.sort(direct);
        Collections.sort(hidden);
        return List.of(direct, hidden);
    }

    private static List<List<String>> expected(List<String> direct, List<String> hidden) {
        return List.of(direct, hidden);
    }

    @Test
    @DisplayName("gives GPT-5+ patch and leaves file tools, shell, and websearch in Code Mode when fullCodeMode is on")
    void givesGpt5PlusPatch() {
        for (Rec model : List.of(makeModel("openai", "gpt-5"), makeModel("azure", "dep", "gpt-6"))) {
            expect(policy(model, true, true)).toEqual(expected(List.of(),
                    List.of("edit", "glob", "grep", "webfetch", "write")));
        }
    }

    @Test
    @DisplayName("keeps edit and write instead of patch for gpt-4 and gpt-oss models")
    void keepsEditAndWriteForGpt4AndOss() {
        for (Rec model : List.of(
                makeModel("openai", "gpt-4.1"),
                makeModel("openrouter", "openai/gpt-oss-120b"),
                makeModel("azure", "gpt-dep", "gpt-4o"))) {
            expect(policy(model, true, true)).toEqual(expected(List.of(),
                    List.of("glob", "grep", "patch", "webfetch")));
        }
    }

    @Test
    @DisplayName("leaves built-ins in Code Mode for all models when fullCodeMode is on")
    void leavesBuiltInsInCodeMode() {
        for (Rec model : List.of(
                makeModel("anthropic", "custom-sonnet"),
                makeModel("claude-agent", "opus"),
                makeModel("deepseek", "deepseek-reasoner"),
                makeModel("zhipu", "glm-5.3"),
                makeModel("google", "gemini-4-neon"))) {
            expect(policy(model, true, true)).toEqual(expected(List.of(),
                    List.of("glob", "grep", "patch", "webfetch")));
        }
    }

    @Test
    @DisplayName("applies patch and websearch rules when fullCodeMode is off")
    void appliesPatchAndWebsearchRules() {
        expect(policy(makeModel("openai", "gpt-5"), true, false)).toEqual(expected(List.of(), List.of("edit", "write")));
        expect(policy(makeModel("claude-agent", "opus"), false, false)).toEqual(expected(List.of(),
                List.of("patch", "websearch")));
    }

    @Test
    @DisplayName("handles absent models when fullCodeMode is on, hiding websearch when unavailable")
    void handlesAbsentModels() {
        expect(policy(null, true, true)).toEqual(expected(List.of(), List.of("glob", "grep", "webfetch")));
        expect(policy(null, false, true)).toEqual(expected(List.of(),
                List.of("glob", "grep", "webfetch", "websearch")));
    }

    @Test
    @Disabled("needs: packages/core/src/session/context.ts (SessionContext.select, session fixtures)")
    @DisplayName("keeps built-in tools direct when full_codemode is off")
    void keepsBuiltInToolsDirect() {}

    @Test
    @Disabled("needs: packages/core/src/session/context.ts (SessionContext.select, Code Mode catalog, MCP instructions)")
    @DisplayName("places tools per model, propagates Code Mode to MCP instructions, and uses configured ref fallback")
    void placesToolsPerModel() {}
}
