package opencode.cli;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.Stream;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import opencode.ai.AI;
import opencode.ai.Loop;
import opencode.ai.Model;
import opencode.ai.Text;
import opencode.ai.Tool;
import opencode.ai.providers.OpenAICompatible;
import opencode.ai.schema.Events.StreamEvent;
import opencode.ai.schema.Events.TextDelta;
import opencode.ai.schema.Events.ToolCall;
import opencode.ai.schema.Messages.Message;
import opencode.ai.schema.Options.GenerationOptionsFields;
import opencode.tools.Config;
import opencode.tools.Runtime;
import opencode.tools.Skill;
import opencode.tools.SkillScanner;
import opencode.tools.SkillTool;

/** CLI entry point: config -> OpenAI-compatible client -> tool loop, as a one-shot or a REPL. */
public final class Main {
    private Main() {}

    static final String DEFAULT_PROMPT = "You are an expert coding agent running in a terminal. Help the user with software "
            + "engineering tasks by reading, searching, editing and writing files and running shell commands in the "
            + "working directory using the tools provided. Prefer small, targeted changes, verify your work, and keep "
            + "answers concise.";

    public static void main(String[] args) {
        System.exit(run(args, System.in, System.out, System.err));
    }

    public static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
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

        List<Object> history = new ArrayList<>();
        String system = systemPrompt(cfg, registry);

        if (prompt != null) {
            return turn(model, system, cfg, tools, history, prompt, out, err) ? 0 : 1;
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
                turn(model, system, cfg, tools, history, line, out, err);
            }
        } catch (java.io.IOException e) {
            err.println("Input error: " + e.getMessage());
            return 1;
        }
        return 0;
    }

    private static String next(String[] args, int i, String flag) {
        if (i >= args.length) throw new IllegalArgumentException("Missing value for " + flag);
        return args[i];
    }

    static String systemPrompt(Config cfg, Skill.Registry registry) {
        StringBuilder sb = new StringBuilder(cfg.systemPrompt() != null ? cfg.systemPrompt() : DEFAULT_PROMPT);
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

    /** Runs one user turn, appending the new messages to history. Returns false on a provider error. */
    private static boolean turn(Model model, String system, Config cfg, List<Object> tools, List<Object> history,
            String text, PrintStream out, PrintStream err) {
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
        Stream<StreamEvent, ?> events = Stream.tap(Text.loop(loop, null), event -> Effect.sync(() -> {
            print(event, midLine, out);
            return null;
        }));
        Exit<Loop.Collected, Object> exit;
        try {
            exit = Effect.runExit(Effect.provide(Loop.collect(events), AI.fetchLayer()));
        } catch (RuntimeException ex) {
            if (midLine[0]) out.println();
            err.println("Error: " + ex);
            return false;
        }
        if (midLine[0]) out.println();
        switch (exit) {
            case Exit.Success<Loop.Collected, Object> s -> {
                Loop.Collected r = s.value();
                history.add(Message.user(text));
                history.addAll(r.messages());
                var u = r.usage();
                err.println("[usage] steps=" + r.steps().size()
                        + " input=" + (u == null || u.inputTokens() == null ? 0 : u.inputTokens().longValue())
                        + " output=" + (u == null || u.outputTokens() == null ? 0 : u.outputTokens().longValue()));
                return true;
            }
            case Exit.Failure<Loop.Collected, Object> f -> {
                Object e = f.error();
                err.println("Error: " + (e instanceof Throwable t ? t.getMessage() : String.valueOf(e)));
                return false;
            }
            case Exit.Die<Loop.Collected, Object> d -> {
                err.println("Error: " + d.defect());
                return false;
            }
        }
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
