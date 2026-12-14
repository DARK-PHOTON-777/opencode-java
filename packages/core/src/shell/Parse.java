package opencode.core.shell;

import effect4j.Effect;
import effect4j.Tagged;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import opencode.core.util.Wildcard;

/**
 * Port of shell/parse.ts ({@code export * as ShellParse}). Turns a command into the permission resources it asks for:
 * the commands it runs (with the prefix each approval would save) and the directories its arguments name.
 *
 * <p>Differences (see port/status/m13-shell.md): {@code path.posix}/{@code path.win32} are a boolean
 * {@code windows} rule set; upstream {@code path.PlatformPath} is replaced by {@link Rules}. The home directory of a
 * non-local environment (upstream {@code home: null}) is {@link Options#remote()}.
 */
public final class Parse {
    private Parse() {}

    private static final Set<String> CWD = Set.of("cd", "chdir", "popd", "pushd", "push-location", "set-location");
    private static final Pattern POWERSHELL_LITERAL_FLAG_RE = Pattern.compile(
            "^-(?:lp|l(?:i(?:t(?:e(?:r(?:a(?:l(?:p(?:a(?:t(?:h)?)?)?)?)?)?)?)?)?)?|psp(?:a(?:t(?:h)?)?)?):?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern POWERSHELL_STACK_FLAG_RE = Pattern.compile(
            "^-(?:stack(?:name|nam|na|n)?|st):?$", Pattern.CASE_INSENSITIVE);

    /** Upstream {@code Part}: a token of a command, with the raw source text it came from. */
    private record Part(String type, String text, String raw, boolean unquotedTilde) {}

    /** Upstream {@code Result}: the permission resources a command needs. */
    public record Result(List<Command> commands, List<String> directories) {}

    /** Upstream {@code commands[i]}: a resource to approve and the pattern an "always" approval would save. */
    public record Command(String resource, String save) {}

    /** Upstream {@code OpaqueError}: the scanner cannot analyze the command. */
    public record OpaqueError(String reason) implements Tagged {
        @Override
        public String _tag() {
            return "ShellParse.OpaqueError";
        }

        public String message() {
            return "Portable shell scanner cannot analyze command: " + reason;
        }
    }

    /**
     * Upstream {@code options}: {@code home} is the server's home (null picks the JVM's {@code user.home}); {@code remote}
     * is upstream {@code home: null} (a non-local environment, where {@code ~} is left for locating). {@code windows}
     * is upstream {@code path} (path.win32 when true; the platform's path module when null).
     */
    public record Options(String home, boolean remote, Boolean windows) {
        public Options() {
            this(null, false, null);
        }
    }

    /** The path rules an upstream {@code PlatformPath} provides here: join, dirname, and the platform flag. */
    private record Rules(boolean windows) {
        String join(String... parts) {
            StringBuilder sb = new StringBuilder();
            String sep = windows ? "\\" : "/";
            for (String p : parts) {
                if (p.isEmpty()) continue;
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '/' && sb.charAt(sb.length() - 1) != '\\') sb.append(sep);
                sb.append(p);
            }
            return normalize(sb.length() == 0 ? "." : sb.toString(), windows);
        }

