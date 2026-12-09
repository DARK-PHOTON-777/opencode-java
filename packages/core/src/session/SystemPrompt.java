package opencode.core.session;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Upstream namespace {@code SessionSystemPrompt}. */
public final class SystemPrompt {
    private SystemPrompt() {}

    private static final String RESOURCE = "/opencode/core/session/runner/prompt/system.txt";
    private static final String FILE = "packages/core/src/session/runner/prompt/system.txt";

    /** Upstream: {@code import PROMPT from "./runner/prompt/system.txt"}. */
    public static final String PROMPT = loadPrompt();

    private static String loadPrompt() {
        try (InputStream in = SystemPrompt.class.getResourceAsStream(RESOURCE)) {
            if (in != null) return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
        try {
            Path dir = Path.of("").toAbsolutePath();
            while (dir != null) {
                Path p = dir.resolve(FILE);
                if (Files.exists(p)) return Files.readString(p, StandardCharsets.UTF_8);
                dir = dir.getParent();
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("system.txt not found");
    }

    public static String make(List<String> tools) {
        return render(PROMPT, tools);
    }

    public static String render(String prompt, List<String> tools) {
        List<String> instructions = new ArrayList<>();
        if (tools.contains("shell")) {
            instructions.add("- Prefer dedicated tools over shell commands; fall back to the shell when a tool cannot do what you need.");
            instructions.add("- Do not chain shell commands with separators like `echo \"====\";` or `printf '---'`; the output becomes noisy in a way that makes the user's side of the conversation worse.");
        }
        if (tools.contains("write")) {
            instructions.add("- Use the write tool to create files or completely replace their content. Prefer using the edit tool for targeted changes.");
        }
        if (tools.contains("edit")) {
            instructions.add("- Use the edit tool for targeted changes to existing text files. It replaces the exact text in `oldString` with `newString`, and the values must differ. By default, `oldString` must occur exactly once. If it occurs multiple times, include more surrounding context to make it unique or set `replaceAll` to true to replace every occurrence.");
        }
        // String#replace(first occurrence only) in JS with a string pattern
        String token = "${OPENCODE_TOOL_GUIDANCE}";
        int i = prompt.indexOf(token);
        if (i < 0) return prompt;
        return prompt.substring(0, i) + String.join("\n", instructions) + prompt.substring(i + token.length());
    }
}
