package opencode.core.util;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Port of util/which.ts. The npm {@code which} package is replaced by an equivalent PATH search. */
public final class Which {
    private Which() {}

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().startsWith("windows");

    public static String which(String cmd) {
        return which(cmd, null, null);
    }

    public static String which(String cmd, Map<String, String> env) {
        return which(cmd, env, null);
    }

    /** Returns the resolved path or null. {@code env} may be null; {@code bin} is appended to PATH. */
    public static String which(String cmd, Map<String, String> env, String bin) {
        String base = first(get(env, "PATH"), get(env, "Path"), System.getenv("PATH"), System.getenv("Path"), "");
        String full = !base.isEmpty() && bin != null && !bin.isEmpty() ? base + File.pathSeparator + bin : !base.isEmpty() ? base : bin;
        String pathExt = first(get(env, "PATHEXT"), get(env, "PathExt"), System.getenv("PATHEXT"), System.getenv("PathExt"), null);
        String found = search(cmd, full, pathExt);
        return found != null ? found : appExecutionAlias(cmd, full);
    }

    private static String get(Map<String, String> env, String key) {
        return env == null ? null : env.get(key);
    }

    private static String first(String... values) {
        for (String v : values) if (v != null) return v;
        return null;
    }

    private static String search(String cmd, String pathEnv, String pathExtEnv) {
        List<String> dirs = new ArrayList<>();
        if (WINDOWS) dirs.add(Paths.get("").toAbsolutePath().toString());
        boolean slash = cmd.contains("/") || (WINDOWS && cmd.contains("\\"));
        if (slash) dirs.add("");
        else for (String part : (pathEnv == null ? "" : pathEnv).split(Pattern.quote(File.pathSeparator), -1)) {
            dirs.add(part.length() >= 2 && part.startsWith("\"") && part.endsWith("\"") ? part.substring(1, part.length() - 1) : part);
        }
        List<String> exts = new ArrayList<>();
        exts.add("");
        if (WINDOWS) {
            String raw = pathExtEnv != null ? pathExtEnv : ".EXE;.CMD;.BAT;.COM";
            List<String> list = new ArrayList<>();
            for (String e : raw.split(";")) if (!e.isEmpty()) list.add(e);
            if (cmd.contains(".") && !list.isEmpty() && !list.get(0).isEmpty()) {
                exts.clear();
                exts.add("");
            }
            exts.addAll(list);
        }
        for (String dir : dirs) {
            Path joined = dir.isEmpty() ? Path.of(cmd) : Path.of(dir, cmd);
            for (String ext : exts) {
                String candidate = joined + ext;
                if (isExecutable(candidate)) return candidate;
            }
        }
        return null;
    }

    private static boolean isExecutable(String file) {
        Path p = Path.of(file);
        if (!Files.isRegularFile(p)) return false;
        return WINDOWS || Files.isExecutable(p);
    }

    /**
     * Microsoft Store apps put app execution aliases in WindowsApps on PATH; they launch like any executable but stat
     * rejects them, so {@code which} skips them.
     */
    public static boolean isAppExecutionAlias(String file) {
        if (!WINDOWS) return false;
        Path p = Path.of(file);
        return Files.exists(p, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(p) && Files.exists(p);
    }

    private static String appExecutionAlias(String cmd, String search) {
        if (!WINDOWS || search == null || search.isEmpty()) return null;
        Path parent = Path.of(cmd).getParent();
        if (parent != null) return null;
        String name = cmd.toLowerCase().endsWith(".exe") ? cmd : cmd + ".exe";
        for (String dir : search.split(";")) {
            if (dir.isEmpty()) continue;
            String d = dir.replaceFirst("^\"(.*)\"$", "$1");
            String candidate = Path.of(d, name).toString();
            if (isAppExecutionAlias(candidate)) return candidate;
        }
        return null;
    }
}
