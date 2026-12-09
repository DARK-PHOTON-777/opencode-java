package opencode.core.shell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Shared helpers for the shell-scan tests (no upstream counterpart): JS-object shaped views of
 * {@link Scan.Result}, list/map literal builders, and the Bun.which / Bun.spawnSync replacements.
 */
final class ScanTestSupport {
    private ScanTestSupport() {}

    /** JS array literal. */
    static List<Object> L(Object... xs) {
        return new ArrayList<>(Arrays.asList(xs));
    }

    /** JS object literal (alternating key, value). */
    static Map<String, Object> M(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /** The upstream object shape of a result: {kind, commands} or {kind, reason}. */
    static Map<String, Object> obj(Scan.Result r) {
        if (r instanceof Scan.Scanned s) {
            List<Object> cmds = new ArrayList<>();
            for (Scan.Command c : s.commands()) cmds.add(c.toMap());
            return M("kind", "scanned", "commands", cmds);
        }
        return M("kind", "opaque", "reason", ((Scan.Opaque) r).reason());
    }

    /** `result.commands` once `kind` is known to be "scanned"; null when opaque. */
    static List<Scan.Command> commands(Scan.Result r) {
        return r instanceof Scan.Scanned s ? s.commands() : null;
    }

    /** `commands.map((c) => c.words[0])` */
    static List<String> heads(List<Scan.Command> commands) {
        List<String> out = new ArrayList<>();
        for (Scan.Command c : commands) out.add(c.words.isEmpty() ? null : c.words.get(0));
        return out;
    }

    static Scan.Command at(List<Scan.Command> commands, int index) {
        int i = index < 0 ? commands.size() + index : index;
        return i >= 0 && i < commands.size() ? commands.get(i) : null;
    }

    static List<Object> words(List<Scan.Command> commands) {
        List<Object> out = new ArrayList<>();
        for (Scan.Command c : commands) out.add(c.words);
        return out;
    }

    static List<String> resources(List<Scan.Command> commands) {
        List<String> out = new ArrayList<>();
        for (Scan.Command c : commands) out.add(c.resource);
        return out;
    }

    // ---- Bun.which / Bun.spawnSync

    /** Bun.which: first executable named `name` on PATH, or null. */
    static String which(String name) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(":")) {
            if (dir.isEmpty()) continue;
            Path p = Path.of(dir, name);
            if (Files.isRegularFile(p) && Files.isExecutable(p)) return p.toString();
        }
        return null;
    }

    record Exec(int exitCode, String stdout, String stderr) {}

    /** Bun.spawnSync with env {PATH: "/usr/bin:/bin", LC_ALL: "C"}. */
    static Exec spawnSync(List<String> command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.environment().clear();
            pb.environment().put("PATH", "/usr/bin:/bin");
            pb.environment().put("LC_ALL", "C");
            Path out = Files.createTempFile("scan-out", ".txt");
            Path err = Files.createTempFile("scan-err", ".txt");
            try {
                pb.redirectOutput(out.toFile()).redirectError(err.toFile()).redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")));
                Process p = pb.start();
                if (!p.waitFor(30, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    throw new IllegalStateException("timeout: " + command);
                }
                return new Exec(
                        p.exitValue(),
                        Files.readString(out, StandardCharsets.UTF_8),
                        Files.readString(err, StandardCharsets.UTF_8));
            } finally {
                Files.deleteIfExists(out);
                Files.deleteIfExists(err);
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The `[...(bash ? ["--noprofile","--norc"] : ["-f"]), "-c", script]` argument vector. */
    static List<String> shellCommand(String shell, String executable, String script) {
        List<String> c = new ArrayList<>();
        c.add(executable);
        if (shell.equals("bash")) {
            c.add("--noprofile");
            c.add("--norc");
        } else if (shell.equals("zsh")) c.add("-f");
        c.add("-c");
        c.add(script);
        return c;
    }
}
