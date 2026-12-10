package opencode.core.v1.config;

import static effect4j.test.Expect.expect;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Mirrors test/config/agent.test.ts. Only the two cases that exercise the v1 agent schema (ConfigAgentV1) are live;
 * the rest belong to ConfigAgentPlugin and the config schema and are kept here, disabled, so the counts match.
 */
@DisplayName("config/agent")
class AgentTest {

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }

    @Test
    @Disabled("needs: packages/schema/src/config (config Info decoder for agents)")
    @DisplayName("ignores named agent color tokens")
    void ignoresNamedAgentColorTokens() {
    }

    @Test
    @DisplayName("keeps schema fields and name out of legacy agent options")
    void keepsSchemaFieldsOutOfOptions() {
        Map<String, Object> input = m(
                "name", "reviewer",
                "model", "test/model",
                "variant", "high",
                "temperature", 0.5,
                "top_p", 0.9,
                "prompt", "Review carefully.",
                "tools", m("edit", false),
                "disable", false,
                "description", "Reviews changes",
                "mode", "subagent",
                "hidden", true,
                "options", m("existing", true),
                "color", "#112233",
                "steps", 10,
                "maxSteps", 20,
                "permission", m("read", "allow"),
                "custom", "preserved");

        Rec agent = Schema.decodeUnknownSync(Agent.Info, input);

        expect(agent.get("options")).toEqual(m("existing", true, "custom", "preserved"));
    }

    @Nested
    @DisplayName("ConfigAgentPlugin.Plugin")
    class PluginTests {

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("loads Markdown agents with native request and permissions / without (per format)")
        void loadsMarkdownAgents() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("keeps Markdown legacy permission precedence in source order")
        void keepsMarkdownLegacyPermissionPrecedence() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("loads Markdown agents with flow collections alongside unquoted-colon descriptions")
        void loadsMarkdownFlowCollections() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("loads Markdown legacy temperature with or without a separate variant")
        void loadsMarkdownLegacyTemperature() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("matches POSIX paths against home-relative permissions")
        void matchesPosixPaths() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("matches Windows paths against home-relative permissions")
        void matchesWindowsPaths() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("applies remote permission defaults before explicit global and build rules")
        void appliesRemotePermissionDefaults() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("applies all global permissions before agent-specific permissions")
        void appliesGlobalPermissions() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("maps configured agent fields and preserves an unspecified model variant")
        void mapsConfiguredAgentFields() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("removes a built-in agent disabled by configuration")
        void removesBuiltInAgent() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("loads legacy file-based agents from config directories")
        void loadsLegacyFileBasedAgents() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("reads agent files that use V2 fields as V2")
        void readsV2AgentFiles() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("rebuilds agents when a source file is changed, added or removed (per case)")
        void rebuildsAgentsWhenSourceChanges() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("coalesces updates inside the debounce window into one rebuild")
        void coalescesUpdates() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("rebuilds on a config update published immediately after startup")
        void rebuildsOnStartupUpdate() {}

        @Test @Disabled("needs: packages/core/src/config/plugin/agent.ts (ConfigAgentPlugin)")
        @DisplayName("ignores updates outside agent source directories")
        void ignoresOutsideUpdates() {}
    }
}
