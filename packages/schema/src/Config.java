package opencode.schema;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code export * as Config from "./config.js"}.
 *
 * <p>Depends on same-path Java names of sibling batches: {@code opencode.schema.config.{Agent,Media,Compaction,Command,
 * Experimental,Formatter,Lsp,Mcp,Model,Plugin,Policy,Provider,Reference,Websearch,ToolOutput,Watcher,Warming,Worktree}},
 * {@code opencode.schema.Permission.Ruleset} and {@code opencode.schema.Event.ephemeral/inventory}.
 */
public final class Config {
    private Config() {}

    private static <S> Schema<S> opt(Schema<S> s, String description) {
        return opencode.schema.Schema.optional(s).annotate("description", description);
    }

    private static <S> Schema<S> opt(Schema<S> s) {
        return opencode.schema.Schema.optional(s);
    }

    /** Fields of {@code Config.Info}, in upstream order (JSON keys unchanged). */
    public static final Map<String, Schema<?>> InfoFields = infoFields();

    private static Map<String, Schema<?>> infoFields() {
        Map<String, Schema<?>> f = new LinkedHashMap<>();
        f.put("$schema", opt(Schema.string(), "JSON schema reference for configuration validation"));
        f.put("shell", opt(Schema.string(), "Default shell to use for terminal and shell tool execution"));
        f.put("model", opt(opencode.schema.config.Model.Selection,
            "Default model to use when no session or agent model is selected"));
        f.put("default_agent", opt(Schema.string(), "Default primary agent to use when no session agent is selected"));
        f.put("update", opt(Schema.literals("disable", "notify", "auto"),
            "Disable updates, notify when one is available, or install updates automatically"));
        f.put("share", opt(Schema.literals("manual", "auto", "disabled"),
            "Control whether sessions may be shared manually, automatically, or not at all"));
        f.put("enterprise", opt(Schema.struct("url", opt(Schema.string())), "Enterprise sharing service configuration"));
        f.put("username", opt(Schema.string(), "Username displayed in conversations and used for telemetry identity"));
        f.put("timezone", opt(Schema.string(),
            "IANA time zone for schedules, e.g. America/Los_Angeles. Defaults to the server's local zone"));
        f.put("automations", opt(Schema.bool(),
            "Run prompts, shell commands or Code Mode actions on a timer, on a cron schedule, or on push events from connected MCP servers. Defaults to true; set false to disable."));
        f.put("permissions", opt(opencode.schema.Permission.Ruleset,
            "Ordered tool permission rules applied to agent tool use"));
        f.put("policies", opt(Schema.array(opencode.schema.config.Policy.Info),
            "Ordered policies controlling access to providers, tools, and integrations"));
        f.put("agents", opt(Schema.record(Schema.string(), opencode.schema.config.Agent.Info),
            "Named built-in agent overrides and custom agent definitions"));
        f.put("snapshots", opt(Schema.bool(), "Enable snapshots used for undo and revert behavior"));
        f.put("watcher", opt(opencode.schema.config.Watcher.Info, "Filesystem watcher configuration"));
        f.put("formatter", opt(opencode.schema.config.Formatter.Info,
            "Enable built-in formatters or configure formatter overrides"));
        f.put("lsp", opt(opencode.schema.config.LSP.Info,
            "Enable built-in language servers or configure server overrides"));
        f.put("media", opt(opencode.schema.config.Media.Info, "Media processing configuration"));
        f.put("tool_output", opt(opencode.schema.config.ToolOutput.Info, "Tool output truncation thresholds"));
        f.put("mcp", opt(opencode.schema.config.Mcp.Info, "MCP server configuration"));
        f.put("compaction", opt(opencode.schema.config.Compaction.Info, "Conversation compaction behavior"));
        f.put("skills", opt(Schema.array(Schema.string()), "Additional paths or URLs to discover skills from"));
        f.put("commands", opt(Schema.record(Schema.string(), opencode.schema.config.Command.Info),
            "Named slash command definitions"));
        f.put("instructions", opt(Schema.array(Schema.string()),
            "Additional paths or URLs supplying ambient instructions"));
        f.put("references", opt(opencode.schema.config.Reference.Info,
            "Named local directories or Git repositories available as external context"));
        f.put("websearch", opt(opencode.schema.config.Websearch.Selection, "Web search provider selection"));
        f.put("plugins", opt(opencode.schema.config.Plugin.Plugins,
            "Ordered plugin enablement directives and external package declarations"));
        f.put("worktree", opt(opencode.schema.config.Worktree.Info,
            "Directory defaults for local worktree creation"));
        f.put("warming", opt(opencode.schema.config.Warming.Warming,
            "Keep recently active sessions warm with transient model requests (default: false)"));
        f.put("providers", opt(Schema.record(Schema.string(), opencode.schema.config.Provider.Info)));
        f.put("experimental", opt(opencode.schema.config.Experimental.Info));
        return java.util.Collections.unmodifiableMap(f);
    }

