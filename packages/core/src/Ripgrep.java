package opencode.core;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import opencode.core.environment.Files;
import opencode.core.environment.Files.Files_;
import opencode.schema.Environment.DirEntry;
import opencode.schema.Filesystem;
import opencode.util.TextBoundary;

/**
 * Port of core/src/ripgrep.ts (namespace {@code Ripgrep}). Upstream runs a ripgrep binary through the environment's
 * process spawner and decodes its output. This port has no binary: {@link Live} walks the environment's files backend
 * in process and searches with {@link Pattern}, while keeping the observable behaviour of the rg invocations the
 * upstream builds: {@code --files} with glob overrides, {@code --json} matches, hidden-file filtering, ignore files,
 * limits, and the same error messages and preview rules.
 *
 * <p>Process-only pieces are not ported: the binary lookup ({@code RipgrepBinary}), the spawner, the abort signal and
 * the {@code node} layer. {@code Filesystem.Entry}/{@code Match} are the schema package's records.
 *
 * <p>Differences from rg are listed in {@code port/status/m13-search.md}.
 */
public final class Ripgrep {
    private Ripgrep() {}

    /** Upstream {@code MAX_SUBMATCHES}. */
    public static final int MAX_SUBMATCHES = 100;
    /** Upstream {@code MAX_LINE_CHARS}. */
    public static final int MAX_LINE_CHARS = 2_000;

    /** Upstream {@code Ripgrep.Error}. */
    public record Error(String message, Object cause) implements Tagged {
        @Override
        public String _tag() {
            return "Ripgrep.Error";
        }
    }

    /**
     * Upstream {@code InvalidGlobError extends Error}. A subclass keeps the parent's tag, so this carries
     * {@code "Ripgrep.Error"} too; callers match it by type. {@code message} is the text after {@code error parsing glob }.
     */
    public record InvalidGlobError(String message) implements Tagged {
        @Override
        public String _tag() {
            return "Ripgrep.Error";
        }
    }

    /** Upstream {@code Ripgrep.InvalidPatternError}. */
    public record InvalidPatternError(String pattern, String message) implements Tagged {
        @Override
        public String _tag() {
            return "Ripgrep.InvalidPatternError";
        }
    }

    /** Upstream {@code FindInput}. {@code exclude} entries are glob bodies without the leading {@code !}. */
    public record FindInput(FileAccess.Environment environment, String cwd, String pattern, long limit,
            List<String> exclude, Boolean hidden, Boolean follow, Function<Filesystem.Entry, Effect<Void, Object>> onEntry) {}

    /** Upstream {@code GlobInput}. */
    public record GlobInput(FileAccess.Environment environment, String cwd, String pattern, long limit, Boolean hidden,
            Boolean follow) {}

    /** Upstream {@code GrepInput}. {@code file} is the explicit file to search, or null to search {@code cwd}. */
    public record GrepInput(FileAccess.Environment environment, String cwd, String pattern, String file, String include,
            Boolean literal, Boolean caseSensitive, long limit) {}

    /** Upstream {@code Interface}. Each call returns at most {@code limit} rows. */
    public interface Service {
        Effect<List<Filesystem.Entry>, Object> find(FindInput input);

        Effect<List<Filesystem.Entry>, Object> glob(GlobInput input);

        Effect<List<Filesystem.Match>, Object> grep(GrepInput input);
    }

    /** Glob syntax failure, internal: turned into {@link InvalidGlobError} for CLI globs and skipped for ignore files. */
    static final class GlobSyntaxException extends RuntimeException {
        GlobSyntaxException(String reason) {
            super(reason, null, false, false);
        }
    }

    /** One compiled glob: a regex over the path relative to the root, and whether it is a negation. */
    record OverrideGlob(Pattern regex, boolean negative) {}

    /** One ignore rule read from an ignore file whose directory is {@code base}. */
    record Rule(String base, Pattern regex, boolean negated, boolean dirOnly) {}

    /** A file the walk found: its path relative to the search root and its absolute path. */
    record Found(String rel, String abs) {}

