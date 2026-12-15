package opencode.cli;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.Stream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import opencode.ai.AI;
import opencode.ai.Loop;
import opencode.ai.Model;
import opencode.ai.Tool;
import opencode.ai.Text;
import opencode.ai.providers.OpenAICompatible;
import opencode.ai.schema.Events.Finish;
import opencode.ai.schema.Events.StepFinish;
import opencode.ai.schema.Events.StepStart;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.TextDelta;
import opencode.ai.schema.Events.ToolCall;
import opencode.ai.schema.Events.ToolInputError;
import opencode.ai.schema.Events.ToolResult;
import opencode.ai.schema.Messages.AssistantMessage;
import opencode.ai.schema.Messages.ContentPart;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Messages.TextPart;
import opencode.ai.schema.Messages.ToolCallPart;
import opencode.ai.schema.Options.GenerationOptionsFields;
import opencode.tools.Config;
import opencode.tools.Runtime;
import opencode.tools.ShellTool;
import opencode.tools.Skill;
import opencode.tools.SkillScanner;
import opencode.tools.SkillTool;
import sun.misc.Signal;
import sun.misc.SignalHandler;

/** CLI entry point: config -> OpenAI-compatible client -> tool loop, as a one-shot or a REPL. */
public final class Main {
    private Main() {}

    static final String DEFAULT_PROMPT = "You are an expert coding agent running in a terminal. Help the user with software "
            + "engineering tasks by reading, searching, editing and writing files and running shell commands in the "
            + "working directory using the tools provided. Prefer small, targeted changes, verify your work, and keep "
            + "answers concise.";

    public static void main(String[] args) {
        // Before any HTTP client exists: honour system proxies and the Windows trust store (corporate networks).
        effect4j.NetDefaults.apply();
        System.exit(run(args, System.in, System.out, System.err, true));
    }

