package opencode.cli;

import effect4j.Effect;
import effect4j.Exit;
import effect4j.provider.ChatTypes.Event;
import effect4j.provider.ChatTypes.Message;
import effect4j.provider.ChatTypes.Request;
import effect4j.provider.ChatTypes.TextDelta;
import effect4j.provider.ChatTypes.ToolCallComplete;
import effect4j.provider.OpenAiChatClient;
import effect4j.provider.ProviderError;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import opencode.ai.Loop;
import opencode.ai.Tool;
import opencode.core.Config;
import opencode.core.Skill;
import opencode.core.SkillScanner;
import opencode.core.tool.Runtime;
import opencode.core.tool.SkillTool;

/** CLI entry point: config -> OpenAI-compatible client -> tool loop, as a one-shot or a REPL. */
public final class Main {
    private Main() {}

    static final String DEFAULT_PROMPT = "You are an expert coding agent running in a terminal. Help the user with software "
            + "engineering tasks by reading, searching, editing and writing files and running shell commands in the "
            + "working directory using the tools provided. Prefer small, targeted changes, verify your work, and keep "
            + "answers concise.";

    public static void main(String[] args) {
        System.exit(run(args, System.in, System.out, System.err, null));
    }

    public static int run(String[] args, InputStream in, PrintStream out, PrintStream err, Loop.ChatModel modelOverride) {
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
        String model = modelId != null ? modelId : cfg.provider().model();
        Loop.ChatModel chat = modelOverride != null
                ? modelOverride
                : Loop.ChatModel.of(new OpenAiChatClient(cfg.provider().baseUrl(), cfg.provider().apiKey()));

        List<Path> roots = new ArrayList<>(SkillScanner.defaultRoots(dir, home));
        for (String p : cfg.skillPaths()) {
            String q = p.startsWith("~/") ? home.resolve(p.substring(2)).toString() : p;
            roots.add(dir.resolve(q));
        }
        SkillScanner.Result scan = SkillScanner.scan(roots);
        scan.warnings().forEach(w -> err.println("[skills] " + w));
        Skill.Registry registry = new Skill.Registry();
        SkillScanner.registerAll(registry, scan);

        List<Tool> tools = new ArrayList<>(Runtime.builtins(dir));
        tools.add(SkillTool.tool(registry));

        List<Message> history = new ArrayList<>();
        history.add(Message.system(systemPrompt(cfg, registry)));

        if (prompt != null) {
            return turn(chat, model, cfg, tools, history, prompt, out, err) ? 0 : 1;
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
                turn(chat, model, cfg, tools, history, line, out, err);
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
    private static boolean turn(Loop.ChatModel chat, String model, Config cfg, List<Tool> tools, List<Message> history,
            String text, PrintStream out, PrintStream err) {
        List<Message> msgs = new ArrayList<>(history);
        msgs.add(Message.user(text));
        Request req = new Request(model, msgs, List.of(), cfg.provider().temperature(), cfg.provider().maxTokens());
        boolean[] midLine = {false};
        java.util.function.Consumer<Event> onEvent = e -> {
            if (e instanceof TextDelta d) {
                out.print(d.text());
                out.flush();
                midLine[0] = !d.text().endsWith("\n");
            } else if (e instanceof ToolCallComplete c) {
                if (midLine[0]) out.println();
                midLine[0] = false;
                String a = c.call().argumentsJson() == null ? "" : c.call().argumentsJson().replaceAll("\\s+", " ");
                if (a.length() > 120) a = a.substring(0, 120) + "...";
                out.println("[tool] " + c.call().name() + "(" + a + ")");
            }
        };
        Exit<Loop.Result, ProviderError> exit;
        try {
            exit = Effect.runExit(Loop.run(chat, req, tools, cfg.maxSteps(), onEvent));
        } catch (RuntimeException ex) {
            if (midLine[0]) out.println();
            err.println("Error: " + ex);
            return false;
        }
        if (midLine[0]) out.println();
        switch (exit) {
            case Exit.Success<Loop.Result, ProviderError> s -> {
                Loop.Result r = s.value();
                history.add(Message.user(text));
                history.addAll(r.messages());
                var u = r.usage();
                err.println("[usage] steps=" + r.steps().size() + " prompt=" + (u == null ? 0 : u.promptTokens())
                        + " completion=" + (u == null ? 0 : u.completionTokens()));
                return true;
            }
            case Exit.Failure<Loop.Result, ProviderError> f -> {
                err.println("Error: [" + f.error().tag() + "] " + f.error().message());
                return false;
            }
            case Exit.Die<Loop.Result, ProviderError> d -> {
                err.println("Error: " + d.defect());
                return false;
            }
        }
    }
}
