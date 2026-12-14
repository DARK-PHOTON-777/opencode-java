package opencode.core.shell;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import opencode.core.util.Which;
import opencode.util.FsUtil;

/**
 * Port of shell/select.ts ({@code export * as ShellSelect}). Chooses the shell a command runs in and names it.
 *
 * <p>Stand-ins and differences (see port/status/m13-shell.md): the Effect service, its State editor, the bus event and
 * the Global bin are omitted, so {@code bin} is a plain argument (null when unset). {@code process.env.SHELL} is read
 * through {@link #envShell}, which tests replace. Upstream's {@code stat} that throws on EACCES is answered as "no
 * such file" here. The Windows branches are ported but only the Linux paths are exercised by the tests.
 */
public final class Select {
    private Select() {}

    /** Upstream {@code process.env.SHELL}; replaceable so tests can select a shell without mutating the process env. */
    public static Supplier<String> envShell = () -> System.getenv("SHELL");

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().startsWith("windows");

    /** Upstream {@code META}: the per-shell flags, keyed by normalized name. */
    private record Meta(boolean deny, boolean login, boolean ps) {}

    private static final Map<String, Meta> META = Map.of(
            "bash", new Meta(false, true, false),
            "dash", new Meta(false, true, false),
            "fish", new Meta(true, true, false),
            "ksh", new Meta(false, true, false),
            "nu", new Meta(true, false, false),
            "powershell", new Meta(false, false, true),
            "pwsh", new Meta(false, false, true),
            "sh", new Meta(false, true, false),
            "zsh", new Meta(false, true, false));

    /** Upstream {@code Item}: a shell found on the machine. */
    public record Item(String path, String name, boolean acceptable) {}

    /** Upstream {@code Options}: {@code gitbash} is an explicit Git Bash path (may be null). */
    public record Options(String gitbash) {}

    /** Upstream {@code ResolveInput}: {@code priority} is "config" or "compat". */
    public record ResolveInput(String priority) {}

    private static final Pattern ROOTED_RE = Pattern.compile("^(?:[A-Za-z]:[\\\\/]|[\\\\/])");
    private static final Pattern NAME_WIN_RE = Pattern.compile("^[A-Za-z]:[\\\\/]|\\\\|\\.exe$", Pattern.CASE_INSENSITIVE);

    private record Stat(boolean isFile, long size) {}