    /** {@code Config.Info} class record; unset optional keys are null. Nested values are decoded {@link Rec}/List/Map. */
    public record Info(
        String $schema, String shell, Object model, String default_agent, String update, String share,
        Rec enterprise, String username, String timezone, Boolean automations, Object permissions,
        List<Rec> policies, Map<String, Rec> agents, Boolean snapshots, Rec watcher, Object formatter, Object lsp,
        Rec media, Rec tool_output, Object mcp, Rec compaction, List<String> skills, Map<String, Rec> commands,
        List<String> instructions, Object references, Object websearch, Object plugins, Rec worktree, Object warming,
        Map<String, Rec> providers, Rec experimental) implements Schema.Codec {}

    /** {@code Config.Info} schema (identifier {@code Config.Info}). */
    public static final Schema<Rec> Info = Schema.clazz("Config.Info", InfoFields);

    /** {@code Config.Patch}. */
    public static final Schema<Rec> Patch = buildPatch();

    private static Schema<Rec> buildPatch() {
        Map<String, Schema<?>> title = new LinkedHashMap<>();
        title.put("model", opt(Schema.nullOr(opencode.schema.config.Model.Short)));
        Map<String, Schema<?>> agents = new LinkedHashMap<>();
        agents.put("title", opt(Schema.struct(title)));
        Map<String, Schema<?>> experimental = new LinkedHashMap<>();
        experimental.put("mcp_apps", opt(Schema.nullOr(Schema.bool())));
        Map<String, Schema<?>> fields = new LinkedHashMap<>();
        fields.put("shell", opt(Schema.nullOr(Schema.string())));
        fields.put("agents", opt(Schema.struct(agents)));
        fields.put("experimental", opt(Schema.struct(experimental)));
        return Schema.struct(fields).annotate("identifier", "Config.Patch");
    }

    /** {@code interface Patch}: decoded shape is a {@link Rec}. */
    public record PatchValue(Object shell, Object agents, Object experimental) implements Schema.Codec {}

    /** {@code Config.Document}. */
    public record Document(String type, String path, Rec info) implements Schema.Codec {}

    public static final Schema<Rec> Document = Schema.clazz("Config.Document", fields(
        "type", Schema.literal("document"),
        "path", opt(opencode.schema.Schema.AbsolutePath),
        "info", Info));

    /** {@code Config.Directory}. */
    public record Directory(String type, String path) implements Schema.Codec {}

    public static final Schema<Rec> Directory = Schema.clazz("Config.Directory", fields(
        "type", Schema.literal("directory"),
        "path", opencode.schema.Schema.AbsolutePath));

    /** {@code Config.Entry}: union of {@link #Document} and {@link #Directory}; the type {@code Entry} is a decoded Rec. */
    public static final Schema<Rec> Entry = Schema.<Rec>union(Document, Directory)
        .annotate("identifier", "Config.Entry");

    private static Map<String, Schema<?>> fields(Object... kv) {
        Map<String, Schema<?>> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Schema<?>) kv[i + 1]);
        return m;
    }

    private static final opencode.schema.Event.Definition Updated = opencode.schema.Event.ephemeral("config.updated", Map.of());

    /** {@code Config.Event} = {@code { Updated, Definitions: inventory(Updated) }}. */
    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Config.Updated;
        public static final List<opencode.schema.Event.Definition> Definitions = opencode.schema.Event.inventory(Config.Updated);
    }
}
