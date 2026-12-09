package opencode.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GoRefusalTest {
    private static String body(String metadata) {
        return "{\"error\":{\"type\":\"permission_error\",\"message\":\"…\"},\"metadata\":" + metadata + "}";
    }

    @Test
    @DisplayName("GoRefusal.decode > reads the standing, when Go resumes and the action OpenCode Console offers")
    void readsStanding() {
        GoRefusal.Info info = GoRefusal.decode(body(
            "{\"workspace\":\"wrk_go\",\"reason\":\"paused\",\"resumesAt\":\"2027-01-10T00:00:00.000Z\","
                + "\"action\":{\"kind\":\"resume\",\"url\":\"https://opencode.ai/console/wrk_go/go\"}}"));
        assertEquals(
            new GoRefusal.Info(
                "wrk_go", "paused", Instant.parse("2027-01-10T00:00:00.000Z").toEpochMilli(), null, null,
                new GoRefusal.Action("resume", "https://opencode.ai/console/wrk_go/go"), null),
            info);
    }

    @Test
    @DisplayName("GoRefusal.decode > reads a usage limit's window, plan and both actions")
    void readsUsageLimit() {
        GoRefusal.Info info = GoRefusal.decode(body(
            "{\"workspace\":\"wrk_go\",\"limitName\":\"5 hour\",\"product\":\"go\","
                + "\"action\":{\"kind\":\"extra_usage\",\"url\":\"https://opencode.ai/console/wrk_go/go\"},"
                + "\"secondary\":{\"kind\":\"upgrade\",\"url\":\"https://opencode.ai/console/wrk_go/go?upgrade=1\"}}"));
        assertEquals("5 hour", info.limitName());
        assertEquals("go", info.product());
        assertEquals("extra_usage", info.action().kind());
        assertEquals(
            new GoRefusal.Action("upgrade", "https://opencode.ai/console/wrk_go/go?upgrade=1"), info.secondary());
    }

    @Test
    @DisplayName("GoRefusal.decode > drops an unknown or malformed field and keeps the rest")
    void dropsMalformed() {
        GoRefusal.Info info = GoRefusal.decode(body(
            "{\"workspace\":\"wrk_go\",\"reason\":\"later\",\"resumesAt\":\"soon\","
                + "\"action\":{\"kind\":\"teleport\",\"url\":\"x\"}}"));
        assertEquals(new GoRefusal.Info("wrk_go", null, null, null, null, null, null), info);
    }

    @Test
    @DisplayName("GoRefusal.decode > offers only actions that open OpenCode Console over HTTPS")
    void onlyConsoleActions() {
        Function<String, String> action = url -> {
            GoRefusal.Info i = GoRefusal.decode(
                body("{\"reason\":\"ended\",\"action\":{\"kind\":\"renew\",\"url\":\"" + url + "\"}}"));
            return i == null || i.action() == null ? null : i.action().url();
        };
        assertEquals(
            "https://opencode.ai/console/wrk_go/go?comeback=1",
            action.apply("https://opencode.ai/console/wrk_go/go?comeback=1"));
        assertEquals(
            "https://dev.opencode.ai/console/wrk_go/go", action.apply("https://dev.opencode.ai/console/wrk_go/go"));
        assertNull(action.apply("https://opencode.ai.example.com/go"));
        assertNull(action.apply("https://user:pass@opencode.ai/console/wrk_go/go"));
        assertNull(action.apply("http://opencode.ai/console/wrk_go/go"));
        assertNull(action.apply("javascript:alert(1)"));
    }

    @Test
    @DisplayName("GoRefusal.decode > ignores bodies without metadata and workspace IDs that aren't one")
    void ignoresBadBodies() {
        assertNull(GoRefusal.decode(null));
        assertNull(GoRefusal.decode("not json"));
        assertNull(GoRefusal.decode("{\"error\":{\"message\":\"nope\"}}"));
        GoRefusal.Info info = GoRefusal.decode(body("{\"workspace\":\"../../evil\"}"));
        assertNull(info == null ? null : info.workspace());
    }

    @Test
    @DisplayName("GoRefusal.goPage links the workspace's Go page, or Console's own")
    void goPage() {
        assertEquals("https://opencode.ai/console/wrk_go/go", GoRefusal.goPage("wrk_go"));
        assertEquals("https://opencode.ai/console/go", GoRefusal.goPage(null));
    }
}