    public static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
        return run(args, in, out, err, false);
    }

    /** With {@code handleSigint}, Ctrl-C cancels the running turn, or exits the process at an idle prompt. */
    static int run(String[] args, InputStream in, PrintStream out, PrintStream err, boolean handleSigint) {
        Session session = new Session(handleSigint);
        Runnable restore = handleSigint ? installSigint(session) : () -> {};
        try {
            return runSession(args, in, out, err, session);
        } finally {
            restore.run();
        }
    }

    private static int runSession(String[] args, InputStream in, PrintStream out, PrintStream err, Session session) {
        Path dir = Path.of("").toAbsolutePath();
        Path configFile = null;
        String prompt = null;
        String modelId = null;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--dir" -> dir = Path.of(next(args, ++i, "--dir")).toAbsolutePath();
                    case "--config" -> configFile = Path.of(next(args, ++i, "--config")).toAbsolutePath();
                    case "-p", "--prompt" -> prompt = next(args, ++i, args[i - 1]);
                    case "--model" -> modelId = next(args, ++i, "--model");
                    default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
                }
            }
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            err.println("Usage: opencode [--dir <path>] [--config <file>] [--model <id>] [-p <prompt>]");
            return 2;
        }

        Path home = Path.of(System.getProperty("user.home"));
        Config cfg;
        try {
            cfg = Config.load(dir, home, configFile);
        } catch (Config.ConfigError e) {
            err.println("Config error: " + e.getMessage());
            return 2;
        }
        String modelName = modelId != null ? modelId : cfg.provider().model();
        if (modelName == null) {
            err.println("Config error: Missing provider.model: set it in opencode.json or pass --model");
            return 2;
        }
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("baseURL", cfg.provider().baseUrl());
        // apiKey false sends no credential (local servers such as Ollama).
        settings.put("apiKey", cfg.provider().apiKey() == null || cfg.provider().apiKey().isEmpty()
                ? Boolean.FALSE : cfg.provider().apiKey());
        Model model = OpenAICompatible.model.apply(modelName, settings);

        List<Path> roots = new ArrayList<>(SkillScanner.defaultRoots(dir, home));
        for (String p : cfg.skillPaths()) {
            String q = p.startsWith("~/") ? home.resolve(p.substring(2)).toString() : p;
            roots.add(dir.resolve(q));
        }
        SkillScanner.Result scan = SkillScanner.scan(roots);
        scan.warnings().forEach(w -> err.println("[skills] " + w));
        Skill.Registry registry = new Skill.Registry();
        SkillScanner.registerAll(registry, scan);

        List<Object> tools = new ArrayList<>(Runtime.builtins(dir));
        tools.add(SkillTool.tool(registry));
        if (cfg.skillsAsTools()) addSkillAliases(tools, registry, err);

        List<Object> history = new ArrayList<>();
        String system = systemPrompt(cfg, registry, instructions(dir, home, err));

        if (prompt != null) {
            return runTurn(session, model, system, cfg, tools, history, prompt, out, err).ok() ? 0 : 1;
        }

        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
            while (true) {
                out.print("> ");
                out.flush();
                String line = reader.readLine();
                if (line == null) break;
                line = line.strip();
                if (line.isEmpty()) continue;
                if (line.equals("/exit")) break;
                if (line.equals("/skills")) {
                    if (registry.list().isEmpty()) out.println("No skills found.");
                    registry.list().forEach(s -> out.println(s.name() + " - " + s.description()));
                    continue;
                }
                history.addAll(runTurn(session, model, system, cfg, tools, history, line, out, err).kept());
            }
        } catch (IOException e) {
            err.println("Input error: " + e.getMessage());
            return 1;
        }
        return 0;
    }

    private static String next(String[] args, int i, String flag) {
        if (i >= args.length) throw new IllegalArgumentException("Missing value for " + flag);
        return args[i];
    }

    /** One tool per skill, named by its id, for the models that call a skill as if it were a tool. */
    static void addSkillAliases(List<Object> tools, Skill.Registry registry, PrintStream err) {
        Set<String> taken = new HashSet<>();
        for (Object t : tools) taken.add(((Tool) t).name());
        for (Skill.Info s : registry.list()) {
            if (!SkillTool.isAliasId(s.id())) {
                err.println("[skills] not offered as a tool, id must match ^[a-zA-Z0-9_-]{1,64}$: " + s.id());
            } else if (!taken.add(s.id())) {
                err.println("[skills] not offered as a tool, name is already a tool: " + s.id());
            } else {
                tools.add(SkillTool.aliasTool(registry, s));
            }
        }
    }

    static String systemPrompt(Config cfg, Skill.Registry registry, String instructions) {
        StringBuilder sb = new StringBuilder(cfg.systemPrompt() != null ? cfg.systemPrompt() : DEFAULT_PROMPT);
        if (!instructions.isEmpty()) sb.append("\n\n").append(instructions);
        if (!registry.list().isEmpty()) {
            sb.append("\n\nUse the skill tool to load a skill when the task matches its description.\n<available_skills>\n");
            for (Skill.Info s : registry.list()) {
                sb.append("  <skill>\n    <name>").append(s.name()).append("</name>\n    <description>")
                        .append(s.description()).append("</description>\n  </skill>\n");
            }
            sb.append("</available_skills>");
        }
        return sb.toString();
    }

    /**
     * AGENTS.md from the global config folder, then from the project folder (the order instruction-discovery renders
     * them), each under an {@code Instructions from: <path>} header and joined by blank lines.
     */
    static String instructions(Path dir, Path home, PrintStream err) {
        Set<Path> paths = new LinkedHashSet<>();
        paths.add(home.resolve(".config").resolve("opencode").resolve("AGENTS.md").toAbsolutePath().normalize());
        paths.add(dir.resolve("AGENTS.md").toAbsolutePath().normalize());
        List<String> parts = new ArrayList<>();
        for (Path p : paths) {
            if (!Files.isRegularFile(p)) continue;
            try {
                parts.add("Instructions from: " + p + "\n" + Files.readString(p, StandardCharsets.UTF_8));
            } catch (IOException e) {
                err.println("[instructions] cannot read " + p + ": " + e.getMessage());
            }
        }
        return String.join("\n\n", parts);
    }

    /** What one turn leaves in history: the user message, then the messages of every step that completed. */
    record Turn(boolean ok, List<Object> kept) {}

    /** Owns the turn in progress, so a Ctrl-C from the signal thread can cancel it. */
    static final class Session {
        private final boolean exitWhenIdle;
        private volatile Running running;

        /** The worker running a turn, and the flag that silences its output once it is cancelled. */
        record Running(FutureTask<Turn> task, AtomicBoolean cancelled) {}

        Session(boolean exitWhenIdle) {
            this.exitWhenIdle = exitWhenIdle;
        }

        void cancel() {
            Running r = running;
            if (r == null) {
                if (exitWhenIdle) System.exit(130);
                return;
            }
            r.cancelled().set(true);
            r.task().cancel(true);
            ShellTool.killRunning();
        }
    }

    /** Routes Ctrl-C to the session. Returns the action that restores the previous handler. */
    private static Runnable installSigint(Session session) {
        try {
            Signal sig = new Signal("INT");
            SignalHandler previous = Signal.handle(sig, signal -> session.cancel());
            return () -> Signal.handle(sig, previous);
        } catch (RuntimeException | LinkageError e) {
            // No sun.misc.Signal here: Ctrl-C keeps its default behaviour.
            return () -> {};
        }
    }

    /** Runs one turn on a worker thread, so Ctrl-C can cancel it while the caller waits. */
    private static Turn runTurn(Session session, Model model, String system, Config cfg, List<Object> tools,
            List<Object> history, String text, PrintStream out, PrintStream err) {
        AtomicBoolean cancelled = new AtomicBoolean();
        FutureTask<Turn> task = new FutureTask<>(
                () -> turn(model, system, cfg, tools, history, text, out, err, cancelled));
        session.running = new Session.Running(task, cancelled);
        try {
            Thread worker = new Thread(task, "turn");
            worker.setDaemon(true);
            worker.start();
            return task.get();
        } catch (CancellationException e) {
            out.println();
            err.println("[cancelled]");
            return new Turn(false, List.of(Message.user(text)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("Error: interrupted");
            return new Turn(false, List.of(Message.user(text)));
        } catch (ExecutionException e) {
            err.println("Error: " + e.getCause());
            return new Turn(false, List.of(Message.user(text)));
        } finally {
            session.running = null;
        }
    }

    private static Turn turn(Model model, String system, Config cfg, List<Object> tools, List<Object> history,
            String text, PrintStream out, PrintStream err, AtomicBoolean cancelled) {
        List<Object> messages = new ArrayList<>(history);
        messages.add(Message.user(text));
        Double temperature = cfg.provider().temperature();
        Double maxTokens = cfg.provider().maxTokens() == null ? null : cfg.provider().maxTokens().doubleValue();
        GenerationOptionsFields generation = temperature == null && maxTokens == null
                ? null : new GenerationOptionsFields(maxTokens, temperature, null, null, null, null, null, null);
        Text.LLMRequestInput request = new Text.LLMRequestInput(model, system, tools, null, null, null, null, null,
                messages, generation, null, null, null, null);
        Text.LLMLoopInput loop = new Text.LLMLoopInput(request, tools, steps -> steps.size() >= cfg.maxSteps());

        boolean[] midLine = {false};
        List<StreamEvent> events = new ArrayList<>();
        Stream<StreamEvent, ?> stream = Stream.tap(Text.loop(loop, null), event -> Effect.sync(() -> {
            events.add(event);
            if (!cancelled.get()) print(event, midLine, out);
            return null;
        }));
        Exit<Loop.Collected, Object> exit;
        try {
            exit = Effect.runExit(Effect.provide(Loop.collect(stream), AI.fetchLayer()));
        } catch (RuntimeException ex) {
            if (midLine[0]) out.println();
            err.println("Error: " + ex);
            return new Turn(false, withCompletedSteps(text, events));
        }
        if (cancelled.get()) return new Turn(false, List.of(Message.user(text)));
        if (midLine[0]) out.println();
        switch (exit) {
            case Exit.Success<Loop.Collected, Object> s -> {
                Loop.Collected r = s.value();
                var u = r.usage();
                err.println("[usage] steps=" + r.steps().size()
                        + " input=" + (u == null || u.inputTokens() == null ? 0 : u.inputTokens().longValue())
                        + " output=" + (u == null || u.outputTokens() == null ? 0 : u.outputTokens().longValue()));
                if (!hasTextOrToolCall(r.message())) err.println("(empty reply from model)");
                List<Object> kept = new ArrayList<>();
                kept.add(Message.user(text));
                kept.addAll(r.messages());
                return new Turn(true, kept);
            }
            case Exit.Failure<Loop.Collected, Object> f -> {
                Object e = f.error();
                err.println("Error: " + (e instanceof Throwable t ? t.getMessage() : String.valueOf(e)));
                return new Turn(false, withCompletedSteps(text, events));
            }
            case Exit.Die<Loop.Collected, Object> d -> {
                err.println("Error: " + d.defect());
                return new Turn(false, withCompletedSteps(text, events));
            }
        }
    }

    private static boolean hasTextOrToolCall(AssistantMessage message) {
        if (message == null) return false;
        for (ContentPart part : message.content()) {
            if (part instanceof ToolCallPart) return true;
            if (part instanceof TextPart t && !t.text().isBlank()) return true;
        }
        return false;
    }

    /**
     * The user message and the messages of the completed steps of a turn that failed. The loop only reports messages on
     * success, so they are rebuilt from the events seen so far: the prefix ends at the last step whose tool calls all
     * have results, which keeps every tool call paired with its result.
     */
    static List<Object> withCompletedSteps(String text, List<StreamEvent> events) {
        List<Object> kept = new ArrayList<>();
        kept.add(Message.user(text));
        int end = completedPrefix(events);
        if (end == 0) return kept;
        List<StreamEvent> prefix = new ArrayList<>(events.subList(0, end));
        prefix.add(new Finish("stop", null, null, null, null, null));
        Exit<Loop.Collected, Object> exit = Effect.runExit(Loop.collect(Stream.<StreamEvent, Object>fromIterable(prefix)));
        if (exit instanceof Exit.Success<Loop.Collected, Object> s) kept.addAll(s.value().messages());
        return kept;
    }

    /** The length of the leading events made of whole steps, each followed by results for all its tool calls. */
    static int completedPrefix(List<StreamEvent> events) {
        int n = events.size();
        int keep = 0;
        int i = 0;
        while (i < n && events.get(i) instanceof StepStart) {
            Set<String> pending = new LinkedHashSet<>();
            int j = i + 1;
            while (j < n && !(events.get(j) instanceof StepFinish) && !(events.get(j) instanceof StepStart)) {
                StreamEvent e = events.get(j);
                if (e instanceof ToolCall c && !Boolean.TRUE.equals(c.providerExecuted())) pending.add(c.id());
                if (e instanceof ToolInputError bad) pending.add(bad.id());
                j++;
            }
            if (j >= n || !(events.get(j) instanceof StepFinish)) break;
            int k = j + 1;
            while (k < n && !(events.get(k) instanceof StepStart)) {
                if (events.get(k) instanceof ToolResult r) pending.remove(r.id());
                k++;
            }
            if (!pending.isEmpty()) break;
            keep = k;
            i = k;
        }
        return keep;
    }

    private static void print(StreamEvent event, boolean[] midLine, PrintStream out) {
        if (event instanceof TextDelta d) {
            out.print(d.text());
            out.flush();
            midLine[0] = !d.text().endsWith("\n");
        } else if (event instanceof ToolCall c) {
            if (midLine[0]) out.println();
            midLine[0] = false;
            String a = String.valueOf(c.input()).replaceAll("\\s+", " ");
            if (a.length() > 120) a = a.substring(0, 120) + "...";
            out.println("[tool] " + c.name() + "(" + a + ")");
        }
    }
}