        String dirname(String p) {
            int i = Math.max(p.lastIndexOf('/'), windows ? p.lastIndexOf('\\') : -1);
            if (i < 0) return ".";
            if (i == 0) return p.substring(0, 1);
            return p.substring(0, i);
        }
    }

    /** Node's path.normalize for the two separator styles (collapses ".", "..", and doubled separators). */
    static String normalize(String p, boolean windows) {
        String root = "";
        String rest = p;
        if (windows) {
            Matcher m = Pattern.compile("^([A-Za-z]:)?[\\\\/]?").matcher(p);
            if (m.find() && m.end() > 0) {
                root = m.group().replace('/', '\\');
                rest = p.substring(m.end());
            }
        } else if (p.startsWith("/")) {
            root = "/";
            rest = p.substring(1);
        }
        List<String> out = new ArrayList<>();
        for (String seg : rest.split(windows ? "[\\\\/]" : "/", -1)) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) {
                if (!out.isEmpty() && !out.get(out.size() - 1).equals("..")) out.remove(out.size() - 1);
                else if (root.isEmpty()) out.add("..");
                continue;
            }
            out.add(seg);
        }
        String sep = windows ? "\\" : "/";
        String body = String.join(sep, out);
        String result = root + body;
        return result.isEmpty() ? "." : result;
    }

    private static final Set<String> TWO_WORD = Set.of(
            "bazel", "brew", "bun", "cargo", "cdk", "cf", "cmake", "composer", "consul", "crictl", "deno", "docker",
            "eksctl", "firebase", "flyctl", "git", "go", "gradle", "helm", "heroku", "hugo", "ip", "kind", "kubectl",
            "kustomize", "make", "mc", "minikube", "mongosh", "mysql", "mvn", "ng", "npm", "npx", "nvm", "nx",
            "openssl", "pip", "pipenv", "pnpm", "poetry", "podman", "psql", "pulumi", "python", "pyenv", "rake",
            "rbenv", "redis-cli", "rustup", "serverless", "skaffold", "sls", "sst", "swift", "systemctl", "terraform",
            "tmux", "turbo", "ufw", "vault", "vercel", "volta", "wp", "yarn");
    private static final Set<String> THREE_WORD = Set.of("aws", "az", "doctl", "gcloud", "gh", "sfdx");
    private static final Set<String> THREE_PAIR = Set.of(
            "bun run", "bun x", "cargo add", "cargo run", "consul kv", "deno task", "docker builder", "docker compose",
            "docker container", "docker image", "docker network", "docker volume", "eksctl create", "git config",
            "git remote", "git stash", "ip addr", "ip link", "ip netns", "ip route", "kind create", "kubectl kustomize",
            "kubectl rollout", "mc admin", "npm exec", "npm init", "npm run", "npm view", "openssl req", "openssl x509",
            "pnpm dlx", "pnpm exec", "pnpm run", "podman container", "podman image", "pulumi stack",
            "terraform workspace", "vault auth", "vault kv", "yarn dlx", "yarn run");

    /** JavaScript's {@code /\s/} character class. */
    private static final Pattern JS_SPACE = Pattern.compile(
            "[\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]");

    private static final Pattern FOREACH_RE = Pattern.compile("(?i)^foreach(?:-|$)");
    private static final Pattern DOLLAR_SPECIAL_RE = Pattern.compile("[A-Za-z_0-9@*#?$!({\\[-]");

    /** Node's {@code slice(start, end)} for a non-negative start and a possibly negative end. */
    static String jsSlice(String s, int from, int to) {
        int len = s.length();
        int end = to < 0 ? Math.max(0, len + to) : Math.min(to, len);
        int start = Math.min(from, len);
        return start >= end ? "" : s.substring(start, end);
    }

    private static boolean test(Pattern p, String s) {
        return s != null && p.matcher(s).find();
    }

    private static char at(String s, int i) {
        return i >= 0 && i < s.length() ? s.charAt(i) : '\0';
    }

    private static boolean hasAt(String s, int i) {
        return i >= 0 && i < s.length();
    }

    /** Upstream {@code scan(command, shell, cwd, options)}: the resources, or an {@link OpaqueError}. */
    public static Effect<Result, OpaqueError> scan(String command, String shell, String cwd, Options options) {
        return Effect.<Outcome, OpaqueError>sync(() -> scanSync(command, shell, cwd, options == null ? new Options() : options))
                .flatMap(r -> r.error != null ? Effect.<Result, OpaqueError>fail(r.error)
                        : Effect.<Result, OpaqueError>succeed(r.value));
    }

    /** Synchronous outcome holder: exactly one of {@code value} and {@code error} is set. */
    private static final class Outcome {
        final Result value;
        final OpaqueError error;

        Outcome(Result value, OpaqueError error) {
            this.value = value;
            this.error = error;
        }
    }

    private static Outcome scanSync(String command, String shell, String cwd, Options options) {
        Rules rules = new Rules(options.windows() != null ? options.windows() : isWindowsPlatform());
        String home = options.remote() ? null : (options.home() != null ? options.home() : System.getProperty("user.home"));
        boolean powershell = ShellSelectBridge.ps(shell);
        String shellName = ShellSelectBridge.name(shell);
        Scan.Result scanned = powershell
                ? Scan.scanPowerShell(command)
                : Scan.scan(command, shellName.equals("bash") || shellName.equals("zsh") ? shellName : "posix");
        if (scanned instanceof Scan.Opaque o) return new Outcome(null, new OpaqueError(o.reason()));
        List<Command> commands = new ArrayList<>();
        List<String> directories = new ArrayList<>();
        for (Scan.Command item : ((Scan.Scanned) scanned).commands()) {
            // Declarations are skipped as standalone permission resources, while nested substitutions remain.
            if (item.declaration) continue;
            if (item.redirectPrefixEnd != null) {
                String head = item.resource.substring(0, item.redirectPrefixEnd);
                char next = at(item.resource, item.redirectPrefixEnd);
                String separator = next == '\t' || next == '\n' ? String.valueOf(next) : " ";
                commands.add(new Command(item.resource, head + separator + "*"));
                continue;
            }
            List<String> words = item.redirectWordCount == null
                    ? item.rawWords
                    : item.rawWords.subList(0, Math.min(item.redirectWordCount, item.rawWords.size()));
            // Bare statement-head foreach blocks act as PowerShell control flow rather than cmdlet invocations.
            if (powershell && item.statementHead && FOREACH_RE.matcher(words.isEmpty() ? "" : words.get(0)).find()
                    && words.size() > 1 && words.subList(1, words.size()).stream().allMatch(w -> w.startsWith("{")))
                continue;
            List<Part> parts = new ArrayList<>();
            if (powershell) {
                for (int index = 0; index < words.size(); index++) {
                    String raw = words.get(index);
                    String text = !raw.contains("`$") && Pattern.compile("['\"`]").matcher(raw).find()
                            ? (index < item.words.size() ? item.words.get(index) : raw)
                            : raw.replace("`$", "\0");
                    if (!Pattern.compile("^-[A-Za-z_?][\\w?-]*(?::|$)").matcher(raw).find()) {
                        parts.add(new Part("word", text, raw, false));
                        continue;
                    }
                    int colon = text.indexOf(':');
                    if (colon >= 0) {
                        int rawColon = raw.indexOf(':');
                        if (colon + 1 < text.length()) {
                            parts.add(new Part("command_parameter", text.substring(0, colon), jsSlice(raw, 0, rawColon), false));
                            parts.add(new Part("word", text.substring(colon + 1),
                                    rawColon >= 0 ? raw.substring(rawColon + 1) : raw, false));
                        } else {
                            parts.add(new Part("command_parameter", text.substring(0, colon), raw, false));
                        }
                    } else {
                        parts.add(new Part("command_parameter", text, raw, false));
                    }
                }
            } else {
                for (int index = 0; index < item.rawWords.size(); index++) {
                    String raw = item.rawWords.get(index);
                    String word = index < item.words.size() ? item.words.get(index) : raw;
                    parts.add(new Part("word", isStaticBashWord(raw) ? word.replace("$", "\0") : "$", raw,
                            raw.startsWith("~")));
                }
            }
            Unwrapped directoryCommand = unwrapDirectoryCommand(powershell ? words : item.rawWords, parts, powershell);
            if (directoryCommand != null) {
                DirectoryArgs resolved = directoryArgs(directoryCommand.parts, powershell, cwd, shell, home, rules);
                directories.addAll(resolved.directories);
                if (directoryCommand.same && resolved.complete) continue;
            }
            List<String> selected = prefix(words);
            String conventional = String.join(" ", selected) + " *";
            Integer end = item.wordEnds == null || selected.size() - 1 >= item.wordEnds.size() || selected.size() - 1 < 0
                    ? null
                    : item.wordEnds.get(selected.size() - 1);
            // Keep existing grants stable unless normalized spacing loses the original source boundary.
            String save;
            if (!powershell || end == null || Wildcard.match(item.resource, conventional)) {
                save = conventional;
            } else if (at(item.resource, end) == '(' && hasAt(item.resource, end)) {
                save = item.resource.substring(0, end) + "(*";
            } else {
                int boundary = end;
                for (int value : item.wordEnds) {
                    if (value >= end && (value >= item.resource.length()
                            || JS_SPACE.matcher(String.valueOf(item.resource.charAt(value))).find())) {
                        boundary = value;
                        break;
                    }
                }
                String separator = separatorAt(item.resource, boundary);
                save = item.resource.substring(0, boundary) + (separator != null ? separator : " ") + "*";
            }
            commands.add(new Command(item.resource, save));
        }
        return new Outcome(new Result(commands, directories), null);
    }

    /** Upstream {@code /^\s+(?:`(?:\r\n|\r|\n)\s*)?/.exec(resource.slice(boundary))?.[0]}. */
    private static String separatorAt(String resource, int boundary) {
        String rest = boundary <= resource.length() ? resource.substring(boundary) : "";
        Matcher m = Pattern.compile("^[\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+"
                + "(?:`(?:\\r\\n|\\r|\\n)[\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]*)?").matcher(rest);
        return m.find() ? m.group() : null;
    }

    private static boolean isWindowsPlatform() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    private record Unwrapped(List<Part> parts, boolean same) {}

    private static Unwrapped unwrapDirectoryCommand(List<String> rawWords, List<Part> parts, boolean powershell) {
        String head = rawWords.isEmpty() ? null : (powershell ? rawWords.get(0).toLowerCase() : rawWords.get(0));
        if (CWD.contains(head == null ? "" : head)) return new Unwrapped(parts, true);
        if (powershell) return null;
        int index = 0;
        while (index < rawWords.size() && (rawWords.get(index).equals("builtin") || rawWords.get(index).equals("command"))) {
            String wrapper = rawWords.get(index);
            index++;
            while (index < rawWords.size() && rawWords.get(index).startsWith("-")) {
                String flag = rawWords.get(index);
                index++;
                if (flag.equals("--")) break;
                if (wrapper.equals("command") && Pattern.compile("^-[p]*[vV]").matcher(flag).find()) return null;
            }
        }
        String next = index < rawWords.size() ? rawWords.get(index) : null;
        return index > 0 && CWD.contains(next == null ? "" : next) ? new Unwrapped(parts.subList(index, parts.size()), false) : null;
    }

    /** Upstream {@code isStaticBashWord}: whether a bash word is a fixed string once expanded. */
    static boolean isStaticBashWord(String raw) {
        BashWord w = new BashWord();
        Character quote = null;
        for (int index = 0; index < raw.length(); index++) {
            char c = raw.charAt(index);
            char next = at(raw, index + 1);
            String nextStr = hasAt(raw, index + 1) ? String.valueOf(next) : "";
            if (quote != null && quote == '\'') {
                if (c == '\'') {
                    quote = null;
                    continue;
                }
                if (!w.recordChar(c, false)) return false;
                continue;
            }
            if (quote != null && quote == '$') { // $'...'
                if (c == '\\') {
                    w.hasAnsiEscape = true;
                    if (w.hasUnquotedGlob) return false;
                    index++;
                    continue;
                }
                if (c == '\'') {
                    quote = null;
                    continue;
                }
                if (!w.recordChar(c, false)) return false;
                continue;
            }
            if (quote != null && quote == '"') {
                if (c == '\\' && "$`\"\\\n".indexOf(next) >= 0 && hasAt(raw, index + 1)) {
                    index++;
                    if (next != '\n' && !w.recordChar(next, false)) return false;
                    continue;
                }
                if (c == '"') {
                    quote = null;
                    continue;
                }
                if (c == '`' || (c == '$' && (test(DOLLAR_SPECIAL_RE, nextStr)
                        || raw.startsWith("\\\n", index + 1))))
                    return false;
                if (!w.recordChar(c, false)) return false;
                continue;
            }
            if (c == '\\') {
                index++;
                if (next != '\n' && hasAt(raw, index) && !w.recordChar(next, false)) return false;
                continue;
            }
            if (c == '\'') {
                quote = '\'';
                continue;
            }
            if (c == '"') {
                quote = '"';
                continue;
            }
            if (c == '$' && next == '\'' && hasAt(raw, index + 1)) {
                quote = '$';
                index++;
                continue;
            }
            if (c == '$' && next == '"' && hasAt(raw, index + 1)) {
                quote = '"';
                index++;
                continue;
            }
            if (c == '`' || ((c == '<' || c == '>' || c == '=') && next == '(' && hasAt(raw, index + 1))
                    || (c == '$' && (test(DOLLAR_SPECIAL_RE, nextStr)
                    || raw.startsWith("\\\n", index + 1)))) {
                return false;
            }
            if (c == '{') {
                w.braces.add(false);
                if (!w.recordChar(c, false)) return false;
                continue;
            }
            if (!w.braces.isEmpty() && (c == ',' || (c == '.' && next == '.' && hasAt(raw, index + 1)))) {
                w.braces.set(w.braces.size() - 1, true);
            }
            if (c == '}' && !w.braces.isEmpty()) {
                if (w.braces.remove(w.braces.size() - 1)) return false;
                if (!w.recordChar(c, false)) return false;
                continue;
            }
            boolean glob = c == '*' || c == '?' || c == '[';
            if (!w.recordChar(c, glob)) return false;
        }
        return quote == null;
    }

    /** The mutable state of upstream {@code isStaticBashWord}'s closures. */
    private static final class BashWord {
        boolean segmentStarted;
        boolean segmentLeadingDot;
        boolean segmentGlob;
        boolean hasAnsiEscape;
        boolean hasUnquotedGlob;
        final List<Boolean> braces = new ArrayList<>();

        boolean recordChar(char c, boolean unquotedGlob) {
            if (unquotedGlob) hasUnquotedGlob = true;
            if (hasAnsiEscape && hasUnquotedGlob) return false;
            if (c == '/') {
                segmentStarted = false;
                segmentLeadingDot = false;
                segmentGlob = false;
                return true;
            }
            if (!segmentStarted) {
                segmentStarted = true;
                segmentLeadingDot = c == '.';
            }
            if (unquotedGlob) segmentGlob = true;
            return !(segmentLeadingDot && segmentGlob);
        }
    }

    /** Upstream {@code hasPowerShellDotWildcard}. */
    static boolean hasPowerShellDotWildcard(String raw) {
        Character quote = null;
        PsWord w = new PsWord();
        for (int index = 0; index < raw.length(); index++) {
            char c = raw.charAt(index);
            char next = at(raw, index + 1);
            boolean hasNext = hasAt(raw, index + 1);
            if (quote != null && quote == '\'') {
                if (c == '\'' && hasNext && next == '\'') {
                    index++;
                    if (w.recordChar('\'', false)) return true;
                    continue;
                }
                if (c == '\'') {
                    quote = null;
                    continue;
                }
                if (w.recordChar(c, false)) return true;
                continue;
            }
            if (quote != null && quote == '"') {
                if (c == '`') {
                    w.hasQuoteEscape = true;
                    if (w.hasUnquotedGlob) return true;
                    index++;
                    continue;
                }
                if (c == '"' && hasNext && next == '"') {
                    index++;
                    if (w.recordChar('"', false)) return true;
                    continue;
                }
                if (c == '"') {
                    quote = null;
                    continue;
                }
                if (w.recordChar(c, false)) return true;
                continue;
            }
            if (c == '`') {
                index++;
                if (w.recordChar(next, false)) return true;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            boolean glob = c == '*' || c == '?' || c == '[';
            if (w.recordChar(c, glob)) return true;
        }
        return false;
    }

    private static final class PsWord {
        boolean segmentStarted;
        boolean segmentLeadingDot;
        boolean segmentGlob;
        boolean hasQuoteEscape;
        boolean hasUnquotedGlob;

        boolean recordChar(char c, boolean unquotedGlob) {
            if (unquotedGlob) hasUnquotedGlob = true;
            if (hasQuoteEscape && hasUnquotedGlob) return true;
            if (c == '/' || c == '\\') {
                segmentStarted = false;
                segmentLeadingDot = false;
                segmentGlob = false;
                return false;
            }
            if (!segmentStarted) {
                segmentStarted = true;
                segmentLeadingDot = c == '.';
            }
            if (unquotedGlob) segmentGlob = true;
            return segmentLeadingDot && segmentGlob;
        }
    }

    private record DirectoryArgs(List<String> directories, boolean complete) {}

    private static DirectoryArgs directoryArgs(List<Part> command, boolean powershell, String cwd, String shell,
            String home, Rules rules) {
        String head = command.isEmpty() ? "" : command.get(0).text().toLowerCase();
        if (head.equals("popd") || head.equals("pop-location")) return new DirectoryArgs(List.of(), false);

        if (!powershell) {
            boolean endOfOptions = false;
            List<Part> operands = new ArrayList<>();
            for (Part part : command.subList(1, command.size())) {
                if (endOfOptions) {
                    operands.add(part);
                    continue;
                }
                if (part.text().equals("--")) {
                    endOfOptions = true;
                    continue;
                }
                if (part.text().equals("-")) {
                    operands.add(part);
                    continue;
                }
                if (!part.text().startsWith("-")) operands.add(part);
            }
            if (operands.isEmpty()) return new DirectoryArgs(List.of(), false);
            List<String> directories = new ArrayList<>();
            for (Part part : operands) {
                if (part.text().equals("-")) continue;
                String d = directoryArgument(part.text(), false, cwd, shell, part.unquotedTilde(), home, rules);
                if (d != null) directories.add(d);
            }
            return new DirectoryArgs(directories, directories.size() == operands.size());
        }

        List<String> directories = new ArrayList<>();
        boolean pathFlag = false;
        boolean literalFlag = false;
        boolean endOfParameters = false;
        boolean sawOperand = false;
        boolean complete = true;
        for (Part part : command.subList(1, command.size())) {
            if (!endOfParameters && part.text().equals("--")) {
                endOfParameters = true;
                continue;
            }
            if (pathFlag) {
                sawOperand = true;
                String value = !literalFlag && (hasPowerShellDotWildcard(part.raw()) || part.text().equals("-")
                        || part.text().equals("+"))
                        ? null
                        : directoryArgument(part.text(), true, cwd, shell, false, home, rules);
                if (value != null) directories.add(value);
                if (value == null) complete = false;
                pathFlag = false;
                literalFlag = false;
                continue;
            }
            if (!endOfParameters && part.type().equals("command_parameter")) {
                if (POWERSHELL_STACK_FLAG_RE.matcher(part.text()).find()) {
                    complete = false;
                    return new DirectoryArgs(directories, complete);
                }
                literalFlag = POWERSHELL_LITERAL_FLAG_RE.matcher(part.text()).find();
                pathFlag = literalFlag || Pattern.compile("^-p(?:ath|at|a)?:?$", Pattern.CASE_INSENSITIVE)
                        .matcher(part.text()).find();
                continue;
            }
            sawOperand = true;
            String value = hasPowerShellDotWildcard(part.raw()) || (!endOfParameters
                    && (part.raw().equals("-") || part.raw().equals("+")))
                    ? null
                    : directoryArgument(part.text(), true, cwd, shell, false, home, rules);
            if (value != null) directories.add(value);
            if (value == null) complete = false;
        }
        return new DirectoryArgs(directories, sawOperand && complete);
    }

    private static String directoryArgument(String value, boolean powershell, String cwd, String shell,
            boolean unquotedTilde, String home, Rules rules) {
        if (!powershell) return expandKnownDirectory(value, false, cwd, unquotedTilde, home, rules);
        char quote = value.isEmpty() ? '\0' : value.charAt(0);
        String text = (quote == '"' || quote == '\'') && value.charAt(value.length() - 1) == quote
                ? jsSlice(value, 1, -1)
                : value;

        // PowerShell exposes environment variables through $env:NAME and provides these automatic directory variables.
        // Expand only values we can determine without executing code: on a non-local environment, whose variables this
        // server does not know, only $PWD. What is left unexpanded keeps its `$` and stays unresolved.
        if (home == null) {
            String replaced = text.replaceAll("(?i)\\$(?:\\{PWD\\}|PWD(?=$|[\\\\/]))", Matcher.quoteReplacement(cwd));
            return expandKnownDirectory(replaced, true, cwd, false, home, rules);
        }
        String s = replaceAllFn(text, Pattern.compile("(?i)\\$\\{env:([^}]+)\\}"),
                m -> orEmpty(environment(m.group(1))));
        s = replaceAllFn(s, Pattern.compile("(?i)\\$env:([A-Za-z_][A-Za-z0-9_]*)"),
                m -> orEmpty(environment(m.group(1))));
        s = replaceAllFn(s, Pattern.compile("(?i)\\$(?:\\{(HOME|PWD|PSHOME)\\}|(HOME|PWD|PSHOME)(?=$|[\\\\/]))"), m -> {
            String key = (m.group(1) != null ? m.group(1) : m.group(2)).toUpperCase();
            if (key.equals("HOME")) return home;
            if (key.equals("PWD")) return cwd;
            return rules.dirname(shell);
        });
        return expandKnownDirectory(s, true, cwd, false, home, rules);
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String replaceAllFn(String s, Pattern p, java.util.function.Function<Matcher, String> fn) {
        Matcher m = p.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(fn.apply(m)));
        m.appendTail(sb);
        return sb.toString();
    }

    private static String expandKnownDirectory(String value, boolean powershell, String cwd, boolean unquotedTilde,
            String home, Rules rules) {
        // Unknown shell expressions cannot be resolved safely during permission analysis.
        if (value.contains("$") || value.contains("`") || (powershell && value.startsWith("("))) return null;
        String resolved = value.replace("\0", "$");
        boolean windows = rules.windows();
        if (resolved.startsWith("~")) {
            // A non-local environment's home is not this server's: leave `~` as written so locating resolves it there.
            // A quoted or escaped `~` is a directory of that name to `sh`, and `./` keeps locating from reading it as a
            // home. PowerShell words carry no such flag and stay as written.
            if (home == null) return unquotedTilde || powershell ? resolved : "./" + resolved;
            if (resolved.equals("~")) return home;
            if (resolved.startsWith("~/") || (windows && resolved.startsWith("~\\")))
                return rules.join(home, resolved.substring(2));
        }
        if (unquotedTilde && !windows) {
            if (resolved.equals("~+")) return cwd;
            if (resolved.startsWith("~+/")) return rules.join(cwd, resolved.substring(3));
            if (Pattern.compile("^~(?:[-+](?:\\d+)?|\\d+)(?=$|/)").matcher(resolved).find()) return null;
            Matcher userMatch = Pattern.compile("^~([A-Za-z_][A-Za-z0-9._-]*)(?=$|/)").matcher(resolved);
            if (userMatch.find()) {
                String user = userMatch.group(1);
                String userHome = resolveUserHome(user);
                if (userHome == null) return null;
                return rules.join(userHome, resolved.substring(user.length() + 1));
            }
        }
        return resolved;
    }

    private static Map<String, String> cachedPasswdHomes;

    private static synchronized Map<String, String> passwdHomes() {
        if (cachedPasswdHomes != null) return cachedPasswdHomes;
        Map<String, String> homes = new java.util.HashMap<>();
        try {
            for (String line : Files.readString(Paths.get("/etc/passwd"), StandardCharsets.UTF_8).split("\n")) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] fields = line.split(":", -1);
                String name = fields.length > 0 ? fields[0] : "";
                String h = fields.length > 5 ? fields[5] : "";
                if (!name.isEmpty() && !h.isEmpty()) homes.put(name, h);
            }
        } catch (IOException | RuntimeException e) {
            // Unreadable /etc/passwd: no entries, as the upstream catch-all yields.
        }
        cachedPasswdHomes = homes;
        return homes;
    }

    private static String resolveUserHome(String user) {
        String current = System.getProperty("user.name");
        String currentHome = System.getProperty("user.home");
        if (user.equals(current) && currentHome != null && !currentHome.isEmpty()) return currentHome;
        String fromPasswd = passwdHomes().get(user);
        if (fromPasswd != null) return fromPasswd;
        if (System.getProperty("os.name", "").toLowerCase().startsWith("mac")) {
            String candidate = "/Users/" + user;
            if (Files.isDirectory(Paths.get(candidate))) return candidate;
        }
        return null;
    }

    private static String environment(String key) {
        if (!isWindowsPlatform()) return System.getenv(key);
        for (Map.Entry<String, String> e : System.getenv().entrySet()) {
            if (e.getKey().equalsIgnoreCase(key)) return e.getValue();
        }
        return null;
    }

    /** Upstream {@code prefix(tokens)}: the words an approval names (one word, or more for the programs above). */
    static List<String> prefix(List<String> tokens) {
        String head = tokens.isEmpty() ? "" : tokens.get(0);
        if (tokens.size() > 1 && THREE_PAIR.contains(head + " " + tokens.get(1))) return tokens.subList(0, Math.min(3, tokens.size()));
        if (THREE_WORD.contains(head)) return tokens.subList(0, Math.min(3, tokens.size()));
        return TWO_WORD.contains(head) ? tokens.subList(0, Math.min(2, tokens.size()))
                : tokens.subList(0, Math.min(1, tokens.size()));
    }

    /** Bridge to {@link Select}, kept private so the scanner entry point reads as upstream does. */
    private static final class ShellSelectBridge {
        static boolean ps(String shell) {
            return Select.ps(shell);
        }

        static String name(String shell) {
            return Select.name(shell);
        }
    }
}