    /** Upstream {@code stat(file)} (statSync with throwIfNoEntry false); null when missing or unreadable. */
    private static Stat stat(String file) {
        try {
            Path p = Paths.get(file);
            if (!Files.exists(p)) return null;
            return new Stat(Files.isRegularFile(p), Files.size(p));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String windowsPath(String file) {
        return FsUtil.windowsPath(file);
    }

    /** Node's {@code path.win32.dirname} for the cases this file uses: "." when there is no separator. */
    private static String winDirname(String p) {
        int i = Math.max(p.lastIndexOf('\\'), p.lastIndexOf('/'));
        if (i < 0) return ".";
        if (i == 0) return p.substring(0, 1);
        return p.substring(0, i);
    }

    private static String findExecutable(String name, String bin) {
        return Which.which(name, null, bin);
    }

    private static String full(String file, Options options, String bin) {
        if (!WINDOWS) return file;
        String shell = windowsPath(file);
        if (!".".equals(winDirname(shell))) {
            if (shell.startsWith("/") && name(shell).equals("bash")) return orElse(gitbash(options, bin), shell);
            return shell;
        }
        if (name(shell).equals("bash")) return orElse(gitbash(options, bin), orElse(findExecutable(shell, bin), shell));
        return orElse(findExecutable(shell, bin), shell);
    }

    private static String orElse(String a, String b) {
        return a != null ? a : b;
    }

    private static Meta meta(String file) {
        return META.get(name(file));
    }

    private static boolean compatible(String file) {
        Meta m = meta(file);
        return m == null || !m.deny();
    }

    /** Node's {@code path.isAbsolute} on the platform the server runs on, of the Windows-normalized path. */
    private static boolean rooted(String file) {
        String p = windowsPath(file);
        return WINDOWS ? ROOTED_RE.matcher(p).find() : p.startsWith("/");
    }

    private static String executable(String file, Options options, String bin) {
        String shell = full(file, options, bin);
        if (rooted(shell)) {
            // Check the alias first: stat throws EACCES for it.
            if (Which.isAppExecutionAlias(shell)) return shell;
            Stat s = stat(shell);
            if (s != null && s.isFile()) return shell;
            return null;
        }
        return findExecutable(shell, bin);
    }

    private static List<String> win(Options options, String bin) {
        List<String> candidates = new ArrayList<>();
        candidates.add(findExecutable("pwsh", bin));
        candidates.add(findExecutable("powershell", bin));
        candidates.add(gitbash(options, bin));
        String comspec = System.getenv("COMSPEC");
        candidates.add(comspec != null && !comspec.isEmpty() ? comspec : "cmd.exe");
        Set<String> out = new LinkedHashSet<>();
        for (String c : candidates) if (c != null && !c.isEmpty()) out.add(full(c, options, bin));
        return new ArrayList<>(out);
    }

    private static List<String> unix() {
        String text;
        try {
            text = Files.readString(Paths.get("/etc/shells"));
        } catch (IOException | RuntimeException e) {
            text = "";
        }
        if (!text.isEmpty()) {
            Set<String> out = new LinkedHashSet<>();
            for (String line : text.split("\n", -1)) {
                if (!line.trim().isEmpty() && !line.startsWith("#")) out.add(line);
            }
            return new ArrayList<>(out);
        }
        return List.of("/bin/bash", "/bin/zsh", "/bin/sh");
    }

    /** Upstream {@code select(file, options, opts, bin)}; {@code compatibleOnly} is upstream {@code opts.compatible}. */
    private static String select(String file, Options options, boolean compatibleOnly, String bin) {
        if (file != null && !file.isEmpty() && (!compatibleOnly || compatible(file))) {
            String shell = executable(file, options, bin);
            if (shell != null) return shell;
        }
        if (WINDOWS) return win(options, bin).get(0);
        return fallback(bin);
    }

    /** Upstream {@code gitbash(options, bin)}: the Git Bash of the Git on PATH; null off Windows. */
    public static String gitbash(Options options, String bin) {
        if (!WINDOWS) return null;
        if (options != null && options.gitbash() != null) return options.gitbash();
        String git = findExecutable("git", bin);
        if (git == null) return null;
        String file = Paths.get(git).resolve("..").resolve("..").resolve("bin").resolve("bash.exe").normalize().toString();
        Stat s = stat(file);
        return s != null && s.size() > 0 ? file : null;
    }

    private static String fallback(String bin) {
        if (isDarwin()) return "/bin/zsh";
        String bash = findExecutable("bash", bin);
        if (bash != null) return bash;
        return "/bin/sh";
    }

    private static boolean isDarwin() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("mac");
    }

    /** Upstream {@code name(file)}: a Windows-style path or {@code .exe} names the shell as Windows does. */
    public static String name(String file) {
        if (WINDOWS || NAME_WIN_RE.matcher(file).find()) {
            String p = windowsPath(file);
            int slash = Math.max(p.lastIndexOf('\\'), p.lastIndexOf('/'));
            String base = slash >= 0 ? p.substring(slash + 1) : p;
            int dot = base.lastIndexOf('.');
            String stem = dot > 0 ? base.substring(0, dot) : base;
            return stem.toLowerCase();
        }
        int slash = file.lastIndexOf('/');
        return (slash >= 0 ? file.substring(slash + 1) : file).toLowerCase();
    }

    /** Upstream {@code login(file)}: whether the shell is started as a login shell. */
    public static boolean login(String file) {
        Meta m = meta(file);
        return m != null && m.login();
    }

    /** Upstream {@code ps(file)}: whether the shell is PowerShell. */
    public static boolean ps(String file) {
        Meta m = meta(file);
        return m != null && m.ps();
    }

    private static Item info(String file, Options options, String bin) {
        String item = full(file, options, bin);
        String n = name(item);
        return new Item(item, executable(n, options, bin) != null ? n : item, compatible(item));
    }

    /** Upstream {@code args(file, command)}: the arguments that run {@code command} in the shell. */
    public static List<String> args(String file, String command) {
        String n = name(file);
        if (n.equals("cmd")) return List.of("/c", command);
        if (ps(file)) return List.of("-NoLogo", "-NoProfile", "-NonInteractive", "-Command", command);
        // zsh aborts the whole line on an unmatched glob; pass it through literally as bash does.
        if (n.equals("zsh")) return List.of("+o", "nomatch", "-c", command);
        return List.of("-c", command);
    }

    /** Upstream {@code environment(bin, filter)}: the shell from SHELL, resolved afresh each time. */
    public static String environment(String bin, boolean compatibleOnly) {
        return select(envShell.get(), null, compatibleOnly, bin);
    }

    public static String environment(String bin) {
        return environment(bin, false);
    }

    public static String environment() {
        return environment(null, false);
    }

    private static String defaultConfigured;
    private static String defaultConfiguredBin;
    private static boolean hasConfigured;
    private static String defaultCompatible;
    private static String defaultCompatibleBin;
    private static boolean hasCompatible;

    /** Upstream {@code resolve.reset()}: drops the cached defaults. */
    public static synchronized void reset() {
        hasConfigured = false;
        hasCompatible = false;
        defaultConfigured = null;
        defaultCompatible = null;
    }

    /** Upstream {@code resolve(input, configShell?, options?, bin?)}. */
    public static synchronized String resolve(ResolveInput input, String configShell, Options options, String bin) {
        boolean compat = "compat".equals(input.priority());
        if (configShell != null && !configShell.isEmpty()) return select(configShell, options, compat, bin);
        if (options != null && options.gitbash() != null) return select(envShell.get(), options, compat, bin);
        if (compat ? hasCompatible && Objects.equals(defaultCompatibleBin, bin)
                   : hasConfigured && Objects.equals(defaultConfiguredBin, bin))
            return compat ? defaultCompatible : defaultConfigured;
        String value = environment(bin, compat);
        if (compat) {
            defaultCompatible = value;
            defaultCompatibleBin = bin;
            hasCompatible = true;
        } else {
            defaultConfigured = value;
            defaultConfiguredBin = bin;
            hasConfigured = true;
        }
        return value;
    }

    /** Upstream {@code resolve(input)} with no configured shell, options or bin. */
    public static String resolve(ResolveInput input) {
        return resolve(input, null, null, null);
    }

    /** Upstream {@code resolve(input, configShell)}. */
    public static String resolve(ResolveInput input, String configShell) {
        return resolve(input, configShell, null, null);
    }

    /** Upstream {@code list(options, bin)}: the shells available on this machine that exist and are executable. */
    public static List<Item> list(Options options, String bin) {
        List<String> shells = WINDOWS ? win(options, bin) : unix();
        List<Item> out = new ArrayList<>();
        for (String shell : shells) {
            if (executable(shell, options, bin) != null) out.add(info(shell, options, bin));
        }
        return out;
    }
}