    /** The pure-Java backend, running on the environment's files backend. */
    public static final class Live implements Service {
        @Override
        public Effect<List<Filesystem.Entry>, Object> find(FindInput input) {
            return Eff.gen(() -> {
                List<String> globs = new ArrayList<>();
                if (!"*".equals(input.pattern())) globs.add(input.pattern());
                for (String exclude : input.exclude() == null ? List.<String>of() : input.exclude()) {
                    globs.add("!" + exclude);
                }
                globs.add("!**/.git/**");
                List<Found> found = walk(input.environment().files(), input.cwd(), globs, isTrue(input.hidden()),
                        isTrue(input.follow()), input.limit());
                List<Filesystem.Entry> rows = entries(found, input.limit());
                if (input.onEntry() != null) {
                    for (int i = 0; i < rows.size() && i < input.limit(); i++) {
                        Eff.await(input.onEntry().apply(rows.get(i)));
                    }
                }
                return rows;
            });
        }

        @Override
        public Effect<List<Filesystem.Entry>, Object> glob(GlobInput input) {
            return Eff.gen(() -> {
                List<String> globs = new ArrayList<>();
                globs.add(input.pattern());
                if (!isTrue(input.hidden())) globs.add("!**/.*");
                globs.add("!**/.git/**");
                List<Found> found = walk(input.environment().files(), input.cwd(), globs, isTrue(input.hidden()),
                        isTrue(input.follow()), input.limit());
                return entries(found, input.limit());
            });
        }

