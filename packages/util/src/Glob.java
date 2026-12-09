package opencode.util;

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Upstream `export namespace Glob` in glob.ts. The npm `glob` / `minimatch` libraries are replaced by a compact
 * in-file minimatch (braces, `*`, `?`, `**`, classes, extglobs, leading `!`/`#`) and a tree walker.
 */
public final class Glob {
    private Glob() {}

    /** `Glob.Options`; null fields mean undefined. include: "file" | "all". */
    public record Options(String cwd, Boolean absolute, String include, Boolean dot, Boolean symlink, List<String> ignore) {
        public static Options empty() {
            return new Options(null, null, null, null, null, null);
        }
    }

    public static List<String> scan(String pattern) {
        return scan(pattern, Options.empty());
    }

    public static List<String> scan(String pattern, Options options) {
        Path cwd = options.cwd() == null ? Path.of("").toAbsolutePath() : Path.of(options.cwd()).toAbsolutePath();
        boolean dot = Boolean.TRUE.equals(options.dot());
        boolean follow = Boolean.TRUE.equals(options.symlink());
        boolean nodir = !"all".equals(options.include());
        boolean absolute = Boolean.TRUE.equals(options.absolute());
        Minimatch m = new Minimatch(pattern, dot);
        List<Minimatch> ignores = new ArrayList<>();
        if (options.ignore() != null) for (String i : options.ignore()) ignores.add(new Minimatch(i, true));
        List<String> out = new ArrayList<>();
        try {
            Files.walkFileTree(cwd, follow ? EnumSet.of(FileVisitOption.FOLLOW_LINKS) : EnumSet.noneOf(FileVisitOption.class),
                Integer.MAX_VALUE, new SimpleFileVisitor<>() {
                    private void visit(Path p, boolean dir) {
                        if (p.equals(cwd)) return;
                        String rel = cwd.relativize(p).toString().replace('\\', '/');
                        if (!m.match(rel)) return;
                        for (Minimatch ig : ignores) if (ig.match(rel) || (dir && ig.match(rel + "/"))) return;
                        if (nodir && dir) return;
                        out.add(absolute ? p.toString() : rel);
                    }

                    @Override
                    public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
                        String rel = d.equals(cwd) ? "" : cwd.relativize(d).toString().replace('\\', '/');
                        if (!rel.isEmpty()) {
                            for (Minimatch ig : ignores) if (ig.isChildrenIgnore(rel)) return FileVisitResult.SKIP_SUBTREE;
                        }
                        visit(d, true);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                        visit(f, a.isDirectory());
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path f, IOException e) {
                        return FileVisitResult.CONTINUE;
                    }
                });
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return out;
    }

    public static boolean match(String pattern, String filepath) {
        return match(pattern, filepath, null);
    }

    /** `dot` null = undefined (defaults true). */
    public static boolean match(String pattern, String filepath, Boolean dot) {
        return new Minimatch(pattern, dot == null || dot).match(filepath);
    }

    public static Predicate<String> matcher(String pattern) {
        return matcher(pattern, null);
    }

    /** `match` for one pattern, compiled on first use and reused for every later path. */
    public static Predicate<String> matcher(String pattern, Boolean dot) {
        Minimatch[] compiled = new Minimatch[1];
        return filepath -> {
            if (compiled[0] == null) compiled[0] = new Minimatch(pattern, dot == null || dot);
            return compiled[0].match(filepath);
        };
    }

    // ------------------------------------------------------------------ minimatch

    static final class Minimatch {
        private final boolean negate;
        private final boolean comment;
        private final boolean dot;
        private final List<List<Object>> sets = new ArrayList<>(); // each: list of Pattern | GLOBSTAR
        private final List<String> rawSets = new ArrayList<>();
        private static final Object GLOBSTAR = new Object();

        Minimatch(String pattern, boolean dot) {
            this.dot = dot;
            boolean neg = false;
            int i = 0;
            if (pattern.startsWith("#")) {
                comment = true;
            } else {
                comment = false;
                while (i < pattern.length() && pattern.charAt(i) == '!') { neg = !neg; i++; }
            }
            negate = neg;
            if (comment || pattern.isEmpty()) return;
            for (String p : braceExpand(pattern.substring(i))) {
                rawSets.add(p);
                List<Object> segs = new ArrayList<>();
                String[] parts = p.split("/", -1);
                for (String s : parts) {
                    if (s.equals("**")) {
                        if (segs.isEmpty() || segs.get(segs.size() - 1) != GLOBSTAR) segs.add(GLOBSTAR);
                    } else segs.add(Pattern.compile(segmentRegex(s), Pattern.DOTALL));
                }
                sets.add(segs);
            }
        }

        boolean isChildrenIgnore(String rel) {
            // `dir/**` style ignore: skip walking below an ignored directory
            for (String r : rawSets) if (r.endsWith("/**") && new Minimatch(r.substring(0, r.length() - 3), true).match(rel)) return true;
            return false;
        }

        boolean match(String path) {
            if (comment) return false;
            if (rawSets.isEmpty()) return path.isEmpty();
            String[] file = path.split("/", -1);
            boolean hit = false;
            for (List<Object> set : sets) if (matchSet(set, 0, file, 0)) { hit = true; break; }
            return negate != hit;
        }

        private boolean matchSet(List<Object> set, int pi, String[] file, int fi) {
            while (pi < set.size()) {
                Object p = set.get(pi);
                if (p == GLOBSTAR) {
                    if (pi == set.size() - 1) {
                        for (int k = fi; k < file.length; k++) if (!dotOk(file[k])) return false;
                        return file.length > fi || true;
                    }
                    for (int k = fi; k <= file.length; k++) {
                        if (matchSet(set, pi + 1, file, k)) return true;
                        if (k < file.length && !dotOk(file[k])) return false;
                    }
                    return false;
                }
                if (fi >= file.length) return false;
                if (!((Pattern) p).matcher(file[fi]).matches()) return false;
                pi++;
                fi++;
            }
            return fi == file.length || (fi == file.length - 1 && file[fi].isEmpty());
        }

