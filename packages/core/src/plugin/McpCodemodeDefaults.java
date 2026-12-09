package opencode.core.plugin;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Upstream core/src/plugin/mcp-codemode-defaults.ts (namespace {@code McpCodeModeDefaultsPlugin}).
 *
 * Defaults that make known MCP servers work well with OpenCode Code Mode, so a server's own Code Mode never ends up
 * nested inside OpenCode's. A server with {@code codemode} set in config is left exactly as configured. The upstream
 * {@code define(...)} plugin wrapper lives in the unported plugin package, so the plugin is the {@link #id} plus the
 * {@link #transform} body that runs against {@code ctx.mcp.transform}.
 */
public final class McpCodemodeDefaults {
    private McpCodemodeDefaults() {}

    /** Mutable view of one MCP server config (as handed out by {@code editor.list()}). */
    public static final class Server {
        /** "local" or "remote". */
        public String type;
        public List<String> command;
        public String url;
        public Map<String, String> headers;
        /** null = undefined. */
        public Boolean codemode;
    }

    public interface Editor {
        Map<String, Server> list();
    }

    // These servers are Code Mode themselves, so OpenCode Code Mode is turned off for them (`codemode: false`).
    private static final List<Pattern> urls = List.of(Pattern.compile("^https://executor\\.sh/[^/]+/mcp$"));

    // PostHog wraps all of its tools in one server-side Code Mode tool unless the client asks for "tools" mode.
    private static final Pattern posthog = Pattern.compile("^mcp(?:-eu|\\.us|\\.eu)?\\.posthog\\.com$");
    private static final String mode = "x-posthog-mcp-mode";

    public static final String id = "opencode.mcp.codemode.defaults";

    /** The plugin's {@code mcp.transform} callback. */
    public static void transform(Editor editor) {
        for (Server server : editor.list().values()) {
            if (server.codemode != null) continue;
            if ("local".equals(server.type)) {
                if (server.command != null
                        && server.command.size() > 1
                        && "executor".equals(server.command.get(0))
                        && "mcp".equals(server.command.get(1))) server.codemode = false;
                continue;
            }
            URI url = canParse(server.url);
            if (url == null) continue;
            String port = url.getPort() == -1 ? "" : ":" + url.getPort();
            String origin = url.getScheme() + "://" + url.getHost() + port;
            String path = url.getRawPath() == null ? "" : url.getRawPath();
            String endpoint = origin + path.replaceAll("/+$", "");
            if (urls.stream().anyMatch(p -> p.matcher(endpoint).find())) server.codemode = false;
            boolean hasMode = url.getRawQuery() != null
                    && java.util.Arrays.stream(url.getRawQuery().split("&"))
                            .anyMatch(q -> q.equals("mode") || q.startsWith("mode="));
            boolean hasHeader = server.headers != null
                    && server.headers.keySet().stream().anyMatch(k -> k.toLowerCase().equals(mode));
            if (posthog.matcher(url.getHost() == null ? "" : url.getHost()).find() && !hasMode && !hasHeader) {
                Map<String, String> headers = new LinkedHashMap<>();
                if (server.headers != null) headers.putAll(server.headers);
                headers.put(mode, "tools");
                server.headers = headers;
            }
        }
    }

    /** {@code URL.canParse}: absolute URL with a host, else null. */
    private static URI canParse(String s) {
        if (s == null) return null;
        try {
            URI u = new URI(s);
            return u.getScheme() == null || u.getHost() == null ? null : u;
        } catch (Exception e) {
            return null;
        }
    }
}