        @Override
        public Effect<List<Filesystem.Match>, Object> grep(GrepInput input) {
            return Eff.gen(() -> {
                Pattern regex = compileRegex(input.pattern(), isTrue(input.literal()),
                        input.caseSensitive() == null || input.caseSensitive());
                List<Found> targets;
                if (input.file() != null) {
                    // An explicitly named path is searched whatever the ignore rules and hidden filter say.
                    targets = List.of(new Found(normalizePath(input.file()), join(input.cwd(), input.file())));
                } else {
                    List<String> globs = new ArrayList<>();
                    if (input.include() != null) globs.add(input.include());
                    globs.add("!**/.git/**");
                    targets = walk(input.environment().files(), input.cwd(), globs, true, false, Long.MAX_VALUE);
                }
                long limit = input.limit();
                List<Filesystem.Match> out = new ArrayList<>();
                for (Found target : targets) {
                    byte[] bytes = Eff.await(readOrNull(input.environment().files(), target.abs()));
                    if (bytes == null) continue;
                    searchFile(target.rel(), bytes, regex, limit, out);
                    if (out.size() > limit) break;
                }
                return out.size() > limit ? List.copyOf(out.subList(0, (int) limit)) : out;
            });
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Walk and ignore rules
    // ---------------------------------------------------------------------------------------------------------------

    private static boolean isTrue(Boolean value) {
        return Boolean.TRUE.equals(value);
    }

    private static List<Filesystem.Entry> entries(List<Found> found, long limit) {
        List<Filesystem.Entry> rows = new ArrayList<>();
        for (Found item : found) {
            if (rows.size() >= limit) break;
            rows.add(new Filesystem.Entry(item.rel(), "file"));
        }
        return rows;
    }

    /**
     * Runs {@code rg --files} style discovery: the globs are upstream's {@code --glob} arguments in order, {@code !}
     * marks a negation, and the result holds at most {@code limit + 1} files (the caller truncates to {@code limit}).
     */
    private static List<Found> walk(Files_ files, String cwd, List<String> globs, boolean hiddenAllowed, boolean follow,
            long limit) {
        List<OverrideGlob> overrides = new ArrayList<>();
        for (String glob : globs) {
            boolean negative = glob.startsWith("!");
            String body = negative ? glob.substring(1) : glob;
            Pattern regex;
            try {
                regex = compileGlob(body, !body.contains("/"));
            } catch (GlobSyntaxException error) {
                throw new Eff.Failed(new InvalidGlobError("'" + body + "': " + error.getMessage()));
            }
            overrides.add(new OverrideGlob(regex, negative));
        }
        boolean hasPositive = overrides.stream().anyMatch(o -> !o.negative());
        Walk walk = new Walk(files, stripTrailingSlash(cwd), overrides, hasPositive, !hiddenAllowed, follow, limit);
        walk.start();
        return walk.out;
    }

    private static String stripTrailingSlash(String path) {
        return path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    private static String join(String dir, String name) {
        return dir.endsWith("/") ? dir + name : dir + "/" + name;
    }

    private static String parentOf(String abs) {
        int slash = abs.lastIndexOf('/');
        return slash <= 0 ? "/" : abs.substring(0, slash);
    }

    private static final class Walk {
        final Files_ files;
        final String cwd;
        final List<OverrideGlob> overrides;
        final boolean hasPositive;
        final boolean skipHidden;
        final boolean follow;
        final long limit;
        final List<Found> out = new ArrayList<>();
        final Set<String> seenDirs = new HashSet<>();
        /** The nearest ancestor-or-self of cwd holding a {@code .git} entry, or null. */
        String gitRoot;

        Walk(Files_ files, String cwd, List<OverrideGlob> overrides, boolean hasPositive, boolean skipHidden,
                boolean follow, long limit) {
            this.files = files;
            this.cwd = cwd;
            this.overrides = overrides;
            this.hasPositive = hasPositive;
            this.skipHidden = skipHidden;
            this.follow = follow;
            this.limit = limit;
        }

        void start() {
            for (String dir = cwd; ; dir = parentOf(dir)) {
                if (Eff.await(Files.exists(files, join(dir, ".git")))) {
                    gitRoot = dir;
                    break;
                }
                if (dir.equals("/")) break;
            }
            // Ignore files of ancestors apply to everything below them: outermost first, so nearer files win.
            List<String> ancestors = new ArrayList<>();
            for (String dir = parentOf(cwd); ; dir = parentOf(dir)) {
                ancestors.add(dir);
                if (dir.equals("/")) break;
            }
            List<Rule> inherited = new ArrayList<>();
            for (int i = ancestors.size() - 1; i >= 0; i--) {
                String dir = ancestors.get(i);
                boolean gitIgnore = gitRoot != null && dir.length() >= gitRoot.length();
                inherited.addAll(readIgnoreRules(files, dir, gitIgnore));
            }
            visit(cwd, "", inherited);
        }

        boolean full() {
            return out.size() > limit;
        }

        void visit(String dir, String rel, List<Rule> inherited) {
            List<Rule> rules = new ArrayList<>(inherited);
            rules.addAll(readIgnoreRules(files, dir, gitRoot != null));
            List<DirEntry> entries = Eff.await(files.list(dir)
                    .catchAll(error -> Effect.<List<DirEntry>, Object>succeed(List.of())));
            List<DirEntry> sorted = new ArrayList<>(entries);
            sorted.sort(Comparator.comparing(DirEntry::name));
            for (DirEntry entry : sorted) {
                if (full()) return;
                String name = entry.name();
                String abs = join(dir, name);
                String childRel = rel.isEmpty() ? name : rel + "/" + name;
                boolean isDir;
                if ("symlink".equals(entry.type())) {
                    if (!follow) continue;
                    String followed = Eff.await(Files.typeFollowing(files, abs)
                            .catchAll(error -> Effect.<String, Object>succeed(null)));
                    if (followed == null) continue;
                    if ("directory".equals(followed)) isDir = true;
                    else if ("file".equals(followed)) isDir = false;
                    else continue;
                } else if ("directory".equals(entry.type())) {
                    isDir = true;
                } else if ("file".equals(entry.type())) {
                    isDir = false;
                } else {
                    continue;
                }
                if (!decide(childRel, name, abs, isDir, rules)) continue;
                if (isDir) {
                    if (follow && !markSeen(abs)) continue;
                    visit(abs, childRel, rules);
                } else {
                    out.add(new Found(childRel, abs));
                }
            }
        }

        /** Records a followed directory's real path; false when it was already visited (a symlink loop). */
        boolean markSeen(String abs) {
            Effect<String, Object> resolved = files.realpath(abs);
            String real = resolved == null ? abs
                    : Eff.await(resolved.catchAll(error -> Effect.<String, Object>succeed(abs)));
            return seenDirs.add(real);
        }

        /** Override globs decide first; otherwise hidden and ignore rules apply. */
        boolean decide(String rel, String name, String abs, boolean isDir, List<Rule> rules) {
            OverrideGlob last = null;
            for (OverrideGlob override : overrides) {
                if (override.regex().matcher(rel).matches()) last = override;
            }
            if (last != null) {
                if (!last.negative()) return true;
                return false;
            }
            if (!isDir && hasPositive) return false;
            if (skipHidden && name.startsWith(".")) return false;
            return !ignored(abs, isDir, rules);
        }
    }

    /** True when the last ignore rule matching {@code abs} negates nothing, i.e. the path is ignored. */
    static boolean ignored(String abs, boolean isDir, List<Rule> rules) {
        for (int i = rules.size() - 1; i >= 0; i--) {
            Rule rule = rules.get(i);
            String prefix = rule.base().endsWith("/") ? rule.base() : rule.base() + "/";
            if (!abs.startsWith(prefix)) continue;
            if (rule.dirOnly() && !isDir) continue;
            if (rule.regex().matcher(abs.substring(prefix.length())).matches()) return !rule.negated();
        }
        return false;
    }

    /** Reads {@code .ignore}, {@code .rgignore} and (when git-aware) {@code .gitignore} from one directory. */
    static List<Rule> readIgnoreRules(Files_ files, String dir, boolean gitAware) {
        List<Rule> rules = new ArrayList<>();
        List<String> names = gitAware ? List.of(".gitignore", ".ignore", ".rgignore") : List.of(".ignore", ".rgignore");
        for (String name : names) {
            String text = Eff.await(readText(files, join(dir, name)));
            if (text == null) continue;
            for (String line : text.split("\n", -1)) {
                Rule rule = parseIgnoreLine(dir, line);
                if (rule != null) rules.add(rule);
            }
        }
        return rules;
    }

    /** One ignore-file line in gitignore syntax; a line that fails to compile is skipped, as rg does. */
    static Rule parseIgnoreLine(String base, String raw) {
        String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
        while (line.endsWith(" ") && !line.endsWith("\\ ")) line = line.substring(0, line.length() - 1);
        if (line.isEmpty() || line.startsWith("#")) return null;
        boolean negated = false;
        if (line.startsWith("!")) {
            negated = true;
            line = line.substring(1);
        } else if (line.startsWith("\\!") || line.startsWith("\\#")) {
            line = line.substring(1);
        }
        boolean dirOnly = false;
        if (line.endsWith("/")) {
            dirOnly = true;
            line = line.substring(0, line.length() - 1);
        }
        boolean anchored = line.contains("/");
        if (line.startsWith("/")) line = line.substring(1);
        if (line.isEmpty()) return null;
        try {
            return new Rule(base, compileGlob(line, !anchored), negated, dirOnly);
        } catch (GlobSyntaxException error) {
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Glob syntax (globset-style: `*` and `?` stop at `/`, `**` spans directories, `{a,b}` alternates)
    // ---------------------------------------------------------------------------------------------------------------

    /** Compiles a glob; with {@code anyDepth} it matches the path at any depth, as rg does for slash-free globs. */
    static Pattern compileGlob(String glob, boolean anyDepth) {
        String body = globToRegex(glob);
        return Pattern.compile((anyDepth ? "(?:.*/)?" : "") + body);
    }

    static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        int n = glob.length();
        int i = 0;
        while (i < n) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < n && glob.charAt(i + 1) == '*') {
                    boolean atStart = i == 0 || glob.charAt(i - 1) == '/';
                    if (atStart && i + 2 < n && glob.charAt(i + 2) == '/') {
                        sb.append("(?:.*/)?");
                        i += 3;
                    } else if (atStart && i + 2 == n) {
                        sb.append(".*");
                        i += 2;
                    } else if (i + 2 == n && i > 0 && glob.charAt(i - 1) == '/') {
                        sb.setLength(sb.length() - 1);
                        sb.append("(?:/.*)?");
                        i += 2;
                    } else {
                        sb.append("[^/]*");
                        i += 2;
                    }
                } else {
                    sb.append("[^/]*");
                    i++;
                }
            } else if (c == '?') {
                sb.append("[^/]");
                i++;
            } else if (c == '[') {
                int j = i + 1;
                boolean negated = j < n && (glob.charAt(j) == '!' || glob.charAt(j) == '^');
                if (negated) j++;
                int k = j;
                if (k < n && glob.charAt(k) == ']') k++;
                while (k < n && glob.charAt(k) != ']') k++;
                if (k >= n) throw new GlobSyntaxException("unclosed character class; missing ']'");
                String content = glob.substring(j, k);
                if (content.isEmpty()) throw new GlobSyntaxException("empty character class");
                sb.append('[');
                if (negated) sb.append('^');
                for (int p = 0; p < content.length(); p++) {
                    char a = content.charAt(p);
                    if (p + 2 < content.length() && content.charAt(p + 1) == '-') {
                        char b = content.charAt(p + 2);
                        if (a > b) throw new GlobSyntaxException("invalid range; '" + a + "' > '" + b + "'");
                        sb.append(escapeClass(a)).append('-').append(escapeClass(b));
                        p += 2;
                    } else {
                        sb.append(escapeClass(a));
                    }
                }
                sb.append(']');
                i = k + 1;
            } else if (c == '{') {
                int depth = 0;
                int close = -1;
                for (int k = i; k < n; k++) {
                    char d = glob.charAt(k);
                    if (d == '{') depth++;
                    else if (d == '}' && --depth == 0) {
                        close = k;
                        break;
                    }
                }
                if (close < 0) {
                    throw new GlobSyntaxException(
                            "unclosed alternate group; missing '}' (maybe escape '{' with '[{]')");
                }
                List<String> alternates = splitAlternates(glob.substring(i + 1, close));
                List<String> regexes = new ArrayList<>();
                for (String alternate : alternates) regexes.add(globToRegex(alternate));
                sb.append("(?:").append(String.join("|", regexes)).append(')');
                i = close + 1;
            } else if (c == '\\' && i + 1 < n) {
                appendLiteral(sb, glob.charAt(i + 1));
                i += 2;
            } else {
                appendLiteral(sb, c);
                i++;
            }
        }
        return sb.toString();
    }

