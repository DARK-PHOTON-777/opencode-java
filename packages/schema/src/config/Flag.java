package opencode.schema.config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Upstream {@code export * as ConfigFlag from "./flag.js"}. */
public final class Flag {
    private Flag() {}

    /** The {@code OPENCODE_FLAGS} entry that enables all flags except opt-in-only flags, as in {@code all,-media_blob}. */
    public static final String wildcard = "all";

    /**
     * Flags default to on in local and dev builds and off in releases, except for {@code optInOnly} flags, which must be
     * named explicitly in {@code experimental.<key>} or {@code OPENCODE_FLAGS}. Key type is {@code Key}.
     */
    public static final Map<String, String> registry = build();

    private static Map<String, String> build() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("todo", "Enable the experimental todowrite tool. Off by default in every build, including local and dev; opt in with OPENCODE_FLAGS=todo or experimental.todo: true.");
        m.put("media_blob", "Store new session media once in a deduplicated blob table instead of inline in every message row.");
        m.put("artifacts", "Enable experimental artifacts backed by pluggable providers.");
        m.put("console_watches", "Watch Slack threads, GitHub pull requests, issues, commits and Actions runs, and the workspace's MCP servers' events through OpenCode Console, and wake sessions when they change.");
        m.put("full_codemode", "Enable the full Code Mode work in progress.");
        m.put("codemode_repl", "Keep Code Mode top-level declarations alive across execute calls within a session, persisted to SQLite with lazy unloading of cold bindings. Requires full_codemode.");
        m.put("codemode_agents", "Let Code Mode scripts start subagents with agent() and make single model calls with llm(), each optionally returning a value checked against a schema, so one script can fan work out, verify it and combine the results.");
        m.put("machines", "Let a tool path name a machine, as in gpu:/work/train.py, and act on that machine's files and processes.");
        m.put("home_memory", "Give sessions a shared global memory/, docs/ and scripts/ workspace the agent can use freely, tidied by a daily maintenance session that reads recent conversations across projects.");
        m.put("project_overlay", "Load a personal config dir for each project from ~/.config/opencode/project/<project-id>/, read like an extra .opencode dir that ranks above the repo's own.");
        m.put("opencode_api", "Let Code Mode scripts call the OpenCode HTTP API with fetch(\"opencode:///api/...\"), in-process and already signed in, with calls checked as the equivalent opencode api shell command. On by default in local and dev builds and unavailable in releases.");
        m.put("mcp_skills", "Load skills from MCP servers that offer them (the io.modelcontextprotocol/skills extension), named <server>:<skill>.");
        m.put("compaction_jobs", "List a session's subagents, with their session IDs, and its running background jobs in its compaction checkpoints, so the agent can still continue or account for them after compacting.");
        m.put("sqlite_fts", "Build an SQLite full-text index of session titles and message text in the background, and enable the opencode.session.search and opencode.session.read tools. The index covers every session in the database and starts while any loaded location enables it; SQLite keeps it current from then on, also after this is turned off.");
        m.put("google_ai_plan", "Offer Sign in with Google (AI Ultra), which runs Gemini models on the user's Google AI plan instead of an API key.");
        m.put("browser_stream_tunnel", "Stream remote desktop browser TCP traffic over one prewarmed, ticket-authenticated binary WebSocket per live browser attachment instead of per-chunk RPC.");
        m.put("rich_media", "In the TUI, show videos inline, in a fullscreen viewer and in picture-in-picture, and attach videos to prompts.");
        m.put("mcp_apps", "Show MCP Apps (the io.modelcontextprotocol/ui extension) in the desktop app: the interactive view an MCP server attaches to a tool draws in a sandboxed frame under the call, and can call that server's tools with the session's permissions. Tools the server shows only to its app are hidden from the model.");
        return java.util.Collections.unmodifiableMap(m);
    }

    /** Flags the server reports to clients at {@code GET /api/experimental/flag}, so they can adapt their UI. */
    public static final List<String> ui = List.of("full_codemode", "mcp_apps");

    public static final Set<String> optInOnly = Set.of("todo");

    /** Flags that stay off outside local and dev builds, whatever {@code OPENCODE_FLAGS} or config say. */
    public static final Set<String> localOnly = Set.of("opencode_api", "google_ai_plan");
}