        private boolean dotOk(String seg) {
            return dot ? !seg.equals(".") && !seg.equals("..") : !seg.startsWith(".");
        }

        private String segmentRegex(String s) {
            String body = translate(s);
            boolean literalDot = s.startsWith(".");
            String guard = literalDot ? "" : (dot ? "(?!\\.{1,2}$)" : "(?!\\.)");
            return guard + body;
        }

        private static String quote(char c) {
            return "\\^$.|?*+()[]{}-/".indexOf(c) >= 0 ? "\\" + c : String.valueOf(c);
        }

        private static String translate(String s) {
            StringBuilder sb = new StringBuilder();
            int i = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length()) { sb.append(quote(s.charAt(i + 1))); i += 2; continue; }
                if ("?*+@!".indexOf(c) >= 0 && i + 1 < s.length() && s.charAt(i + 1) == '(') {
                    int close = matchParen(s, i + 1);
                    if (close > 0) {
                        List<String> alts = splitAlts(s.substring(i + 2, close));
                        StringBuilder g = new StringBuilder();
                        for (int k = 0; k < alts.size(); k++) { if (k > 0) g.append('|'); g.append(translate(alts.get(k))); }
                        String rest = s.substring(close + 1);
                        switch (c) {
                            case '?' -> sb.append("(?:").append(g).append(")?");
                            case '*' -> sb.append("(?:").append(g).append(")*");
                            case '+' -> sb.append("(?:").append(g).append(")+");
                            case '@' -> sb.append("(?:").append(g).append(")");
                            default -> {
                                sb.append("(?:(?!(?:").append(g).append(")").append(translate(rest)).append("$)[^/]*?)");
                                sb.append(translate(rest));
                                return sb.toString();
                            }
                        }
                        i = close + 1;
                        continue;
                    }
                }
                if (c == '*') { while (i + 1 < s.length() && s.charAt(i + 1) == '*') i++; sb.append("[^/]*?"); i++; continue; }
                if (c == '?') { sb.append("[^/]"); i++; continue; }
                if (c == '[') {
                    int j = i + 1;
                    if (j < s.length() && (s.charAt(j) == '!' || s.charAt(j) == '^')) j++;
                    if (j < s.length() && s.charAt(j) == ']') j++;
                    while (j < s.length() && s.charAt(j) != ']') j++;
                    if (j < s.length()) {
                        String cls = s.substring(i + 1, j);
                        boolean neg = cls.startsWith("!") || cls.startsWith("^");
                        if (neg) cls = cls.substring(1);
                        cls = cls.replace("\\", "\\\\").replace("[", "\\[").replace("&&", "&\\&");
                        sb.append(neg ? "[^" : "[").append(cls).append(']');
                        i = j + 1;
                        continue;
                    }
                }
                sb.append(quote(c));
                i++;
            }
            return sb.toString();
        }

        private static int matchParen(String s, int open) {
            int depth = 0;
            for (int i = open; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\') { i++; continue; }
                if (c == '(') depth++;
                else if (c == ')' && --depth == 0) return i;
            }
            return -1;
        }

        private static List<String> splitAlts(String s) {
            List<String> out = new ArrayList<>();
            int depth = 0, last = 0;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\') { i++; continue; }
                if (c == '(') depth++;
                else if (c == ')') depth--;
                else if (c == '|' && depth == 0) { out.add(s.substring(last, i)); last = i + 1; }
            }
            out.add(s.substring(last));
            return out;
        }

        // brace expansion: {a,b} and {1..3}
        static List<String> braceExpand(String s) {
            int open = -1;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\') { i++; continue; }
                if (c == '{') { open = i; break; }
            }
            // find a balanced group that contains a comma or range; scan candidates left to right
            int from = 0;
            while (open >= 0) {
                int depth = 0, close = -1;
                List<Integer> commas = new ArrayList<>();
                for (int i = open; i < s.length(); i++) {
                    char c = s.charAt(i);
                    if (c == '\\') { i++; continue; }
                    if (c == '{') depth++;
                    else if (c == '}') { if (--depth == 0) { close = i; break; } }
                    else if (c == ',' && depth == 1) commas.add(i);
                }
                if (close < 0) return List.of(s);
                String pre = s.substring(0, open), post = s.substring(close + 1), inner = s.substring(open + 1, close);
                List<String> alts = new ArrayList<>();
                if (!commas.isEmpty()) {
                    int last = open + 1;
                    for (int c : commas) { alts.add(s.substring(last, c)); last = c + 1; }
                    alts.add(s.substring(last, close));
                } else {
                    var rm = Pattern.compile("^(-?\\d+)\\.\\.(-?\\d+)$").matcher(inner);
                    if (rm.matches()) {
                        int a = Integer.parseInt(rm.group(1)), b = Integer.parseInt(rm.group(2));
                        for (int v = a; a <= b ? v <= b : v >= b; v += a <= b ? 1 : -1) alts.add(Integer.toString(v));
                    }
                }
                if (alts.isEmpty()) {
                    // literal braces; look for next group
                    int next = -1;
                    for (int i = open + 1; i < s.length(); i++) if (s.charAt(i) == '{') { next = i; break; }
                    if (next < 0) return List.of(s);
                    open = next;
                    continue;
                }
                List<String> out = new ArrayList<>();
                for (String a : alts) out.addAll(braceExpand(pre + a + post));
                return out;
            }
            return List.of(s);
        }
    }
}