    private static List<String> splitAlternates(String body) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int k = 0; k < body.length(); k++) {
            char c = body.charAt(k);
            if (c == '{') depth++;
            else if (c == '}') depth--;
            else if (c == ',' && depth == 0) {
                parts.add(body.substring(start, k));
                start = k + 1;
            }
        }
        parts.add(body.substring(start));
        return parts;
    }

    private static void appendLiteral(StringBuilder sb, char c) {
        if (c == '/' || c == '_' || Character.isLetterOrDigit(c)) sb.append(c);
        else sb.append('\\').append(c);
    }

    private static String escapeClass(char c) {
        return "\\[]^&-".indexOf(c) >= 0 || c == '\\' ? "\\" + c : String.valueOf(c);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Search
    // ---------------------------------------------------------------------------------------------------------------

    /** Upstream regex compile: rg's Rust syntax is approximated by {@link Pattern}; errors use rg's wording. */
    static Pattern compileRegex(String pattern, boolean literal, boolean caseSensitive) {
        int flags = Pattern.UNICODE_CHARACTER_CLASS;
        if (!caseSensitive) flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        try {
            return Pattern.compile(literal ? Pattern.quote(pattern) : pattern, flags);
        } catch (PatternSyntaxException error) {
            String description = error.getDescription();
            String reason = description.isEmpty() ? description
                    : Character.toLowerCase(description.charAt(0)) + description.substring(1);
            throw new Eff.Failed(new InvalidPatternError(pattern,
                    "regex parse error:\n    " + pattern + "\n    ^\nerror: " + reason));
        }
    }

    private static Effect<byte[], Object> readOrNull(Files_ files, String abs) {
        return files.read(abs, null).map(result -> result.bytes())
                .catchAll(error -> Effect.<byte[], Object>succeed(null));
    }

    private static Effect<String, Object> readText(Files_ files, String abs) {
        return readOrNull(files, abs).map(bytes -> bytes == null ? null : new String(bytes, StandardCharsets.UTF_8));
    }

    /**
     * Searches one file's lines and appends matches. Lines before the first NUL byte are searched; the line holding
     * the NUL and everything after it are not (rg's binary-file cut-off). Stops once {@code out} exceeds {@code limit}.
     */
    static void searchFile(String rel, byte[] input, Pattern regex, long limit, List<Filesystem.Match> out) {
        byte[] bytes = input;
        for (int i = 0; i < input.length; i++) {
            if (input[i] == 0) {
                int lineStart = i;
                while (lineStart > 0 && input[lineStart - 1] != '\n') lineStart--;
                bytes = Arrays.copyOf(input, lineStart);
                break;
            }
        }
        int pos = 0;
        int lineNumber = 1;
        long offset = 0;
        while (pos < bytes.length) {
            int newline = -1;
            for (int k = pos; k < bytes.length; k++) {
                if (bytes[k] == '\n') {
                    newline = k;
                    break;
                }
            }
            int end = newline < 0 ? bytes.length : newline + 1;
            byte[] raw = Arrays.copyOfRange(bytes, pos, end);
            String text = new String(raw, StandardCharsets.UTF_8);
            String body = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
            Matcher matcher = regex.matcher(body);
            List<Filesystem.Submatch> submatches = new ArrayList<>();
            while (matcher.find()) {
                submatches.add(new Filesystem.Submatch(matcher.group(),
                        utf8Length(body.substring(0, matcher.start())),
                        utf8Length(body.substring(0, matcher.end()))));
            }
            if (!submatches.isEmpty()) {
                int first = submatches.get(0).start().intValue();
                List<Filesystem.Submatch> shown = submatches.size() > MAX_SUBMATCHES
                        ? List.copyOf(submatches.subList(0, MAX_SUBMATCHES)) : submatches;
                out.add(new Filesystem.Match(new Filesystem.Entry(rel, "file"), lineNumber, offset,
                        preview(raw, first), shown));
                if (out.size() > limit) return;
            }
            pos = end;
            lineNumber++;
            offset += raw.length;
        }
    }

    /** Upstream {@code preview}: a long line shows the window around its first match, cut on whole characters. */
    static String preview(byte[] raw, int matchByte) {
        String text = new String(raw, StandardCharsets.UTF_8);
        if (text.length() <= MAX_LINE_CHARS) return text;
        int at = new String(raw, 0, Math.min(matchByte, raw.length), StandardCharsets.UTF_8).length();
        return around(text, at);
    }

    /** Upstream {@code around}: the {@link #MAX_LINE_CHARS} units around {@code at}, with {@code ...} where cut. */
    static String around(String text, int at) {
        int start = Math.max(0, Math.min(at - MAX_LINE_CHARS / 2, text.length() - MAX_LINE_CHARS));
        String rest = TextBoundary.tail(text, text.length() - start);
        return (start > 0 ? "..." : "") + TextBoundary.head(rest, MAX_LINE_CHARS)
                + (rest.length() > MAX_LINE_CHARS ? "..." : "");
    }

    /** UTF-8 byte length as {@code Buffer.byteLength} counts it: a lone surrogate counts as U+FFFD (3 bytes). */
    public static int utf8Length(String s) {
        int bytes = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) bytes += 1;
            else if (c < 0x800) bytes += 2;
            else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    /** Upstream {@code normalizePath}: drops leading {@code ./} and slashes and uses forward slashes. */
    static String normalizePath(String value) {
        return value.replaceFirst("^(?:\\.[\\\\/])+", "").replaceFirst("^[\\\\/]+", "").replace("\\", "/");
    }
}
