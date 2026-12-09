package opencode.core.shell;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Faithful port of packages/core/src/shell/scan.ts (namespace {@code ShellScan}).
 *
 * <p>Upstream exports: {@code OpaqueReason}, {@code Result}, {@code Dialect}, {@code scan}, {@code scanPowerShell}.
 * Opaque describes a parsing limitation, not a permission decision.
 *
 * <p>Regexes are written in upstream (JS) notation with {@code §} standing for a backslash; see {@link #R}.
 */
public final class Scan {
    private Scan() {}

    // ---------------------------------------------------------------- public types

    /** Upstream {@code OpaqueReason} string union. */
    public static final class OpaqueReason {
        private OpaqueReason() {}

        public static final String COMMAND_SUBSTITUTION = "command-substitution";
        public static final String COMPOUND_COMMAND = "compound-command";
        public static final String DYNAMIC_COMMAND_NAME = "dynamic-command-name";
        public static final String DYNAMIC_EXECUTION = "dynamic-execution";
        public static final String HEREDOC = "heredoc";
        public static final String INVALID_REDIRECT = "invalid-redirect";
        public static final String INVALID_STRUCTURE = "invalid-structure";
        public static final String UNSUPPORTED_ESCAPE = "unsupported-escape";
        public static final String UNTERMINATED_ESCAPE = "unterminated-escape";
        public static final String UNTERMINATED_QUOTE = "unterminated-quote";
    }

    private static final String CS = OpaqueReason.COMMAND_SUBSTITUTION;
    private static final String CC = OpaqueReason.COMPOUND_COMMAND;
    private static final String DE = OpaqueReason.DYNAMIC_EXECUTION;
    private static final String HD = OpaqueReason.HEREDOC;
    private static final String IR = OpaqueReason.INVALID_REDIRECT;
    private static final String IS = OpaqueReason.INVALID_STRUCTURE;

    /** Bash and Zsh name those shells. Posix covers sh, dash, and any other shell; it is the default. */
    public enum Dialect {
        bash,
        zsh,
        posix;

        public static Dialect of(String s) {
            return valueOf(s);
        }
    }

    /** Upstream {@code Command} (not exported, but part of Result). Fields mirror upstream; optional ones are null/false. */
    public static final class Command {
        public String resource;
        public List<String> words;
        public List<String> rawWords;
        /** Exclusive raw-token ends relative to resource (PowerShell); null when absent. */
        public List<Integer> wordEnds;
        public boolean statementHead;
        public boolean declaration;
        public Integer redirectWordCount;
        public Integer redirectPrefixEnd;

        public Command(String resource, List<String> words, List<String> rawWords) {
            this.resource = resource;
            this.words = words;
            this.rawWords = rawWords;
        }

        /** Shape of the upstream object (undefined keys omitted), for toEqual-style comparisons. */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("resource", resource);
            m.put("words", words);
            m.put("rawWords", rawWords);
            if (wordEnds != null) m.put("wordEnds", wordEnds);
            if (statementHead) m.put("statementHead", true);
            if (declaration) m.put("declaration", true);
            if (redirectWordCount != null) m.put("redirectWordCount", redirectWordCount);
            if (redirectPrefixEnd != null) m.put("redirectPrefixEnd", redirectPrefixEnd);
            return m;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Command c && toMap().equals(c.toMap());
        }

        @Override
        public int hashCode() {
            return toMap().hashCode();
        }

        @Override
        public String toString() {
            return toMap().toString();
        }
    }

    /** Upstream {@code Result}: {kind:"scanned"} or {kind:"opaque"}. */
    public sealed interface Result permits Scanned, Opaque {
        String kind();
    }

    public record Scanned(List<Command> commands) implements Result {
        public String kind() {
            return "scanned";
        }
    }

    public record Opaque(String reason) implements Result, BashResult {
        public String kind() {
            return "opaque";
        }
    }

    sealed interface BashResult permits BashScanned, Opaque {}

    record BashScanned(List<Command> commands, int end) implements BashResult {}

    // ---------------------------------------------------------------- constants

    private static final String[] BASH_REDIRECTS = {"&>>", "&>", "<<<", "<<-", "<<", "<>", "<&", ">&", ">|", ">>", ">", "<"};
    private static final String[] BASH_LIST_OPERATORS = {"&&", "||", "|&"};
    private static final String[] ZSH_LIST_OPERATORS = {"&&", "||", "|&", "&!", "&|"};
    private static final String[] BASH_CASE_OPERATORS = concat(new String[] {";;&", ";;", ";&", ";|"}, BASH_LIST_OPERATORS);
    private static final String[] ZSH_CASE_OPERATORS = concat(new String[] {";;&", ";;", ";&", ";|"}, ZSH_LIST_OPERATORS);
    private static final Set<String> BASH_BINDING_BUILTINS = Set.of(
            "declare", "typeset", "local", "export", "readonly", "private", "unset", "read", "getln", "vared", "getopts",
            "mapfile", "readarray", "compgen", "zparseopts", "zregexparse", "zformat", "zstyle", "zstat", "stat");
    private static final Set<String> BASH_ARITHMETIC_COMPARISONS = Set.of("-eq", "-ne", "-lt", "-le", "-gt", "-ge");
    private static final Set<String> BASH_ASSIGNMENT_DECLARATIONS = Set.of("declare", "typeset", "export", "readonly", "local");
    private static final Set<String> BASH_DECLARATIONS =
            Set.of("declare", "typeset", "export", "readonly", "local", "unset", "unsetenv");
    private static final Set<String> BASH_PRECOMMANDS = Set.of("builtin", "command", "time", "coproc", "!");
    private static final Set<String> ZSH_PRECOMMANDS = Set.of("noglob", "nocorrect", "exec", "-");
    private static final Set<String> ZSH_ARITHMETIC_BUILTINS =
            Set.of("integer", "float", "exit", "return", "shift", "break", "continue", "bye", "logout");
    private static final Set<String> BASH_NON_FUNCTION_KEYWORDS =
            Set.of("if", "for", "select", "case", "then", "elif", "else", "fi", "do", "done", "in", "esac");
    /** Characters that can begin a quoting or expansion unit. */
    private static final String BASH_UNIT_STARTS = "\\$'\"`<>";
    private static final int MAX_INPUT_LENGTH = 64 * 1024;
    private static final int MAX_SUBSTITUTION_DEPTH = 32;

    private static final Map<Character, String> BASH_ANSI_ESCAPES = new HashMap<>();
    private static final Map<Character, String> POWERSHELL_ESCAPES = new HashMap<>();

    static {
        BASH_ANSI_ESCAPES.put('a', "\u0007");
        BASH_ANSI_ESCAPES.put('b', "\b");
        BASH_ANSI_ESCAPES.put('e', "\u001b");
        BASH_ANSI_ESCAPES.put('E', "\u001b");
        BASH_ANSI_ESCAPES.put('f', "\f");
        BASH_ANSI_ESCAPES.put('n', "\n");
        BASH_ANSI_ESCAPES.put('r', "\r");
        BASH_ANSI_ESCAPES.put('t', "\t");
        BASH_ANSI_ESCAPES.put('v', "\u000b");
        BASH_ANSI_ESCAPES.put('\\', "\\");
        BASH_ANSI_ESCAPES.put('\'', "'");
        BASH_ANSI_ESCAPES.put('"', "\"");
        BASH_ANSI_ESCAPES.put('?', "?");
        POWERSHELL_ESCAPES.put('0', "\0");
        POWERSHELL_ESCAPES.put('a', "\u0007");
        POWERSHELL_ESCAPES.put('b', "\b");
        POWERSHELL_ESCAPES.put('e', "\u001b");
        POWERSHELL_ESCAPES.put('f', "\f");
        POWERSHELL_ESCAPES.put('n', "\n");
        POWERSHELL_ESCAPES.put('r', "\r");
        POWERSHELL_ESCAPES.put('t', "\t");
        POWERSHELL_ESCAPES.put('v', "\u000b");
    }

    // ---------------------------------------------------------------- regex helpers

    /** JavaScript's \s set. */
    private static final String WS = "\\t\\n\\x0B\\f\\r \\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff";

    /** Converts upstream regex notation ({@code §} = backslash, {@code §z} = end of input, JS-style \s) to Java. */
    private static String R(String s) {
        StringBuilder b = new StringBuilder();
        boolean cls = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§') {
                char n = s.charAt(++i);
                if (n == '§') b.append("\\\\");
                else if (n == 's') b.append(cls ? WS : "[" + WS + "]");
                else if (n == 'S') b.append("[^" + WS + "]");
                else b.append('\\').append(n);
            } else {
                if (c == '[' && !cls) cls = true;
                else if (c == ']') cls = false;
                b.append(c);
            }
        }
        return b.toString();
    }

    private static Pattern P(String s) {
        return Pattern.compile(R(s));
    }

    private static Pattern PI(String s) {
        return Pattern.compile(R(s), Pattern.CASE_INSENSITIVE);
    }

    private static Pattern PIU(String s) {
        return Pattern.compile(R(s), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** Sticky match at index (JS {@code y} flag); null when it does not match. */
    private static Matcher matchAt(Pattern p, String in, int idx) {
        if (idx < 0 || idx > in.length()) return null;
        Matcher m = p.matcher(in);
        m.region(idx, in.length());
        m.useTransparentBounds(true);
        m.useAnchoringBounds(false);
        return m.lookingAt() ? m : null;
    }

    /** Sticky test; returns the match end (JS lastIndex) or -1. */
    private static int testAt(Pattern p, String in, int idx) {
        Matcher m = matchAt(p, in, idx);
        return m == null ? -1 : m.end();
    }

    private static boolean find(Pattern p, String s) {
        return p.matcher(s).find();
    }

    private static boolean full(Pattern p, String s) {
        return p.matcher(s).matches();
    }

    private static final Pattern BASH_EXPANSION_RE = P("§$(?:§§[^§n§r§u2028§u2029]|§§§n)*[({]|`");
    private static final Pattern BASH_ESCAPE_RE =
            P("§§(?:x[§da-fA-F]{1,2}|[0-7]{1,3}|u[§da-fA-F]{1,4}|U[§da-fA-F]{1,8})");
    private static final Pattern TOKEN_RE = P("[A-Za-z_][A-Za-z0-9_]*(?=(?:§§§n)*(?:[ §t§n;|&()<>]|§z))");
    private static final Pattern BRACE_CLOSE_AHEAD_RE = P("(?:§§§n)*(?:[ §t§n;&|()<>]|§z)");
    private static final Pattern SPACE_CONTINUATION_AHEAD_RE = P("(?:§§§n)*[ §t§n]");
    private static final Pattern NEGATION_AHEAD_RE = P("(?:§§§n)*[ §t§n(]");
    private static final String COMPOUND_AHEAD =
            "(?=(?:!(?:[ §t]|§§§n)*)*(?:[{(]|§[§[(?:§§§n)*[ §t§n]|(?:if|while|until|for|select|case|repeat)§b))";
    private static final Pattern COPROC_AHEAD_RE = P(
            "coproc(?:[ §t]|§§§n)+(?:--(?:[ §t]|§§§n)+)?(?:[A-Za-z_][A-Za-z0-9_]*(?:[ §t]|§§§n)+)?" + COMPOUND_AHEAD);
    private static final Pattern TIME_AHEAD_RE =
            P("time(?:[ §t]|§§§n)+(?:-p(?:[ §t]|§§§n)+)?(?:--(?:[ §t]|§§§n)+)?" + COMPOUND_AHEAD);
    private static final Pattern FUNCTION_HEAD_RE = P(
            "(function[ §t](?:[ §t]|§§§n)*)?([A-Za-z_][§w.:+@%-]*)?(?:[ §t]|§§§n)*(§([ §t]*§))?((?:[ §t§n]|§§§n|#[^§n]*§n)*)");
    private static final Pattern FUNCTION_BODY_RE = P(
            "[{(]|§[§[(?=(?:§§§n)*[ §t§n])|(?:if|while|until|for|select|case|repeat)(?=(?:§§§n)*(?:[ §t§n(]|§z))");
    private static final Pattern DO_AHEAD_RE = P(
            "(?:[ §t§n;]|§§§n|#[^§n]*(?:§n|§z))*(?:do(?=(?:§§§n)*(?:[ §t§n;{(]|§z))|§{(?=(?:§§§n)*[ §t§n]))");
    private static final Pattern NOFORK_OPEN_RE = P("§$§{(?:§§§n)*(?:[ §t§n]|§|)");
    private static final String ZSH_SAFE_FLAG_GROUP = "[js]([^({§[<§§])(?:(?!§1)[^)])*§1";
    private static final Pattern ZSH_SAFE_FLAGS_RE =
            P("§$§{§((?:[@AaBbCcDEfFikLMmNnOopPqStUuVvWwXZz0-]|q[+]|" + ZSH_SAFE_FLAG_GROUP + ")*§)");
    private static final Pattern ZSH_QUOTED_FLAG_ARG_RE = P(ZSH_SAFE_FLAG_GROUP);
    private static final Pattern ZSH_GLOB_MODIFIER_RE = P("(?:[§^=~#+]|§§§n)*~");
    private static final Pattern ZSH_GLOB_QUALIFIER_RE = P(
            "§((?:[/F.@=*rwxAIERWsStUG^MTNDn-]|[oO][nLlamcdN]|[amc][Mwhmsd]?[-+]?§d+|L[kKmMpPgGtT]?[-+]?§d+|[lY][-+]?§d+|§[[-+]?§d+(?:,[-+]?§d+)?§]|,)+§)(?=(?:§§§n)*(?:[ §t§n;&|<>)]|§z))");
    private static final Pattern ZSH_SUBSCRIPT_RE = P(
            "§$(?:[§^=+~#]|§§§n)*(?:[A-Za-z_](?:[A-Za-z0-9_]|§§§n)*|[@*#?$!0-9-])(?:§§§n)*§[");
    private static final Pattern PARAMETER_PREFIX_RE = P("(?:§§§n)*(?:§([^)]*§))?(?:[!#^=+~]|§§§n)*");
    private static final Pattern PARAMETER_NAME_RE =
            P("(?:[A-Za-z_](?:[A-Za-z0-9_]|§§§n)*|§d(?:§d|§§§n)*|[@*#?$!-])(?:§§§n)*");
    private static final Pattern PARAMETER_PROMPT_RE = P("@(?:§§§n)*[EP](?:§§§n)*§}");

    private static final Pattern FW_ZSHVARS_RE = P(
            "^(?:-[A-Za-z]*v)?(?:(?:dis_)?(?:functions|[gs]?aliases)|options|commands)(?:§+?=|§[|§z)");
    private static final Pattern ARITH_SINK_RE = P("[A-Za-z_]|(?:§$(?![?#!-]|§$(?!§[)))");

    private static final Pattern POWERSHELL_STOP_PARSING_RE = P("--%(?=§z|[§s;|&(){}])");
    private static final Pattern POWERSHELL_PARAMETER_COLON_RE =
            Pattern.compile(R("^-[§p{L}§p{Nl}_?][§p{L}§p{Nl}§d_?-]*:§z"));
    private static final Pattern POWERSHELL_MERGE_REDIRECT_RE = P("§d>&");
    private static final Pattern POWERSHELL_LABEL_RE =
            PI(":[A-Za-z_]§w*(?=§s*(?:while|for|foreach|do|switch)(?=§z|[§s&(),;{|}]))");
    private static final Pattern POWERSHELL_KEYWORD_RE = P("[A-Za-z]+(?=§z|[§s&(),;{|}])");
    private static final Pattern POWERSHELL_FOREACH_RE = PI("foreach§s*§(");
    private static final Pattern POWERSHELL_PARAM_RE = PI("param§s*§(");
    private static final Pattern POWERSHELL_IN_RE = PI("in(?=§z|[§s&(),;{|}])");
    private static final Pattern POWERSHELL_AT_OPENER_RE = P("[({'\"§p{L}§p{Nl}§d_?]");
    private static final Pattern POWERSHELL_INDEXABLE_VAR_RE =
            P("(?::[§p{L}§p{Nl}§d_?]+|[§p{L}§p{Nl}§d_][§p{L}§p{Nl}§d_?]*)");
    private static final Pattern POWERSHELL_HERE_HEADER_RE =
            Pattern.compile("@['\"][" + WS.replace("\\n", "").replace("\\r", "") + "]*(?:\\r\\n|\\r|\\n)");
    private static final Pattern POWERSHELL_UNICODE_ESCAPE_RE = PI("u§{([0-9a-f]{1,6})§}");
    private static final Pattern POWERSHELL_EXPRESSION_RE = PIU(
            "(?:!*(?:§+§+|--|[+-])?§$(?:§{|(?:§?|§$|§^)(?=§z|[§s;|&(){},#>])|:[§p{L}§p{Nl}§d_?]+|[§p{L}§p{Nl}§d_][§p{L}§p{Nl}§d_?]*(?::[§p{L}§p{Nl}§d_?]+)?)"
                    + "|!(?![§p{L}§p{Nl}_.§d])|§+(?![=§p{L}§p{Nl}_.§d])|--(?!=)|-(?![=§p{L}§p{Nl}§d_?.])|,(?!§s*§z)"
                    + "|!*[+-]?(?:0[xX][§da-fA-F]+|0[bB][01]+|(?:§d+(?:§.(?!§.)§d*|(?!§.(?!§.)))|§.§d+)(?:[eE][+-]?§d+)?)(?:[dDlLnN]|[uU][sSyYlL]?|[sSyY])?(?:[kKmMgGtTpP][bB])?(?=§z|[§s!#%&()*+,§-/.;<=>§]|{}])"
                    + "|-(?:not|bnot|join|[ic]?split)(?![§p{L}§p{Nl}]))");

    private static final Pattern P_UPPER_PS4 = P("PS4");

    // ---------------------------------------------------------------- misc JS helpers

    private static String[] concat(String[] a, String[] b) {
        String[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /** input[index] or -1 when out of range (JS undefined). */
    private static int at(String s, int i) {
        return i >= 0 && i < s.length() ? s.charAt(i) : -1;
    }

    /** {@code set.includes(input[i] ?? "")}: true when out of range. */
    private static boolean inc(String set, int c) {
        return c < 0 || set.indexOf(c) >= 0;
    }

    /** {@code set.includes(c)} for a defined character. */
    private static boolean has(String set, int c) {
        return c >= 0 && set.indexOf(c) >= 0;
    }

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isJsSpace(int c) {
        if (c < 0) return false;
        return c == ' ' || (c >= 9 && c <= 13) || c == 0xa0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200a) || c == 0x2028
                || c == 0x2029 || c == 0x202f || c == 0x205f || c == 0x3000 || c == 0xfeff;
    }

    private static String sl(String s, int a, int b) {
        int n = s.length();
        if (a < 0) a = Math.max(0, n + a);
        if (b < 0) b = Math.max(0, n + b);
        a = Math.min(a, n);
        b = Math.min(b, n);
        return b <= a ? "" : s.substring(a, b);
    }

    private static String sl(String s, int a) {
        return sl(s, a, s.length());
    }

    private static String jsTrim(String s) {
        int a = 0, b = s.length();
        while (a < b && isJsSpace(s.charAt(a))) a++;
        while (b > a && isJsSpace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    private static String jsTrimEnd(String s) {
        int b = s.length();
        while (b > 0 && isJsSpace(s.charAt(b - 1))) b--;
        return s.substring(0, b);
    }

    private static String trimBlanks(String s) {
        int a = 0, b = s.length();
        while (a < b && " \t\n".indexOf(s.charAt(a)) >= 0) a++;
        while (b > a && " \t\n".indexOf(s.charAt(b - 1)) >= 0) b--;
        return s.substring(a, b);
    }

    private static boolean falsy(String s) {
        return s == null || s.isEmpty();
    }

    private static String wd(List<String> l, int i) {
        return i >= 0 && i < l.size() ? l.get(i) : null;
    }

    private static String last(List<String> l) {
        return l.isEmpty() ? null : l.get(l.size() - 1);
    }

    private static Opaque op(String reason) {
        return new Opaque(reason);
    }

    /** End index after any run of backslash-newline continuations (LINE_CONTINUATION_RE). */
    private static int lcEnd(String input, int i) {
        while (input.startsWith("\\\n", i)) i += 2;
        return i;
    }

    // ---------------------------------------------------------------- state types

    private static final class BashContext {
        int remaining;
        final Dialect dialect;
        boolean boundDollar, boundOpen, boundBracket, sinkBracket, variableSink, evalSink;

        BashContext(int remaining, Dialect dialect) {
            this.remaining = remaining;
            this.dialect = dialect;
        }
    }

    private static final class BashHeredoc {
        String delimiter;
        String dashDelimiter;
        boolean quoted;
        boolean tabs;
        boolean binding;
        boolean owned;
        Command command;
        Integer start;
        int end;
    }

    private static final class Structure {
        final String kind;
        String phase;
        int count;
        boolean sawElse, sawIn, patternStarted, parenthesized;

        Structure(String kind, String phase) {
            this.kind = kind;
            this.phase = phase;
        }
    }

    /** A word's cooked text, its literal text, and the literal text of command substitutions' words. */
    private static class BashText {
        String word = "";
        String literal = "";
        String output = "";

        BashText() {}

        BashText(String word, String literal, String output) {
            this.word = word;
            this.literal = literal;
            this.output = output;
        }
    }

    private static final class BashState extends BashText {
        final String input;
        final BashContext context;
        final List<Command> commands = new ArrayList<>();
        final List<Command> nestedCommands = new ArrayList<>();
        final List<String> words = new ArrayList<>();
        final List<String> rawWords = new ArrayList<>();
        final List<BashHeredoc> heredocs;
        final List<Structure> structures = new ArrayList<>();
        boolean wordStarted;
        int wordStart;
        int wordEnd;
        Integer commandStart;
        Integer redirectWordCount;
        Integer redirectPrefixEnd;
        Integer ampersandRedirectWords;
        int commandWordIndex = -1;
        boolean assignmentWord, assignmentHeadUnsafe;
        String invalid;
        boolean redirectTarget, dupRedirect, hereString, hasRedirect, hasFileRedirect, compoundEnd, dangling;
        final BashText outer;

        BashState(String input, BashContext context, int start, List<BashHeredoc> heredocs, BashText outer) {
            this.input = input;
            this.context = context;
            this.heredocs = heredocs != null ? heredocs : new ArrayList<>();
            this.wordStart = start;
            this.wordEnd = start;
            this.outer = outer;
        }

        Structure top() {
            return structures.isEmpty() ? null : structures.get(structures.size() - 1);
        }

        void invalid(String reason) {
            if (invalid == null) invalid = reason;
        }
    }

    private enum Mode {
        WORD,
        QUOTED,
        ARITHMETIC
    }

    private record BashSpan(int open, int close, String reject, Mode mode) {}

    private static final BashSpan SPAN_DOUBLE = new BashSpan(-1, '"', "", Mode.QUOTED);
    private static final BashSpan SPAN_HEREDOC = new BashSpan(-1, -1, "", Mode.QUOTED);
    private static final BashSpan SPAN_ARITHMETIC = new BashSpan('(', ')', ";#}", Mode.ARITHMETIC);
    private static final BashSpan SPAN_FOR_ARITHMETIC = new BashSpan('(', ')', "#}", Mode.ARITHMETIC);
    private static final BashSpan SPAN_BRACKET_ARITHMETIC = new BashSpan(-1, ']', ";|&<>()[\n'\"\\#", Mode.ARITHMETIC);
    private static final BashSpan SPAN_SUBSCRIPT = new BashSpan('[', ']', "\"}", Mode.ARITHMETIC);
    private static final BashSpan SPAN_QUOTED_SUBSCRIPT = new BashSpan('[', ']', "\"", Mode.QUOTED);
    private static final BashSpan SPAN_ASSIGNMENT_SUBSCRIPT = new BashSpan('[', ']', " \t\n\r\u000b\f;&|<>()", Mode.ARITHMETIC);
    private static final BashSpan SPAN_ARITHMETIC_QUOTE = new BashSpan(-1, '\'', "()[];\"}", Mode.QUOTED);
    private static final BashSpan SPAN_ARITHMETIC_DOUBLE = new BashSpan(-1, '"', "()[];}", Mode.QUOTED);
    private static final BashSpan SPAN_PARAMETER_QUOTE = new BashSpan(-1, '\'', "\"}[]", Mode.QUOTED);

    private record AnsiQuote(String value, int end) {}

    private record HeredocBody(String source, int end) {}

    // ---------------------------------------------------------------- entry points

    public static Result scan(String input) {
        return scan(input, Dialect.posix);
    }

    public static Result scan(String input, String dialect) {
        return scan(input, Dialect.of(dialect));
    }

    public static Result scan(String input, Dialect dialect) {
        return big(input, () -> scan0(input, dialect));
    }

    private static Result scan0(String input, Dialect dialect) {
        if (input.length() > MAX_INPUT_LENGTH) return op(IS);
        BashContext context = new BashContext(MAX_INPUT_LENGTH * MAX_SUBSTITUTION_DEPTH, dialect);
        BashResult result = scanBash(input, 0, 0, context, null, null, null);
        if (result instanceof Opaque o) return o;
        if (context.boundDollar
                && context.boundOpen
                && (context.evalSink || ((context.boundBracket || context.sinkBracket) && context.variableSink)))
            return op(DE);
        return new Scanned(((BashScanned) result).commands());
    }

    /** Java regex matching recurses per iteration, so long inputs run on a thread with a large stack. */
    private static Result big(String input, java.util.function.Supplier<Result> body) {
        if (input.length() < 2000) return body.get();
        Result[] out = new Result[1];
        Throwable[] err = new Throwable[1];
        Thread t = new Thread(null, () -> {
            try {
                out[0] = body.get();
            } catch (Throwable e) {
                err[0] = e;
            }
        }, "shell-scan", 1L << 29);
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
        if (err[0] instanceof RuntimeException re) throw re;
        if (err[0] instanceof Error er) throw er;
        return out[0];
    }

    // ---------------------------------------------------------------- bash

    private static void bashStatement(BashState state) {
        Structure structure = state.top();
        if (structure != null) structure.count++;
    }

    private static boolean bashInHeader(BashState state) {
        Structure s = state.top();
        String phase = s == null ? null : s.phase;
        return "header".equals(phase) || "pattern".equals(phase) || "do".equals(phase);
    }

    private static boolean atCommandStart(BashState state) {
        return state.words.isEmpty() && !state.hasRedirect && !state.compoundEnd && !bashInHeader(state);
    }

    private static boolean pending(BashState state) {
        return state.wordStarted || !state.words.isEmpty() || state.hasRedirect || state.compoundEnd;
    }

    /** Ends the current list; false when an operator still awaits its command. */
    private static boolean endBashList(BashState state) {
        if (pending(state)) finishBashCommand(state, false, true);
        return !state.dangling;
    }

    private static BashResult closeBashList(BashState state, int end) {
        if (!endBashList(state)) return op(IS);
        if (state.invalid != null) return op(state.invalid);
        if (!state.structures.isEmpty()) return op(CC);
        return new BashScanned(state.commands, end);
    }

    private static void finishBashWord(BashState state) {
        if (!state.wordStarted) return;
        if (find(P_UPPER_PS4, state.word)) state.context.evalSink = true;
        String evaluation = bashWordEvaluation(state);
        if (state.context.dialect != Dialect.bash
                && (state.word.contains("NULLCMD")
                        || ((state.assignmentWord || "binding".equals(evaluation)) && find(FW_ZSHVARS_RE, state.word))))
            state.invalid(DE);
        if (evaluation != null && bashEvaluatesExpansion(state, evaluation, state.context)) state.invalid(DE);
        if (!state.word.equals(state.literal) && state.commandWordIndex >= 0) {
            String builtin = wd(state.words, bashBuiltinIndex(state));
            if ("declare".equals(builtin) || "typeset".equals(builtin) || "local".equals(builtin))
                state.context.evalSink = true;
        }
        if (state.outer != null) state.outer.output += " " + state.literal + " " + state.output;
        Structure structure = state.top();
        boolean repeatHeader = structure != null && structure.kind.equals("repeat") && structure.phase.equals("header");
        if (!state.redirectTarget && repeatHeader) structure.phase = "do";
        if (!state.redirectTarget && !repeatHeader) {
            if (!state.assignmentWord && state.commandWordIndex < 0) state.commandWordIndex = state.words.size();
            if (state.commandStart == null) state.commandStart = state.wordStart;
            state.words.add(state.word);
            // Unquoted trailing continuations are ignored syntax, not part of the raw token.
            state.rawWords.add(sl(state.input, state.wordStart, state.wordEnd));
        }
        if (state.redirectTarget) {
            if (!state.dupRedirect || !full(P("(?:§d+-?|-)"), sl(state.input, state.wordStart, state.wordEnd)))
                state.hasFileRedirect = true;
            if (state.redirectPrefixEnd == null) state.redirectPrefixEnd = state.wordEnd;
        }
        state.redirectTarget = false;
        state.dupRedirect = false;
        state.hereString = false;
        state.word = "";
        state.literal = "";
        state.output = "";
        state.wordStarted = false;
        state.assignmentWord = false;
        state.assignmentHeadUnsafe = false;
    }

    private static final Pattern P_SET_A = P("^[-+][A-Za-z0-9]*A");
    private static final Pattern P_OPT_EFIN = P("[EFin]");
    private static final Pattern P_ARRAY_REPARSE = P("§+?=(?:§(|[$`])");
    private static final Pattern P_PRINT_FLAG = P("^-[A-Za-z]*v");
    private static final Pattern P_WAIT_P = P("^-[nf]*p");
    private static final Pattern P_WAIT_P_END = P("^-[nf]*p§z");

    /** How the shell evaluates the current word's literal text: "arithmetic", "binding", "deferred" or null. */
    private static String bashWordEvaluation(BashState state) {
        if (state.redirectTarget) return state.hereString ? "deferred" : null;
        Structure structure = state.top();
        if (structure != null && structure.kind.equals("repeat") && structure.phase.equals("header")) return "arithmetic";
        if (structure != null && structure.kind.equals("for") && structure.phase.equals("header") && structure.sawIn)
            return "deferred";
        if (state.commandWordIndex < 0) return state.assignmentWord ? "deferred" : null;
        int name = bashBuiltinIndex(state);
        String command = wd(state.words, name);
        if (command == null) return null;
        if (command.equals("let") || (state.context.dialect != Dialect.bash && ZSH_ARITHMETIC_BUILTINS.contains(command)))
            return "arithmetic";
        List<String> after = sl(state.words, name + 1);
        if (command.equals("set")) {
            for (String w : after) if (find(P_SET_A, w)) return "binding";
            return "deferred";
        }
        if (BASH_BINDING_BUILTINS.contains(command)) {
            for (String w : after) if (w.startsWith("-") && find(P_OPT_EFIN, w)) return "arithmetic";
            // A plain `name=value` declaration without options binds a scalar unless Bash re-parses an existing array.
            boolean noOptions = true;
            for (String w : after) if (w.startsWith("-")) noOptions = false;
            if (state.assignmentWord
                    && BASH_ASSIGNMENT_DECLARATIONS.contains(command)
                    && noOptions
                    && (command.equals("export")
                            || command.equals("readonly")
                            || state.context.dialect == Dialect.zsh
                            || !find(P_ARRAY_REPARSE, state.word))) return "deferred";
            return "binding";
        }
        if (command.equals("printf") || command.equals("print")) {
            List<String> options = new ArrayList<>(after);
            options.add(state.word);
            Pattern flag = command.equals("print") ? P_PRINT_FLAG : P("^-v");
            for (String w : options) if (find(flag, w)) return "binding";
            return null;
        }
        if (command.equals("wait")) {
            String l = last(state.words);
            return find(P_WAIT_P, state.word) || find(P_WAIT_P_END, l == null ? "" : l) ? "binding" : null;
        }
        if (command.equals("test") || command.equals("[")) {
            if ("-v".equals(last(state.words))) return "binding";
            if (state.context.dialect != Dialect.bash && "-t".equals(last(state.words))) return "arithmetic";
        }
        return null;
    }

    private static List<String> sl(List<String> l, int from) {
        return from >= l.size() ? new ArrayList<>() : new ArrayList<>(l.subList(Math.max(0, from), l.size()));
    }

    private static final Pattern P_EXEC_A = P("^-[cl]*a§z");

    /** Index of the word naming the builtin that runs, skipping precommand wrappers and their options. */
    private static int bashBuiltinIndex(BashState state) {
        int name = state.commandWordIndex;
        while (true) {
            String w = wd(state.words, name);
            String z = w == null ? "" : w;
            if (!(BASH_PRECOMMANDS.contains(z) || (state.context.dialect != Dialect.bash && ZSH_PRECOMMANDS.contains(z))))
                break;
            String precommand = state.words.get(name++);
            while (!precommand.equals("-") && wd(state.words, name) != null && state.words.get(name).startsWith("-")) {
                if (precommand.equals("exec") && find(P_EXEC_A, state.words.get(name))) name++;
                name++;
            }
        }
        return name;
    }

    private static final Pattern P_SET_K = P("^-[A-Za-z0-9]*k");
    private static final Pattern P_SET_O = P("^[-+][A-Za-z0-9]*o");
    private static final Pattern P_SETOPT_M = P("^-[A-Za-z0-9]*m");
    private static final Pattern P_SETOPT_NAME = P("^(?:no)?(?:globsubst|kshglob|promptsubst|promptvars|aliases)§z");
    private static final Pattern P_SETOPT_PREFIX = PI("^[-+][A-Za-z0-9]*?o");
    private static final Pattern P_CF = P("[CF]");

    private static void finishBashCommand(BashState state, boolean boundary, boolean newline) {
        finishBashWord(state);
        if (state.redirectTarget) state.invalid(IR);
        state.redirectTarget = false;
        if (state.compoundEnd && !state.words.isEmpty()) state.invalid(IS);
        int name = state.commandWordIndex;
        boolean inHeader = bashInHeader(state);
        if (name >= 0 && falsy(wd(state.words, name))) state.invalid(IS);
        Command owner = null;
        if (name >= 0 && !inHeader) {
            String resource = trimBlanks(sl(state.input, state.commandStart, state.wordEnd));
            Command command = new Command(resource, sl(state.words, name), sl(state.rawWords, name));
            String raw0 = wd(state.rawWords, 0);
            if (name == 0 && !state.hasRedirect && raw0 != null && BASH_DECLARATIONS.contains(raw0) && resource.startsWith(raw0))
                command.declaration = true;
            if (state.redirectWordCount != null && state.redirectWordCount < state.words.size())
                command.redirectWordCount = state.redirectWordCount - name;
            state.commands.add(command);
            int builtin = bashBuiltinIndex(state);
            String builtinName = wd(state.words, builtin);
            List<String> builtinArgs = sl(state.words, builtin + 1);
            if ("eval".equals(builtinName)) state.context.evalSink = true;
            if ("set".equals(builtinName)) {
                for (String w : builtinArgs)
                    if (find(P_SET_K, w) || w.equals("keyword")) {
                        state.invalid(DE);
                        break;
                    }
            }
            // Dash expands an alias defined earlier in the same script, which can name any command.
            if ("alias".equals(builtinName)) {
                for (String w : builtinArgs)
                    if (w.contains("=")) {
                        state.invalid(DE);
                        break;
                    }
            }
            // Zsh options such as globsubst, kshglob, and promptsubst enable evaluation on expansions and print -P.
            if (state.context.dialect != Dialect.bash && builtinName != null) {
                boolean setoptLike = builtinName.equals("setopt")
                        || builtinName.equals("unsetopt")
                        || (builtinName.equals("set") && anyMatch(builtinArgs, P_SET_O));
                boolean hit = builtinName.equals("emulate");
                if (!hit && setoptLike) {
                    for (String w : builtinArgs) {
                        String norm = P_SETOPT_PREFIX.matcher(w).replaceFirst("").toLowerCase(Locale.ROOT).replaceAll("[_-]", "");
                        if (find(P_SETOPT_M, w) || find(P_SETOPT_NAME, norm)) {
                            hit = true;
                            break;
                        }
                    }
                }
                if (hit) state.invalid(DE);
            }
            // Bash compgen -C and -F execute their argument immediately to generate completions.
            if (state.context.dialect != Dialect.zsh && "compgen".equals(builtinName)) {
                for (String w : builtinArgs)
                    if (w.startsWith("-") && find(P_CF, w)) {
                        state.invalid(DE);
                        break;
                    }
            }
            if (BASH_BINDING_BUILTINS.contains(builtinName == null ? "" : builtinName)) {
                for (BashHeredoc h : state.heredocs) h.binding = true;
            }
            owner = command;
        } else if (name < 0
                && !inHeader
                && state.commandStart != null
                && (state.hasFileRedirect || (state.hasRedirect && !state.compoundEnd))) {
            String rawSpan = sl(state.input, state.commandStart, state.wordEnd);
            int leading = 0;
            while (leading < rawSpan.length() && " \t\n".indexOf(rawSpan.charAt(leading)) >= 0) leading++;
            String resource = sl(rawSpan, leading);
            int e = resource.length();
            while (e > 0 && " \t\n".indexOf(resource.charAt(e - 1)) >= 0) e--;
            resource = resource.substring(0, e);
            if (!resource.isEmpty()) {
                int prefixEnd = state.redirectPrefixEnd != null
                        ? Math.max(1, Math.min(resource.length(), state.redirectPrefixEnd - state.commandStart - leading))
                        : resource.length();
                String prefixToken = sl(resource, 0, prefixEnd);
                Command command = new Command(resource, new ArrayList<>(List.of(prefixToken)), new ArrayList<>(List.of(prefixToken)));
                command.redirectPrefixEnd = prefixEnd;
                state.commands.add(command);
                owner = command;
            }
        }
        for (BashHeredoc heredoc : state.heredocs) {
            if (owner != null && newline && !heredoc.owned) {
                heredoc.command = owner;
                heredoc.start = state.commandStart;
            }
            heredoc.owned = true;
        }
        if (boundary && state.words.isEmpty() && !state.hasRedirect && !state.compoundEnd && !inHeader) state.invalid(IS);
        if (state.ampersandRedirectWords != null && state.words.size() > state.ampersandRedirectWords) state.invalid(IR);
        state.commands.addAll(state.nestedCommands);
        state.nestedCommands.clear();
        if (!inHeader && (!state.words.isEmpty() || state.hasRedirect)) bashStatement(state);
        state.words.clear();
        state.rawWords.clear();
        state.commandWordIndex = -1;
        state.commandStart = null;
        state.dupRedirect = false;
        state.hasRedirect = false;
        state.hasFileRedirect = false;
        state.redirectWordCount = null;
        state.redirectPrefixEnd = null;
        state.ampersandRedirectWords = null;
        state.compoundEnd = false;
        state.dangling = false;
    }

    private static void finishBashCommand(BashState state) {
        finishBashCommand(state, false, false);
    }

    private static boolean anyMatch(List<String> l, Pattern p) {
        for (String s : l) if (find(p, s)) return true;
        return false;
    }

    private static final Pattern P_IDENT = P("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern P_IDENT_PLUS = P("[A-Za-z_][A-Za-z0-9_]*§+?");
    private static final Pattern P_FD_PREFIX = P("(?:§d+|§{[A-Za-z_][A-Za-z0-9_]*§})");
    private static final Pattern P_UNIT_DOLLAR_NEXT = P("[A-Za-z_0-9@*#?$!-]");
    private static final Pattern P_ARRAY_PATTERN_END = P("[?*+@!]§z");
    private static final Pattern P_DOLLAR_BACKTICK = P("[$`]");

    private static BashResult scanBash(
            String input,
            int start,
            int depth,
            BashContext context,
            String close,
            List<BashHeredoc> heredocs,
            BashText outer) {
        if (depth > MAX_SUBSTITUTION_DEPTH || context.remaining < 0) return op(IS);
        BashState state = new BashState(input, context, start, heredocs, outer);
        for (int index = start; index < input.length(); index++) {
            if (--context.remaining < 0) return op(IS);
            char ch = input.charAt(index);
            // Line continuations are removed before tokens are read.
            if (ch == '\\' && at(input, index + 1) == '\n') {
                index++;
                continue;
            }
            if (!state.wordStarted) {
                state.wordStart = index;
                if (ch == ' ' || ch == '\t') continue;
                if (ch == '}'
                        && state.words.isEmpty()
                        && !state.redirectTarget
                        && ("}".equals(close) || "nofork".equals(close))
                        && state.structures.isEmpty()
                        && (heredocs != null || state.heredocs.isEmpty())
                        && ("nofork".equals(close) || testAt(BRACE_CLOSE_AHEAD_RE, input, index + 1) >= 0))
                    return closeBashList(state, index);
                if (ch == '}') return op(!state.structures.isEmpty() ? CC : IS);
                Object step = scanBashCommandStart(state, index, depth, context);
                if (step instanceof Opaque o) return o;
                if (step != null) {
                    index = (Integer) step;
                    continue;
                }
            }
            if (ch == '\\' && index + 1 >= input.length()) return op(OpaqueReason.UNTERMINATED_ESCAPE);
            if (!state.assignmentWord
                    && ("'\"\\".indexOf(ch) >= 0 || (ch == '$' && (at(input, index + 1) == '\'' || at(input, index + 1) == '"'))))
                state.assignmentHeadUnsafe = true;
            Structure top = state.top();
            boolean inCasePattern = top != null && top.phase.equals("pattern");
            // Elsewhere a parenthesized group inside a word is a Zsh glob qualifier, which can run code.
            boolean array = (ch == '=' || ch == '(')
                    && state.assignmentWord
                    && state.word.length() > 1
                    && state.word.endsWith("=")
                    && !state.word.endsWith("==")
                    && (state.commandWordIndex < 0
                            || BASH_ASSIGNMENT_DECLARATIONS.contains(String.valueOf(wd(state.rawWords, state.commandWordIndex))));
            if (ch == '=' && (!state.wordStarted || array) && at(input, index + 1) == '(') {
                Object end = scanBashNested(input, index + 2, depth, context, state.nestedCommands, ")", null);
                if (end instanceof Opaque o) return o;
                int e = (Integer) end;
                state.wordStarted = true;
                state.word += sl(input, index, e + 1);
                index = e;
                state.wordEnd = index + 1;
                continue;
            }
            Object unit = BASH_UNIT_STARTS.indexOf(ch) >= 0
                    ? scanBashUnit(
                            input,
                            index,
                            depth,
                            context,
                            state.nestedCommands,
                            Mode.WORD,
                            !state.assignmentWord
                                    && state.commandWordIndex >= 0
                                    && !BASH_DECLARATIONS.contains(String.valueOf(wd(state.rawWords, 0))),
                            state)
                    : null;
            if (unit instanceof Opaque o) return o;
            if (unit != null) {
                state.wordStarted = true;
                index = (Integer) unit;
                state.wordEnd = index + 1;
                continue;
            }
            if (ch == '['
                    && !inCasePattern
                    && !state.assignmentWord
                    && !state.assignmentHeadUnsafe
                    && state.commandWordIndex < 0
                    && full(P_IDENT, state.word)) {
                List<Command> subscript = new ArrayList<>();
                Object end = scanBashSubscript(input, index + 1, depth, context, subscript, SPAN_ASSIGNMENT_SUBSCRIPT, new BashText());
                if (end instanceof Opaque o) return o;
                int e = (Integer) end;
                Object assign = bashOperator(input, e + 1, new String[] {"+=", "="});
                if (assign instanceof Opaque o) return o;
                if (assign != null) {
                    // Dash has no arrays and word-splits unquoted expansions inside `name[subscript]=value`.
                    if (context.dialect == Dialect.posix && find(P_DOLLAR_BACKTICK, sl(input, index + 1, e)))
                        return op(IS);
                    state.nestedCommands.addAll(subscript);
                    state.assignmentWord = true;
                    state.word += sl(input, index, e + 1);
                    index = e;
                    state.wordEnd = index + 1;
                    continue;
                }
            }
            if (ch == '('
                    && (array || ((inCasePattern || context.dialect == Dialect.bash) && find(P_ARRAY_PATTERN_END, state.word)))) {
                String mode = array ? "array" : "pattern";
                Object end = scanBashArrayOrPattern(input, index, depth + 1, context, state.nestedCommands, mode);
                if (end instanceof Opaque o) return o;
                int e = (Integer) end;
                if (bashCrossesHeredoc(state, index, e)) return op(HD);
                // Zsh ends an array assignment at its closing parenthesis, so text right after it starts a command.
                if (array && e + 1 < input.length() && " \t\n;&|<>)".indexOf(input.charAt(e + 1)) < 0) return op(IS);
                state.wordStarted = true;
                state.word += sl(input, index, e + 1);
                index = e;
                state.wordEnd = index + 1;
                continue;
            }
            if (ch == '#' && !state.wordStarted) {
                int newline = input.indexOf('\n', index);
                if (newline == -1) break;
                index = newline - 1;
                continue;
            }
            if ("<>&|;\n".indexOf(ch) >= 0) {
                Object step = scanBashOperatorOrSeparator(state, index, depth, context);
                if (step instanceof Opaque o) return o;
                index = (Integer) step;
                continue;
            }
            if (inCasePattern && ch == ')') {
                finishBashWord(state);
                index--;
                continue;
            }
            if (ch == ')') {
                if (!")".equals(close) || !state.structures.isEmpty() || (heredocs == null && !state.heredocs.isEmpty()))
                    return op(CC);
                return closeBashList(state, index);
            }
            if (ch == '('
                    && context.dialect == Dialect.zsh
                    && state.wordStarted
                    && !inCasePattern
                    && testAt(ZSH_GLOB_QUALIFIER_RE, input, index) >= 0) {
                int e = testAt(ZSH_GLOB_QUALIFIER_RE, input, index) - 1;
                bashAppend(state, sl(input, index, e + 1));
                index = e;
                state.wordEnd = index + 1;
                continue;
            }
            if (ch == '(') return op(state.wordStarted ? DE : CC);
            if (isJsSpace(ch) && " \t\n".indexOf(ch) < 0) return op(IS);
            if (ch == ' ' || ch == '\t') {
                finishBashWord(state);
                continue;
            }
            state.wordStarted = true;
            if (ch == '=' && !state.assignmentWord && !state.assignmentHeadUnsafe && full(P_IDENT_PLUS, state.word))
                state.assignmentWord = true;
            bashAppend(state, String.valueOf(ch));
            state.wordEnd = index + 1;
        }

        if (close != null) return op(close.equals(")") ? CS : IS);
        if (!state.heredocs.isEmpty()) return op(HD);
        return closeBashList(state, input.length());
    }

    /** Steps return the last consumed index (Integer) or an Opaque. */
    private static Object scanBashOperatorOrSeparator(BashState state, int index, int depth, BashContext context) {
        String input = state.input;
        char ch = input.charAt(index);
        Object r = "<>&".indexOf(ch) >= 0 ? bashOperator(input, index, BASH_REDIRECTS) : null;
        if (r instanceof Opaque) return r;
        String redirect = (String) r;
        Structure caseHead = state.top();
        if (redirect != null && caseHead != null && caseHead.kind.equals("case") && !caseHead.phase.equals("body"))
            return op(IR);
        if (redirect != null) {
            state.hasRedirect = true;
            if (state.commandStart == null) state.commandStart = state.wordStart;
            if (state.redirectTarget) state.invalid(IR);
            boolean fdPrefix = state.wordStarted && !state.assignmentHeadUnsafe && full(P_FD_PREFIX, state.word);
            if (fdPrefix) {
                state.word = "";
                state.literal = "";
                state.output = "";
                state.wordStarted = false;
            }
            if (!fdPrefix) finishBashWord(state);
            if (redirect.startsWith("&") && context.dialect == Dialect.posix && state.ampersandRedirectWords == null)
                state.ampersandRedirectWords = state.words.size();
            if (state.redirectWordCount == null && state.commandWordIndex >= 0) state.redirectWordCount = state.words.size();
            if (redirect.equals("<<") || redirect.equals("<<-")) {
                BashHeredoc delimiter =
                        bashHeredocDelimiter(input, index + redirect.length(), redirect.equals("<<-"), context.dialect);
                if (delimiter == null) return op(IR);
                state.hasFileRedirect = true;
                if (state.redirectPrefixEnd == null)
                    state.redirectPrefixEnd = inc(" \t", at(input, index + redirect.length()))
                            ? index + redirect.length()
                            : delimiter.end + 1;
                state.heredocs.add(delimiter);
                state.wordEnd = delimiter.end + 1;
                state.redirectTarget = false;
                state.dupRedirect = false;
                return delimiter.end;
            }
            if (inc(" \t\n", at(input, index + redirect.length())) && state.redirectPrefixEnd == null)
                state.redirectPrefixEnd = index + redirect.length();
            state.redirectTarget = true;
            state.dupRedirect = redirect.equals("<&") || redirect.equals(">&");
            state.hereString = redirect.equals("<<<");
            return index + redirect.length() - 1;
        }
        Structure t = state.top();
        if (t != null && t.phase.equals("pattern") && ch == '|') {
            finishBashWord(state);
            return index - 1;
        }
        Structure structure = state.top();
        boolean caseBody = structure != null && structure.kind.equals("case") && structure.phase.equals("body");
        String[] operators = context.dialect == Dialect.zsh
                ? (caseBody ? ZSH_CASE_OPERATORS : ZSH_LIST_OPERATORS)
                : (caseBody ? BASH_CASE_OPERATORS : BASH_LIST_OPERATORS);
        Object o = bashOperator(input, index, operators);
        if (o instanceof Opaque) return o;
        String separator = o != null ? (String) o : String.valueOf(ch);
        if (caseBody && separator.startsWith(";") && separator.length() > 1) {
            if (!endBashList(state)) return op(IS);
            structure.phase = "pattern";
            structure.patternStarted = false;
            return index + separator.length() - 1;
        }
        if (structure != null && structure.kind.equals("case") && (structure.phase.equals("header") || structure.phase.equals("pattern"))) {
            if (!separator.equals("\n")) return op(CC);
            if (structure.phase.equals("pattern") && (state.wordStarted || !state.words.isEmpty())) return op(CC);
            finishBashWord(state);
            return readBashHeredocs(state, index, depth, context);
        }
        if (structure != null
                && (structure.kind.equals("for") || structure.kind.equals("repeat"))
                && (structure.phase.equals("header") || structure.phase.equals("do"))) {
            if (!separator.equals(";") && !separator.equals("\n")) return op(CC);
            if (structure.phase.equals("header") && !structure.sawIn && !state.wordStarted && state.words.isEmpty())
                return op(CC);
        }
        if (separator.equals("\n") && !pending(state)) return readBashHeredocs(state, index, depth, context);
        if (separator.equals(";") && context.dialect == Dialect.zsh && !pending(state) && !state.dangling) return index;
        finishBashCommand(state, true, separator.equals("\n"));
        if (structure != null && structure.kind.equals("for") && structure.phase.equals("header")) structure.phase = "do";
        state.dangling = !(separator.equals(";")
                || separator.equals("\n")
                || (separator.startsWith("&") && !separator.equals("&&")));
        // Reprocess the newline to read pending heredoc bodies.
        if (separator.equals("\n") && !state.heredocs.isEmpty()) return index - 1;
        return index + separator.length() - 1;
    }

    private static List<Object> bashCommandKey(Command command) {
        return List.of(command.resource, List.copyOf(command.words));
    }

    /** Reads the pending heredoc bodies after the newline at index and returns the last index they cover. */
    private static Object readBashHeredocs(BashState state, int index, int depth, BashContext context) {
        int end = index;
        List<BashHeredoc> pendingDocs = new ArrayList<>(state.heredocs);
        state.heredocs.clear();
        for (BashHeredoc heredoc : pendingDocs) {
            HeredocBody body = bashHeredoc(state.input, end + 1, heredoc);
            if (body == null) return op(HD);
            if (heredoc.command != null) heredoc.command.resource = jsTrim(sl(state.input, heredoc.start, body.end()));
            BashText text = heredoc.quoted ? new BashText(body.source(), body.source(), "") : bashText();
            if (!heredoc.quoted) {
                Object expansion = scanBashSpan(body.source(), 0, depth, context, state.commands, SPAN_HEREDOC, true, text);
                if (expansion instanceof Opaque) return expansion;
            }
            if (heredoc.binding) bashEvaluatesExpansion(text, "deferred", context);
            end = body.end();
        }
        return end;
    }

    /** Whether a construct read as one unit holds a newline token that would start pending heredoc bodies. */
    private static boolean bashCrossesHeredoc(BashState state, int start, int end) {
        return !state.heredocs.isEmpty() && sl(state.input, start, end).contains("\n");
    }

    private static Object scanBashCommandStart(BashState state, int index, int depth, BashContext context) {
        String input = state.input;
        char ch = input.charAt(index);
        Structure structure = state.top();
        if (structure != null && structure.phase.equals("pattern") && !structure.patternStarted && state.words.isEmpty() && ch == '(') {
            structure.patternStarted = true;
            return index;
        }
        if (structure != null && structure.phase.equals("pattern") && ch == '|') {
            if (state.words.isEmpty()) return op(CC);
            finishBashWord(state);
            structure.patternStarted = true;
            return index;
        }
        if (structure != null && structure.phase.equals("pattern") && ch == ')') {
            if (state.words.isEmpty()) return op(CC);
            finishBashCommand(state);
            structure.phase = "body";
            structure.count = 0;
            return index;
        }
        if (structure != null && structure.kind.equals("for") && structure.phase.equals("header") && ch == '(' && at(input, index + 1) != '(') {
            Object end = scanBashArrayOrPattern(input, index, depth + 1, context, state.nestedCommands, "array");
            if (end instanceof Opaque) return end;
            int e = (Integer) end;
            if (bashCrossesHeredoc(state, index, e)) return op(HD);
            finishBashCommand(state);
            // Zsh permits a sublist or brace group directly after the value list, without do/done.
            structure.phase = "do";
            structure.parenthesized = true;
            if (testAt(DO_AHEAD_RE, input, e + 1) < 0) state.structures.remove(state.structures.size() - 1);
            return e;
        }
        if (structure != null && structure.kind.equals("repeat") && structure.phase.equals("do") && ch != '\n' && ch != '#' && ch != ';') {
            Matcher tm = matchAt(TOKEN_RE, input, index);
            if (tm == null || !tm.group().equals("do")) state.structures.remove(state.structures.size() - 1);
        }
        Object keywordStep = scanBashKeyword(state, index, depth, context);
        if (keywordStep != null) return keywordStep;
        if (structure != null && structure.kind.equals("for") && structure.phase.equals("do") && ch != '\n' && ch != '#' && ch != ';') {
            if (ch != '{' || testAt(SPACE_CONTINUATION_AHEAD_RE, input, index + 1) < 0) return op(CC);
            state.structures.remove(state.structures.size() - 1);
        }
        boolean atStart = atCommandStart(state);
        int functionHead = atStart && ch == '(' ? bashFunctionHeadLength(input, index) : 0;
        if (functionHead != 0) return index + functionHead - 1;
        if (atStart && ch == '!') {
            if (testAt(NEGATION_AHEAD_RE, input, index + 1) >= 0) return index;
        }
        boolean forHeader = structure != null && structure.kind.equals("for") && structure.phase.equals("header");
        Object compoundOpen = (atStart || forHeader) && "([".indexOf(ch) >= 0 ? bashOperator(input, index, new String[] {"((", "[["}) : null;
        if (compoundOpen instanceof Opaque) return compoundOpen;
        if ("((".equals(compoundOpen)) {
            if (forHeader && !state.words.isEmpty()) return op(CC);
            BashSpan span = forHeader ? SPAN_FOR_ARITHMETIC : SPAN_ARITHMETIC;
            Object end = scanBashArithmetic(input, index + 2, depth, context, state.commands, span);
            if (end instanceof Integer ei) {
                int e = ei;
                if (bashCrossesHeredoc(state, index, e)) return op(HD);
                if (!forHeader && context.dialect == Dialect.posix) {
                    // Dash reads `((` as two nested subshells, so posix reports both readings.
                    BashResult subshells = scanBash(input, index + 1, depth + 1, context, ")", null, null);
                    if (subshells instanceof Opaque so) return so;
                    BashScanned ss = (BashScanned) subshells;
                    if (ss.end() != e) return op(CC);
                    Set<List<Object>> seen = new HashSet<>();
                    for (Command c : state.commands) seen.add(bashCommandKey(c));
                    for (Command c : ss.commands()) if (!seen.contains(bashCommandKey(c))) state.commands.add(c);
                }
                if (forHeader) {
                    structure.phase = "do";
                    structure.sawIn = true;
                }
                if (!forHeader) {
                    bashStatement(state);
                    state.compoundEnd = true;
                }
                return e;
            }
            if (end != null) return end;
            if (forHeader) return op(IS);
        }
        if (atStart && (ch == '(' || (ch == '{' && testAt(SPACE_CONTINUATION_AHEAD_RE, input, index + 1) >= 0))) {
            BashResult group = scanBash(input, index + 1, depth + 1, context, ch == '{' ? "}" : ")", state.heredocs, null);
            if (group instanceof Opaque go) return go;
            BashScanned g = (BashScanned) group;
            if (jsTrim(sl(input, index + 1, g.end())).isEmpty()) return op(IS);
            state.commands.addAll(g.commands());
            bashStatement(state);
            state.compoundEnd = true;
            return g.end();
        }
        if (atStart && "[[".equals(compoundOpen) && testAt(SPACE_CONTINUATION_AHEAD_RE, input, index + 2) >= 0) {
            Object end = scanBashConditional(input, index + 2, depth, context, state.commands);
            if (end instanceof Opaque) return end;
            int e = (Integer) end;
            if (bashCrossesHeredoc(state, index, e)) return op(HD);
            bashStatement(state);
            state.compoundEnd = true;
            return e;
        }
        return null;
    }

    private static final Set<String> TERMINATORS = Set.of("then", "elif", "else", "fi", "do", "done", "esac");
    private static final Set<String> LOOP_KINDS = Set.of("for", "while", "until", "repeat");

    private static Object scanBashKeyword(BashState state, int index, int depth, BashContext context) {
        String input = state.input;
        char ch = input.charAt(index);
        if (!((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == '_')) return null;
        Structure structure = state.top();
        Matcher tm = matchAt(TOKEN_RE, input, index);
        String token = tm == null ? null : tm.group();
        int end = index + (token == null ? 0 : token.length()) - 1;
        if (structure != null && structure.kind.equals("case") && structure.phase.equals("header") && "in".equals(token)) {
            if (state.words.size() != 1 || state.hasRedirect) return op(CC);
            finishBashCommand(state);
            structure.phase = "pattern";
            structure.patternStarted = false;
            return end;
        }
        if (structure != null
                && structure.kind.equals("for")
                && (structure.phase.equals("header") || structure.phase.equals("do"))
                && !structure.sawIn
                && !structure.parenthesized
                && "in".equals(token)
                && (structure.phase.equals("do") || state.words.size() >= 1)) {
            structure.sawIn = true;
            structure.phase = "header";
            return end;
        }
        if (structure != null && structure.phase.equals("pattern") && !structure.patternStarted && state.words.isEmpty() && "esac".equals(token)) {
            state.structures.remove(state.structures.size() - 1);
            bashStatement(state);
            state.compoundEnd = true;
            return end;
        }
        // POSIX `for name do` omits the in list.
        if (structure != null
                && structure.kind.equals("for")
                && structure.phase.equals("header")
                && !structure.sawIn
                && state.words.size() == 1
                && !state.hasRedirect
                && "do".equals(token)) {
            finishBashCommand(state);
            structure.phase = "do";
        }
        boolean inHeader = bashInHeader(state);
        if (token != null
                && TERMINATORS.contains(token)
                && state.words.isEmpty()
                && !state.redirectTarget
                && (!inHeader || (token.equals("do") && structure != null && structure.phase.equals("do")))) {
            // Bash and Dash read a reserved word after a redirect as a command word, while Zsh reads a keyword.
            if ((state.hasRedirect && context.dialect != Dialect.zsh) || !endBashList(state) || structure == null) return op(CC);
            if (token.equals("then")) {
                if (!structure.kind.equals("if") || !structure.phase.equals("condition") || structure.count == 0) return op(CC);
                structure.phase = "body";
                structure.count = 0;
                return end;
            }
            if (token.equals("elif") || token.equals("else")) {
                if (!structure.kind.equals("if") || !structure.phase.equals("body") || structure.count == 0 || structure.sawElse)
                    return op(CC);
                structure.phase = token.equals("elif") ? "condition" : "body";
                structure.sawElse = token.equals("else");
                structure.count = 0;
                return end;
            }
            if (token.equals("do")) {
                if (!LOOP_KINDS.contains(structure.kind)
                        || !(structure.phase.equals("condition") || structure.phase.equals("do"))
                        || (!structure.kind.equals("for") && !structure.kind.equals("repeat") && structure.count == 0))
                    return op(CC);
                structure.phase = "body";
                structure.count = 0;
                return end;
            }
            if ((token.equals("fi") && (!structure.kind.equals("if") || !structure.phase.equals("body") || structure.count == 0))
                    || (token.equals("done")
                            && (!LOOP_KINDS.contains(structure.kind) || !structure.phase.equals("body") || structure.count == 0))
                    || (token.equals("esac") && (!structure.kind.equals("case") || structure.phase.equals("header"))))
                return op(CC);
            state.structures.remove(state.structures.size() - 1);
            bashStatement(state);
            state.compoundEnd = true;
            return end;
        }
        if (!atCommandStart(state)) return null;
        int definitionLength = bashFunctionHeadLength(input, index);
        if (definitionLength > 0) return index + definitionLength - 1;
        if ("if".equals(token)
                || "while".equals(token)
                || "until".equals(token)
                || "for".equals(token)
                || "select".equals(token)
                || "case".equals(token)
                || ("repeat".equals(token) && context.dialect != Dialect.bash)) {
            if (depth + state.structures.size() >= MAX_SUBSTITUTION_DEPTH) return op(CC);
            state.structures.add(new Structure(
                    token.equals("select") ? "for" : token,
                    (token.equals("for") || token.equals("select") || token.equals("case") || token.equals("repeat")) ? "header" : "condition"));
            // The compound command itself satisfies a preceding list operator.
            state.dangling = false;
            return end;
        }
        Pattern prefix = "coproc".equals(token) ? COPROC_AHEAD_RE : "time".equals(token) ? TIME_AHEAD_RE : null;
        Matcher pm = prefix == null ? null : matchAt(prefix, input, index);
        if (pm != null && !pm.group().isEmpty()) return index + pm.group().length() - 1;
        return null;
    }

    private static int bashFunctionHeadLength(String input, int start) {
        Matcher head = matchAt(FUNCTION_HEAD_RE, input, start);
        if (head == null) return 0;
        String g1 = head.group(1), g2 = head.group(2), g3 = head.group(3), g4 = head.group(4);
        boolean reject = !falsy(g1) ? falsy(g2) : (falsy(g3) || BASH_NON_FUNCTION_KEYWORDS.contains(g2 == null ? "" : g2));
        if (reject) return 0;
        // Blanks, comments, and newlines before the body stay for the caller, where newlines start heredoc bodies.
        return testAt(FUNCTION_BODY_RE, input, start + head.group().length()) >= 0 ? head.group().length() - g4.length() : 0;
    }

    /** Scans one quoting or expansion unit at index. Returns the unit's last index, an Opaque, or null for ordinary text. */
    private static Object scanBashUnit(
            String input,
            int index,
            int depth,
            BashContext context,
            List<Command> commands,
            Mode mode,
            boolean allowBracket,
            BashText text) {
        char ch = input.charAt(index);
        int nextI = at(input, index + 1);
        char next = nextI < 0 ? '\0' : (char) nextI;
        if (ch == '\\') {
            if (mode == Mode.QUOTED && "$`\"\\\n".indexOf(next) < 0) return null;
            if (text != null && next != '\n') bashAppend(text, sl(input, index + 1, index + 2));
            return index + 1;
        }
        if (ch == '$' && context.dialect != Dialect.bash && zshEvaluates(input, index)) return op(DE);
        if (ch == '$'
                && context.dialect != Dialect.bash
                && (mode == Mode.WORD || mode == Mode.QUOTED)
                && testAt(ZSH_SUBSCRIPT_RE, input, index) >= 0) {
            int bracket = testAt(ZSH_SUBSCRIPT_RE, input, index);
            BashText subscript = bashText();
            BashSpan span = mode == Mode.QUOTED ? SPAN_QUOTED_SUBSCRIPT : SPAN_SUBSCRIPT;
            Object end = scanBashSubscript(input, bracket, depth, context, commands, span, subscript);
            if (end instanceof Opaque) return end;
            if (text != null) text.word += sl(input, index, bracket) + subscript.word + "]";
            return end;
        }
        Object openerO = ch == '$'
                ? bashOperator(input, index, new String[] {"$$", "$((", "$(", "${", "$[", "$'", "$\""})
                : mode == Mode.WORD && (ch == '<' || ch == '>') ? bashOperator(input, index, new String[] {ch + "("}) : null;
        if (openerO instanceof Opaque) return openerO;
        String opener = (String) openerO;
        if ("$$".equals(opener)) {
            int quoteStart = lcEnd(input, index + 2);
            if (at(input, quoteStart) == '\'') {
                int nextQuote = input.indexOf('\'', quoteStart + 1);
                if (nextQuote < 0) return op(OpaqueReason.UNTERMINATED_QUOTE);
                // Zsh and Bash 3.2 inside ${...} can parse $$'...' with ANSI-C escapes while Bash 5/Dash treat $$ as PID.
                if (sl(input, quoteStart + 1, nextQuote).contains("\\") && input.indexOf('\'', nextQuote + 1) >= 0)
                    return op(OpaqueReason.UNTERMINATED_QUOTE);
            }
            if (text != null) text.word += "$$";
            return index + 1;
        }
        if (mode == Mode.WORD && "$'".equals(opener)) {
            Object q = bashAnsiQuote(input, index + 1, context.dialect, true);
            if (q instanceof Opaque) return q;
            AnsiQuote quote = (AnsiQuote) q;
            int firstQuote = input.indexOf('\'', index + 2);
            // Dash does not support $'...' and closes the single-quoted span at the first `'`, even after `\`.
            if (quote.end() != firstQuote
                    && ((context.dialect != Dialect.bash && index >= 2 && input.charAt(index - 2) == '$')
                            || (context.dialect == Dialect.posix
                                    && (input.indexOf('\'', firstQuote + 1) < quote.end()
                                            || find(P("[#\"§n]|§§'"), sl(input, firstQuote + 1))))))
                return op(OpaqueReason.UNTERMINATED_QUOTE);
            if (text != null) bashAppend(text, quote.value());
            return quote.end();
        }
        if (mode == Mode.ARITHMETIC && "$'".equals(opener)) {
            Object q = bashAnsiQuote(input, index + 1, context.dialect, true);
            if (q instanceof Opaque
                    || ((AnsiQuote) q).end() != input.indexOf('\'', index + 2)
                    || find(P("[()§[§];\"}]"), ((AnsiQuote) q).value()))
                return op(IS);
            AnsiQuote quote = (AnsiQuote) q;
            if (text != null) bashAppend(text, quote.value());
            return scanBashSpan(input, index + 2, depth, context, commands, SPAN_ARITHMETIC_QUOTE, allowBracket, text);
        }
        if (mode == Mode.WORD && ch == '\'') {
            int end = input.indexOf('\'', index + 1);
            if (end < 0) return op(OpaqueReason.UNTERMINATED_QUOTE);
            if (text != null) bashAppend(text, sl(input, index + 1, end));
            return end;
        }
        if (mode == Mode.ARITHMETIC && ch == '\'')
            return scanBashSpan(input, index + 1, depth, context, commands, SPAN_ARITHMETIC_QUOTE, allowBracket, text);
        if (mode == Mode.WORD && "$\"".equals(opener))
            return scanBashSpan(input, index + 2, depth, context, commands, SPAN_DOUBLE, allowBracket, text);
        if (mode != Mode.QUOTED && ch == '"') {
            BashSpan span = mode == Mode.ARITHMETIC ? SPAN_ARITHMETIC_DOUBLE : SPAN_DOUBLE;
            return scanBashSpan(input, index + 1, depth, context, commands, span, allowBracket, text);
        }
        Object end;
        if ("<(".equals(opener) || ">(".equals(opener))
            end = scanBashNested(input, index + 2, depth, context, commands, ")", null);
        else if ((opener != null && !opener.equals("$'") && !opener.equals("$\"")) || ch == '`')
            end = scanBashDollarOrBacktick(input, index, depth, context, commands, mode != Mode.WORD, allowBracket, text);
        else end = null;
        if (end == null && ch == '$' && find(P_UNIT_DOLLAR_NEXT, String.valueOf(next))) {
            if (text != null) text.word += "$";
            return index;
        }
        if (text != null && end instanceof Integer e) text.word += sl(input, index, e + 1);
        return end;
    }

    /**
     * Zsh flag groups such as ${(e)name} evaluate a value, and a modifier run with ~, such as $^~name or
     * ${(f)~name}, globs it, which can run glob qualifier code.
     */
    private static boolean zshEvaluates(String input, int index) {
        int at = index + 1;
        if (input.startsWith("{\\\n", at)) return true;
        if (at(input, at) == '{' && at(input, at + 1) == '(') {
            int e = testAt(ZSH_SAFE_FLAGS_RE, input, index);
            if (e < 0) return true;
            at = e;
        }
        if (at(input, at) == '{') at++;
        return testAt(ZSH_GLOB_MODIFIER_RE, input, at) >= 0;
    }

    private static void bashAppend(BashText text, String value) {
        text.word += value;
        text.literal += value;
    }

    private static final Pattern P_LIT_OPEN = P("[({`]");

    /**
     * Arithmetic evaluation expands `name[subscript]` again, so a literal expansion in text the shell evaluates as
     * arithmetic can run. See upstream for the full rationale.
     */
    private static boolean bashEvaluatesExpansion(BashText text, String evaluation, BashContext context) {
        String combined = text.literal + " " + text.output;
        boolean hasExpansion = find(BASH_EXPANSION_RE, combined);
        // Escapes reach the value through $'...' or a substitution's printf, echo -e, or tr.
        boolean hasEscape = find(BASH_ESCAPE_RE, combined);
        if (hasExpansion || hasEscape || find(P_DOLLAR_BACKTICK, text.literal)) context.boundDollar = true;
        if (hasExpansion || hasEscape || find(P_LIT_OPEN, text.literal)) context.boundOpen = true;
        // A substitution's output can hold `[` that the script never spells (printf '\x5b', tr, base64 -d).
        if (hasExpansion || hasEscape || !jsTrim(text.output).isEmpty() || combined.contains("[")) context.boundBracket = true;
        if (evaluation.equals("deferred")) return false;
        if (text.word.contains("[") || combined.contains("[")) context.sinkBracket = true;
        if (evaluation.equals("arithmetic")
                ? find(ARITH_SINK_RE, text.word)
                : text.word.contains("$") || combined.contains("["))
            context.variableSink = true;
        if (evaluation.equals("arithmetic")) return hasExpansion;
        return combined.contains("[") && hasExpansion;
    }

    private static BashText bashText() {
        return new BashText();
    }

    /** Scans a subscript after its `[`; indexed arrays evaluate it as arithmetic. */
    private static Object scanBashSubscript(
            String input, int start, int depth, BashContext context, List<Command> commands, BashSpan span, BashText text) {
        Object end = scanBashSpan(input, start, depth, context, commands, span, false, text);
        if (end instanceof Integer) {
            context.sinkBracket = true;
            if (bashEvaluatesExpansion(text, "arithmetic", context)) return op(DE);
        }
        return end;
    }

    private static Object scanBashSubscript(String input, int start, int depth, BashContext context, List<Command> commands) {
        return scanBashSubscript(input, start, depth, context, commands, SPAN_SUBSCRIPT, bashText());
    }

    private static final Pattern P_DIGIT_OR_DOLLAR = P("[§d$]");

    /** Scans to the span's unnested close character and returns its index; a span without one runs to the end. */
    private static Object scanBashSpan(
            String input,
            int start,
            int depth,
            BashContext context,
            List<Command> commands,
            BashSpan span,
            boolean allowBracket,
            BashText text) {
        int nesting = 0;
        for (int index = start; index < input.length(); index++) {
            if (--context.remaining < 0) return op(IS);
            char ch = input.charAt(index);
            if (ch == span.close() && nesting == 0) return index;
            // A `#` after a digit is a base prefix, and after `$` the parameter $#.
            if (span.reject().indexOf(ch) >= 0 && !(ch == '#' && (isDigit(at(input, index - 1)) || at(input, index - 1) == '$')))
                return op(IS);
            if (ch == span.open() && ++nesting + depth > MAX_SUBSTITUTION_DEPTH) return op(IS);
            if (ch == span.close()) nesting--;
            Object unit = ch == span.open() || ch == span.close()
                    ? null
                    : scanBashUnit(input, index, depth, context, commands, span.mode(), allowBracket, text);
            if (unit instanceof Opaque) return unit;
            if (unit != null) index = (Integer) unit;
            else if (ch == '\\' && (at(input, index + 1) == span.open() || at(input, index + 1) == span.close())) {
                if (text != null) bashAppend(text, sl(input, index, index + 2));
                index++;
            } else if (text != null) bashAppend(text, String.valueOf(ch));
        }
        return span.close() >= 0 ? op(OpaqueReason.UNTERMINATED_QUOTE) : (Object) input.length();
    }

    /** Scans a nested list such as a command or process substitution and returns its closing index. */
    private static Object scanBashNested(
            String input, int start, int depth, BashContext context, List<Command> commands, String close, BashText text) {
        BashResult nested = scanBash(input, start, depth + 1, context, close, null, text);
        if (nested instanceof Opaque o) return o;
        BashScanned n = (BashScanned) nested;
        commands.addAll(n.commands());
        return n.end();
    }

    /** Returns the first listed operator at index (String), an Opaque, or null. */
    private static Object bashOperator(String input, int index, String[] operators) {
        StringBuilder text = new StringBuilder();
        for (int cursor = index; text.length() < 3 && cursor < input.length(); cursor++) {
            if (input.startsWith("\\\n", cursor)) cursor++;
            else text.append(input.charAt(cursor));
        }
        String t = text.toString();
        String operator = null;
        for (String c : operators)
            if (t.startsWith(c)) {
                operator = c;
                break;
            }
        if (operator != null && !input.startsWith(operator, index)) return op(IS);
        return operator;
    }

    private static final Pattern P_INDIRECT = P("^(?:§§§n)*!");

    private static Object scanBashDollarOrBacktick(
            String input,
            int start,
            int depth,
            BashContext context,
            List<Command> commands,
            boolean quoted,
            boolean allowBracket,
            BashText text) {
        if (depth >= MAX_SUBSTITUTION_DEPTH) return op(CS);
        if (input.charAt(start) == '`') return scanBashBacktick(input, start, depth + 1, context, commands, quoted, text);
        if (input.startsWith("$((", start)) {
            Object end = scanBashArithmetic(input, start + 3, depth + 1, context, commands, SPAN_ARITHMETIC);
            if (end != null) return end;
        }
        if (input.startsWith("$(", start)) return scanBashNested(input, start + 2, depth, context, commands, ")", text);
        Matcher nofork = matchAt(NOFORK_OPEN_RE, input, start);
        if (nofork != null) return scanBashNested(input, start + nofork.group().length(), depth, context, commands, "nofork", text);
        if (input.startsWith("${", start)) {
            // Literal text in parameter words reaches the enclosing word's value.
            BashText parameter = bashText();
            Object end = scanBashParameter(input, start + 2, depth + 1, context, commands, quoted, parameter);
            // ${!name} and Zsh ${(P)name} evaluate the subscript in the referenced name.
            boolean indirect = find(P_INDIRECT, sl(input, start + 2));
            if (!indirect && context.dialect != Dialect.bash && at(input, start + 2) == '(') {
                int fe = testAt(ZSH_SAFE_FLAGS_RE, input, start);
                if (fe >= 0)
                    indirect = ZSH_QUOTED_FLAG_ARG_RE.matcher(sl(input, start + 3, fe - 1)).replaceAll("").contains("P");
            }
            if (indirect) {
                context.variableSink = true;
                if (bashEvaluatesExpansion(parameter, "binding", context)) return op(DE);
            }
            if (text != null) {
                text.literal += parameter.literal;
                text.output += parameter.output;
            }
            return end;
        }
        // Dash leaves `$[` literal, which splits words differently; Bash and Zsh always read arithmetic.
        if (!allowBracket && context.dialect == Dialect.posix) return op(CS);
        BashText expression = bashText();
        Object end = scanBashSpan(input, start + 2, depth + 1, context, commands, SPAN_BRACKET_ARITHMETIC, true, expression);
        if (end instanceof Integer && bashEvaluatesExpansion(expression, "arithmetic", context)) return op(DE);
        return end;
    }

    /**
     * Scans the text of ((...)) after its opening parentheses. Returns null when the text closes with a single
     * parenthesis, which makes it a nested subshell instead.
     */
    private static Object scanBashArithmetic(
            String input, int start, int depth, BashContext context, List<Command> commands, BashSpan span) {
        List<Command> arithmetic = new ArrayList<>();
        BashText text = bashText();
        Object endO = scanBashSpan(input, start, depth, context, arithmetic, span, true, text);
        if (endO instanceof Opaque) return op(IS);
        int end = (Integer) endO;
        Object close = bashOperator(input, end, new String[] {"))"});
        if (close instanceof Opaque) return close;
        if (close == null) return null;
        if (bashEvaluatesExpansion(text, "arithmetic", context)) return op(DE);
        commands.addAll(arithmetic);
        return end + 1;
    }

    private static Object scanBashBacktick(
            String input, int start, int depth, BashContext context, List<Command> commands, boolean quoted, BashText text) {
        StringBuilder source = new StringBuilder();
        for (int index = start + 1; index < input.length(); index++) {
            if (--context.remaining < 0) return op(IS);
            if (input.charAt(index) == '`') {
                BashResult inner = scanBash(source.toString(), 0, depth, context, null, null, text);
                if (inner instanceof Opaque) return op(CS);
                commands.addAll(((BashScanned) inner).commands());
                return index;
            }
            int ni = at(input, index + 1);
            char next = ni < 0 ? '\0' : (char) ni;
            if (input.charAt(index) == '\\' && ("$`\\\n".indexOf(next) >= 0 || (quoted && next == '"'))) {
                index++;
                if (next != '\n') source.append(next);
                continue;
            }
            source.append(input.charAt(index));
        }
        return op(CS);
    }

    private static final Pattern P_NULLCMD = P("^(?:READ)?NULLCMD§z");
    private static final Pattern P_ZSH_PARAM_NAMES = P("^(?:(?:dis_)?(?:functions|[gs]?aliases)|options|commands)§z");

    private static Object scanBashParameter(
            String input, int start, int depth, BashContext context, List<Command> commands, boolean quoted, BashText text) {
        int nameStart = testAt(PARAMETER_PREFIX_RE, input, start);
        if (nameStart < 0) nameStart = start;
        // The operands of ${name:offset:length} are arithmetic, and ${name:=word} or ${name=word} binds a variable.
        int colon = testAt(PARAMETER_NAME_RE, input, nameStart);
        String name = colon > nameStart ? sl(input, nameStart, colon).replace("\\\n", "") : "";
        if (context.dialect != Dialect.bash
                && (full(P_NULLCMD, name) || (find(P_ZSH_PARAM_NAMES, name) && inc("[=:", at(input, colon)))))
            return op(DE);
        if (name.equals("PS4")) context.evalSink = true;
        String evaluation = null;
        int wordOffset = 0;
        int literalOffset = 0;
        for (int index = start; index < input.length(); index++) {
            if (--context.remaining < 0) return op(IS);
            char ch = input.charAt(index);
            if (ch == '}') {
                if (evaluation != null
                        && bashEvaluatesExpansion(
                                new BashText(sl(text.word, wordOffset), sl(text.literal, literalOffset), text.output),
                                evaluation,
                                context)) return op(DE);
                return index;
            }
            if (index == colon && evaluation == null) {
                if (ch == ':' && !inc("-=?+", at(input, index + 1))) evaluation = "arithmetic";
                if (ch == '=' || (ch == ':' && at(input, index + 1) == '=')) evaluation = "deferred";
                if (evaluation != null) {
                    wordOffset = text.word.length();
                    literalOffset = text.literal.length();
                }
            }
            // Bash ${name@P} evaluates the value as prompt text.
            if (ch == '@') {
                if (testAt(PARAMETER_PROMPT_RE, input, index) >= 0) return op(DE);
            }
            // Zsh globs an unquoted parameter's words, where a parenthesized group can be a glob qualifier.
            if (!quoted && context.dialect != Dialect.bash && ch == '(' && index > start) return op(DE);
            if (quoted && ch == '\'' && at(input, index - 1) == '$') {
                Object ansi = bashAnsiQuote(input, index, context.dialect, true);
                if (ansi instanceof Opaque) return ansi;
                text.literal += ((AnsiQuote) ansi).value();
            }
            boolean subscript = index == colon && ch == '[';
            Object unit = subscript
                    ? scanBashSubscript(input, index + 1, depth, context, commands)
                    : quoted && ch == '\''
                            ? scanBashSpan(input, index + 1, depth, context, commands, SPAN_PARAMETER_QUOTE, false, text)
                            : quoted && ch == '"'
                                    ? scanBashSpan(input, index + 1, depth, context, commands, SPAN_DOUBLE, false, text)
                                    : scanBashUnit(input, index, depth, context, commands, quoted ? Mode.QUOTED : Mode.WORD, false, text);
            if (unit instanceof Opaque) return unit;
            // Bash 3.2 ends a double-quoted parameter at an unquoted `}` inside `$(...)`.
            if (quoted && unit != null && input.startsWith("$(", index) && sl(input, index, (Integer) unit + 1).contains("}"))
                return op(CS);
            if (subscript || (index == nameStart && input.startsWith("${", index) && unit != null))
                colon = lcEnd(input, (Integer) unit + 1);
            if (unit != null) index = (Integer) unit;
            else bashAppend(text, String.valueOf(ch));
        }
        return op(CS);
    }

    private static final class Cond {
        final List<BashText> words = new ArrayList<>();
        BashText text = bashText();
        boolean hasWord;

        void flush() {
            if (!hasWord) return;
            words.add(text);
            text = bashText();
            hasWord = false;
        }
    }

    private static Object scanBashConditional(String input, int start, int depth, BashContext context, List<Command> commands) {
        Cond c = new Cond();
        boolean wordStarted = false;
        int parenDepth = 0;
        int patternParenDepth = 0;
        for (int index = start; index < input.length(); index++) {
            if (--context.remaining < 0) return op(IS);
            char ch = input.charAt(index);
            if (ch == '\\' && at(input, index + 1) == '\n') {
                index++;
                continue;
            }
            if (!wordStarted) c.flush();
            Object close = !wordStarted && ch == ']' ? bashOperator(input, index, new String[] {"]]"}) : null;
            if (close instanceof Opaque) return close;
            if (close != null) {
                if (testAt(BRACE_CLOSE_AHEAD_RE, input, index + 2) >= 0) {
                    if (parenDepth != 0) return op(IS);
                    // -v names a variable, -t in Zsh evaluates the descriptor, and arithmetic comparisons evaluate both operands.
                    boolean evaluated = false;
                    for (int at = 0; at < c.words.size(); at++) {
                        BashText word = c.words.get(at);
                        String prev = at > 0 ? c.words.get(at - 1).word : null;
                        String nxt = at + 1 < c.words.size() ? c.words.get(at + 1).word : null;
                        if (("-v".equals(prev) && bashEvaluatesExpansion(word, "binding", context))
                                || (((context.dialect != Dialect.bash && "-t".equals(prev))
                                                || BASH_ARITHMETIC_COMPARISONS.contains(prev == null ? "" : prev)
                                                || BASH_ARITHMETIC_COMPARISONS.contains(nxt == null ? "" : nxt))
                                        && bashEvaluatesExpansion(word, "arithmetic", context))) {
                            evaluated = true;
                            break;
                        }
                    }
                    if (evaluated) return op(DE);
                    return index + 1;
                }
            }
            if (!wordStarted && ch == '#') {
                int newline = input.indexOf('\n', index);
                if (newline < 0) return op(IS);
                index = newline;
                continue;
            }
            if (ch == ' ' || ch == '\t' || ch == '\n') {
                if (patternParenDepth == 0) wordStarted = false;
                continue;
            }
            if (ch == ';') return op(IS);
            if (ch == '(' || ch == ')') {
                if (ch == ')' && parenDepth == 0) return op(IS);
                String lastWord = c.words.isEmpty() ? "" : c.words.get(c.words.size() - 1).word;
                boolean inPattern = patternParenDepth > 0
                        || (ch == '(' && (lastWord.equals("=") || lastWord.equals("==") || lastWord.equals("!=") || lastWord.equals("=~")));
                parenDepth += ch == '(' ? 1 : -1;
                if (inPattern) {
                    patternParenDepth += ch == '(' ? 1 : -1;
                    wordStarted = true;
                    c.hasWord = true;
                    bashAppend(c.text, String.valueOf(ch));
                    continue;
                }
                c.flush();
                c.words.add(new BashText(String.valueOf(ch), "", ""));
                wordStarted = false;
                continue;
            }
            Object unit = scanBashUnit(input, index, depth, context, commands, Mode.WORD, true, c.text);
            if (unit instanceof Opaque) return unit;
            if (unit != null) index = (Integer) unit;
            if (unit == null && patternParenDepth == 0 && "&|<>".indexOf(ch) >= 0) {
                c.flush();
                c.words.add(new BashText(String.valueOf(ch), "", ""));
                wordStarted = false;
                continue;
            }
            wordStarted = true;
            c.hasWord = true;
            if (unit == null) bashAppend(c.text, String.valueOf(ch));
        }
        return op(IS);
    }

    private static Object scanBashArrayOrPattern(
            String input, int start, int depth, BashContext context, List<Command> commands, String mode) {
        if (depth > MAX_SUBSTITUTION_DEPTH) return op(CS);
        boolean array = mode.equals("array");
        // Array elements bind variables, so their decoded text is a subscript sink.
        BashText text = array ? bashText() : null;
        boolean wordStarted = false;
        for (int index = start + 1; index < input.length(); index++) {
            if (--context.remaining < 0) return op(IS);
            char ch = input.charAt(index);
            if (ch == '\\' && at(input, index + 1) == '\n') {
                index++;
                continue;
            }
            if (text != null && (ch == ')' || ch == ' ' || ch == '\t' || ch == '\n')) {
                bashEvaluatesExpansion(text, "deferred", context);
                text.literal = "";
                text.output = "";
            }
            if (ch == ')') return index;
            if (array && !wordStarted && ch == '#') {
                int newline = input.indexOf('\n', index);
                if (newline < 0) return op(CS);
                index = newline;
                continue;
            }
            if (ch == ' ' || ch == '\t' || (array && ch == '\n')) {
                wordStarted = false;
                continue;
            }
            if (array && wordStarted && ch == '(' && context.dialect == Dialect.zsh && testAt(ZSH_GLOB_QUALIFIER_RE, input, index) >= 0) {
                int end = testAt(ZSH_GLOB_QUALIFIER_RE, input, index) - 1;
                if (text != null) text.literal += sl(input, index, end + 1);
                index = end;
                continue;
            }
            // Array elements are globbed, where a parenthesized group can be a Zsh glob qualifier.
            if (ch == '\n' || ch == ';' || ch == '&' || (array && (ch == '|' || ch == '('))) return op(CS);
            wordStarted = true;
            Object unit = array && ch == '=' && at(input, index + 1) == '('
                    ? scanBashNested(input, index + 2, depth, context, commands, ")", null)
                    : ch == '('
                            ? scanBashArrayOrPattern(input, index, depth + 1, context, commands, mode)
                            : ch == '['
                                    ? scanBashSubscript(input, index + 1, depth, context, commands)
                                    : scanBashUnit(input, index, depth, context, commands, Mode.WORD, false, text);
            if (unit instanceof Opaque) return unit;
            if (unit != null) index = (Integer) unit;
            else if (text != null) text.literal += ch;
        }
        return op(CS);
    }

    private static final Pattern P_HEX2 = P("^[§da-fA-F]{1,2}");
    private static final Pattern P_HEX4 = P("^[§da-fA-F]{1,4}");
    private static final Pattern P_HEX8 = P("^[§da-fA-F]{1,8}");
    private static final Pattern P_OCT3 = P("^[0-7]{1,3}");

    private static String firstMatch(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group() : null;
    }

    /** Returns AnsiQuote or Opaque. */
    private static Object bashAnsiQuote(String input, int start, Dialect dialect, boolean allowUnicode) {
        StringBuilder value = new StringBuilder();
        for (int index = start + 1; index < input.length(); index++) {
            char c = input.charAt(index);
            if (c == '\'') return new AnsiQuote(value.toString(), index);
            if (c != '\\') {
                value.append(c);
                continue;
            }
            index++;
            if (index >= input.length()) break;
            char escaped = input.charAt(index);
            String simple = BASH_ANSI_ESCAPES.get(escaped);
            if (simple != null) {
                value.append(simple);
                continue;
            }
            boolean octal = escaped >= '0' && escaped <= '7';
            String digits = escaped == 'x'
                    ? firstMatch(P_HEX2, sl(input, index + 1, index + 3))
                    : allowUnicode && escaped == 'u'
                            ? firstMatch(P_HEX4, sl(input, index + 1, index + 5))
                            : allowUnicode && escaped == 'U'
                                    ? firstMatch(P_HEX8, sl(input, index + 1, index + 9))
                                    : octal ? firstMatch(P_OCT3, sl(input, index, index + 3)) : null;
            if (!falsy(digits)) {
                long point = Long.parseLong(digits, octal ? 8 : 16);
                if (point == 0 || point > 0x10ffff || (point >= 0xd800 && point <= 0xdfff))
                    return op(OpaqueReason.UNSUPPORTED_ESCAPE);
                value.appendCodePoint((int) point);
                index += digits.length() - (octal ? 1 : 0);
                continue;
            }
            // Bash keeps the backslash of an unknown escape and Zsh drops it, so Posix, which covers both, can't know the value.
            if (dialect == Dialect.posix
                    || (dialect == Dialect.bash && (escaped == 'c' || (!allowUnicode && (escaped == 'u' || escaped == 'U'))))
                    || (dialect == Dialect.zsh && "CMxuU".indexOf(escaped) >= 0))
                return op(OpaqueReason.UNSUPPORTED_ESCAPE);
            value.append(dialect == Dialect.bash ? "\\" + escaped : String.valueOf(escaped));
        }
        return op(OpaqueReason.UNTERMINATED_QUOTE);
    }

    /** Returns a BashHeredoc (with {@code end}) or null. */
    private static BashHeredoc bashHeredocDelimiter(String input, int start, boolean tabs, Dialect dialect) {
        StringBuilder delimiter = new StringBuilder();
        StringBuilder dashDelimiter = null;
        boolean quoted = false;
        int quote = -1;
        int end = start;
        boolean started = false;
        for (int index = start; index < input.length(); index++) {
            char ch = input.charAt(index);
            if (!started && (ch == ' ' || ch == '\t')) continue;
            if (!started && ch == '#') return null;
            if (quote < 0 && " \t\n;&|()<>".indexOf(ch) >= 0) {
                if (!started) return null;
                return mkHeredoc(delimiter, dashDelimiter, quoted, tabs, end);
            }
            if (quote < 0 && ch == '$' && input.startsWith("\\\n", index + 1)) return null;
            // Dash retains $ in $'...' heredoc delimiters while Bash and Zsh strip $.
            if (quote < 0 && input.startsWith("$'", index)) {
                Object lit = bashAnsiQuote(input, index + 1, dialect, false);
                if (lit instanceof Opaque || ((AnsiQuote) lit).end() != input.indexOf('\'', index + 2)) return null;
                AnsiQuote literal = (AnsiQuote) lit;
                dashDelimiter = new StringBuilder(
                        (dashDelimiter != null ? dashDelimiter.toString() : delimiter.toString()) + "$" + sl(input, index + 2, literal.end()));
                delimiter.append(literal.value());
                quoted = true;
                started = true;
                index = literal.end();
                end = index;
                continue;
            }
            // Bash strips $ from $"..." heredoc delimiters while Zsh and Dash retain $.
            if (quote < 0 && input.startsWith("$\"", index)) return null;
            if (ch == quote) {
                quote = -1;
                end = index;
                continue;
            }
            if (ch == '\\' && quote != '\'') {
                int next = at(input, index + 1);
                if (next < 0) return null;
                if (next == '\n') {
                    index++;
                    continue;
                }
                // Double quotes only remove escapes for shell-special characters.
                if (quote < 0 || "$`\"\\".indexOf(next) >= 0) {
                    quoted = true;
                    started = true;
                    char escaped = input.charAt(++index);
                    if (dashDelimiter != null) dashDelimiter.append(escaped);
                    delimiter.append(escaped);
                    end = index;
                    continue;
                }
            }
            if (quote < 0 && (ch == '\'' || ch == '"')) {
                quote = ch;
                quoted = true;
                started = true;
                end = index;
                continue;
            }
            if (dashDelimiter != null) dashDelimiter.append(ch);
            delimiter.append(ch);
            started = true;
            end = index;
        }
        if (started && quote < 0) return mkHeredoc(delimiter, dashDelimiter, quoted, tabs, end);
        return null;
    }

    private static BashHeredoc mkHeredoc(StringBuilder delimiter, StringBuilder dash, boolean quoted, boolean tabs, int end) {
        BashHeredoc h = new BashHeredoc();
        h.delimiter = delimiter.toString();
        h.dashDelimiter = dash == null ? null : dash.toString();
        h.quoted = quoted;
        h.tabs = tabs;
        h.end = end;
        return h;
    }

    private static HeredocBody bashHeredoc(String input, int start, BashHeredoc delimiter) {
        int bodyStart = start;
        int lineStart = start;
        String line = "";
        // Backslashes ending the joined line; an odd count continues it.
        int backslashes = 0;
        for (int index = start; index <= input.length(); index++) {
            if (index < input.length() && input.charAt(index) != '\n') continue;
            String text = delimiter.tabs && start == lineStart
                    ? sl(input, start, index).replaceFirst("^\t+", "")
                    : sl(input, start, index);
            int run = 0;
            while (run < text.length() && text.charAt(text.length() - 1 - run) == '\\') run++;
            backslashes = run == text.length() ? backslashes + run : run;
            boolean continued = !delimiter.quoted && backslashes % 2 == 1 && index < input.length();
            int maxLength = Math.max(delimiter.delimiter.length(), delimiter.dashDelimiter == null ? 0 : delimiter.dashDelimiter.length());
            // Joined lines only grow, so text past the delimiter's length cannot change the comparison.
            if (line.length() <= maxLength) line += continued ? sl(text, 0, -1) : text;
            if (continued) {
                backslashes--;
                start = index + 1;
                continue;
            }
            if (delimiter.dashDelimiter != null && line.equals(delimiter.dashDelimiter)) return null;
            if (line.equals(delimiter.delimiter)) {
                // Dash does not join backslash-continued delimiter lines; fail closed if a physical delimiter follows.
                if (start > lineStart && sl(input, index + 1).contains(delimiter.delimiter)) return null;
                return new HeredocBody(sl(input, bodyStart, lineStart), index);
            }
            line = "";
            backslashes = 0;
            start = index + 1;
            lineStart = start;
        }
        return null;
    }

    // ---------------------------------------------------------------- powershell

    private static final Pattern P_PS_BAD = P("[§x00§u0085§u2013-§u2015§u2018-§u201e§ufeff]");

    public static Result scanPowerShell(String input) {
        return big(input, () -> scanPowerShell0(input));
    }

    private static Result scanPowerShell0(String input) {
        if (input.length() > MAX_INPUT_LENGTH) return op(IS);
        // PowerShell's Unicode quotes, dashes, and whitespace differ from JavaScript's token rules.
        if (find(P_PS_BAD, input)) return op(IS);
        BashResult result = new PsList(input, 0, 0, new int[] {MAX_INPUT_LENGTH * MAX_SUBSTITUTION_DEPTH}, -1, null, null).run();
        if (result instanceof Opaque o) return o;
        return new Scanned(((BashScanned) result).commands());
    }

    private static boolean letterNl(int c) {
        if (c < 0) return false;
        int t = Character.getType(c);
        return Character.isLetter(c) || t == Character.LETTER_NUMBER;
    }

    private static final Pattern P_PS_MEMBER_CHAR = P("[§p{L}§p{Nl}§d_]");
    private static final Pattern P_PS_VAR_CHAR = P("[§p{L}§p{Nl}§d_:?]");
    private static final Pattern P_PS_IDENT_WORD = P("^[§p{L}§p{Nl}_][§p{L}§p{Nl}§d_.#+`§§]*§z");
    private static final Pattern P_PS_KEYWORDS = P(
            "^(?:if|for|while|do|switch|function|filter|workflow|parallel|sequence|configuration|try|begin|process|end|clean|trap|class|enum|data|dynamicparam|using|break|continue)§z");
    private static final Pattern P_PS_AFTER_AMP = P("[§s\"'$(),;{|}&]");
    private static final Pattern P_PS_REDIRECT = P("^(?:(?:[1-6]|§*)?>>?|[2-6*]>&1)§z");

    private record PsEscape(String value, int end) {}

    private record PsSub(Set<Integer> skipped, Integer rawEnd) {}

    /** The closure state of upstream scanPowerShellList. */
    private static final class PsList {
        final String input;
        final int start;
        final int depth;
        final int[] budget;
        final int close;
        final String hash; // null=false, "true", "clause", "switch"
        final Set<Integer> skipped;

        final List<Command> commands = new ArrayList<>();
        final List<Command> nestedCommands = new ArrayList<>();
        final List<String> words = new ArrayList<>();
        final List<String> rawWords = new ArrayList<>();
        final List<Integer> wordEnds = new ArrayList<>();
        final boolean initialExpression;
        final String initialClause;
        int segment;
        String word = "";
        boolean started;
        int wordStart;
        int quote = -1;
        boolean standalone;
        boolean expression;
        String clause;
        String after;
        String indexable; // null=false, "variable", "closed", "member"
        Integer memberChainStart;
        boolean hasMemberAccess;
        boolean hasFileRedirect;
        boolean stopParsing;
        int commandEnd;
        boolean statementHead = true;
        boolean invalid;
        boolean redirectTarget;
        boolean dangling;
        boolean invocation;

        PsList(String input, int start, int depth, int[] budget, int close, String hash, Set<Integer> skipped) {
            this.input = input;
            this.start = start;
            this.depth = depth;
            this.budget = budget;
            this.close = close;
            this.hash = hash;
            this.skipped = skipped;
            this.initialExpression = "true".equals(hash) || "clause".equals(hash);
            this.initialClause = "clause".equals(hash) || "switch".equals(hash) ? "member" : null;
            this.segment = start;
            this.wordStart = start;
            this.expression = initialExpression;
            this.clause = initialClause;
            this.commandEnd = start;
        }

        String previousWord() {
            return started ? word : (words.isEmpty() ? "" : words.get(words.size() - 1));
        }

        boolean afterMemberOperator() {
            String p = previousWord();
            return "member".equals(indexable) && (p.endsWith(".") || p.endsWith(":"));
        }

        void resetMember() {
            indexable = null;
            memberChainStart = null;
            hasMemberAccess = false;
        }

        void finishWord(int end) {
            if (!started) return;
            // Generic tokens can spell stop-parsing with escapes or embedded quotes; literal strings cannot.
            String lastRaw = rawWords.isEmpty() ? null : rawWords.get(rawWords.size() - 1);
            int wsc = at(input, wordStart);
            if (word.equals("--%")
                    && !words.isEmpty()
                    && !expression
                    && clause == null
                    && !redirectTarget
                    && wsc != '\''
                    && wsc != '"'
                    && !(lastRaw != null && lastRaw.endsWith(","))
                    && !find(POWERSHELL_PARAMETER_COLON_RE, lastRaw == null ? "" : lastRaw)) stopParsing = true;
            if (!redirectTarget) {
                if (words.isEmpty() && !invocation) segment = wordStart;
                words.add(word);
                rawWords.add(sl(input, wordStart, end));
                wordEnds.add(end);
                dangling = false;
            }
            commandEnd = end;
            redirectTarget = false;
            word = "";
            started = false;
        }

        void finishCommand(int end, boolean required) {
            finishWord(end);
            if (!words.isEmpty() && ((!expression && clause == null) || hasFileRedirect)) {
                Command c = new Command(jsTrimEnd(sl(input, segment, commandEnd)), new ArrayList<>(words), new ArrayList<>(rawWords));
                List<Integer> we = new ArrayList<>();
                for (int v : wordEnds) we.add(v - segment);
                c.wordEnds = we;
                if (statementHead && !invocation && !expression && clause == null) c.statementHead = true;
                commands.add(c);
            } else if ((!expression && clause == null && invocation)
                    || (required && words.isEmpty() && nestedCommands.isEmpty())
                    || (clause != null && !clause.equals("member"))) invalid = true;
            if (redirectTarget) invalid = true;
            commands.addAll(nestedCommands);
            nestedCommands.clear();
            words.clear();
            rawWords.clear();
            wordEnds.clear();
            redirectTarget = false;
            hasFileRedirect = false;
            invocation = false;
            expression = initialExpression;
            clause = initialClause;
            after = null;
            resetMember();
            stopParsing = false;
        }

        BashResult run() {
            if (depth >= MAX_SUBSTITUTION_DEPTH || budget[0] < 0) return op(IS);
            int index = start;
            for (; index < input.length(); index++) {
                if (--budget[0] < 0) return op(IS);
                if (skipped != null && skipped.contains(index)) continue;
                char ch = input.charAt(index);
                boolean inExpression = expression && !redirectTarget;
                boolean atBoundary = !started || (!inExpression && word.endsWith(","));
                if (!started) wordStart = index;
                if (stopParsing) {
                    int stop = powerShellStopParsing(input, index, skipped);
                    String sliced = sl(input, index, stop);
                    String text = jsTrim(sliced);
                    if (!text.isEmpty()) {
                        int s = 0;
                        while (s < sliced.length() && isJsSpace(sliced.charAt(s))) s++;
                        wordStart = index + s;
                        word = text;
                        started = true;
                        finishWord(wordStart + text.length());
                    }
                    stopParsing = false;
                    index = stop - 1;
                    continue;
                }
                if (quote >= 0) {
                    int nextQuote = index + 1;
                    while (skipped != null && skipped.contains(nextQuote)) nextQuote++;
                    if (ch == quote && at(input, nextQuote) == quote) {
                        word += (char) quote;
                        index = nextQuote;
                    } else if (ch == quote) {
                        quote = -1;
                        if (standalone) {
                            finishWord(index + 1);
                            indexable = "closed";
                        }
                    } else if (quote == '"' && ch == '`') {
                        PsEscape escape = powerShellEscape(input, index, false, skipped);
                        if (escape == null) return op(OpaqueReason.UNTERMINATED_ESCAPE);
                        word += escape.value();
                        index = escape.end();
                    } else if (quote == '"' && ch == '$' && at(input, index + 1) == '{') {
                        Integer end = powerShellBracedVariable(input, index, skipped);
                        if (end == null) return op(IS);
                        word += sl(input, index, end + 1);
                        index = end;
                    } else if (quote == '"' && ch == '$' && at(input, index + 1) == '(') {
                        PsSub sub = powerShellSubExpression(input, index + 2, false, budget, skipped);
                        if (sub == null) return op(IS);
                        BashResult result = new PsList(input, index + 2, depth + 1, budget, ')', null, sub.skipped()).run();
                        if (result instanceof Opaque) return result;
                        BashScanned rs = (BashScanned) result;
                        nestedCommands.addAll(rs.commands());
                        int end = sub.rawEnd() != null && sub.rawEnd() > rs.end() ? sub.rawEnd() : rs.end();
                        word += sl(input, index, end + 1);
                        index = end;
                    } else word += ch;
                    continue;
                }
                if (ch == '\'' || ch == '"') {
                    if (!started && words.isEmpty() && !invocation) expression = true;
                    quote = ch;
                    boolean dynamicMember = afterMemberOperator();
                    standalone = atBoundary || (expression && !redirectTarget) || dynamicMember;
                    if (dynamicMember) hasMemberAccess = true;
                    else if (standalone) {
                        memberChainStart = index;
                        hasMemberAccess = false;
                    } else resetMember();
                    started = true;
                    continue;
                }
                if (ch == '`') {
                    PsEscape escape = powerShellEscape(input, index, atBoundary || inExpression, skipped);
                    if (escape == null) return op(OpaqueReason.UNTERMINATED_ESCAPE);
                    boolean rawSpace = isJsSpace(at(input, index + 1));
                    if ((inExpression || atBoundary) && started && rawSpace) finishWord(index);
                    // At a token boundary escaped whitespace is trivia, not a new argument.
                    else if (!atBoundary || !rawSpace) {
                        started = true;
                        if (!("member".equals(indexable) && find(P_PS_MEMBER_CHAR, escape.value()))) resetMember();
                        word += escape.value();
                    }
                    index = escape.end();
                    continue;
                }
                if (!started
                        && !words.isEmpty()
                        && !expression
                        && clause == null
                        && !redirectTarget
                        && testAt(POWERSHELL_STOP_PARSING_RE, input, index) >= 0) {
                    word = "--%";
                    started = true;
                    finishWord(index + 3);
                    index += 2;
                    continue;
                }
                if (ch == '<' && at(input, index + 1) == '#' && (atBoundary || inExpression || "member".equals(indexable))) {
                    boolean memberOperator = afterMemberOperator();
                    if (started) finishWord(index);
                    int end = input.indexOf("#>", index + 2);
                    if (end < 0) return op(IS);
                    if (!memberOperator) resetMember();
                    index = end + 1;
                    continue;
                }
                if (ch == '#'
                        && (atBoundary
                                || "member".equals(indexable)
                                || (inExpression && !(close == ']' && full(P_PS_IDENT_WORD, word))))) {
                    String prev = previousWord();
                    boolean memberOperator = afterMemberOperator();
                    if ((clause != null && !clause.equals("member")) || prev.endsWith(",") || memberOperator) finishWord(index);
                    else if (!words.isEmpty() || started || invocation) finishCommand(index, false);
                    statementHead = !dangling;
                    int n1 = input.indexOf('\n', index), n2 = input.indexOf('\r', index);
                    int newline;
                    if (n1 >= 0 && n2 >= 0) newline = Math.min(n1, n2);
                    else newline = Math.max(n1, n2);
                    if (newline == -1) {
                        index = input.length();
                        break;
                    }
                    index = input.charAt(newline) == '\r' && at(input, newline + 1) == '\n' ? newline + 1 : newline;
                    continue;
                }
                if (inExpression && started && (ch == '>' || (ch == '*' && at(input, index + 1) == '>'))) finishWord(index);
                Object redirect = !started
                                && (ch == '>'
                                        || ch == '*'
                                        || (isDigit(ch) && (!words.isEmpty() || testAt(POWERSHELL_MERGE_REDIRECT_RE, input, index) >= 0)))
                        ? powerShellRedirect(input, index)
                        : null;
                if (Boolean.FALSE.equals(redirect)) return op(IR);
                if (redirect != null) {
                    String rd = (String) redirect;
                    if (redirectTarget || words.isEmpty() || (clause != null && !clause.equals("member"))) return op(IR);
                    redirectTarget = !rd.contains("&");
                    if (redirectTarget) hasFileRedirect = true;
                    resetMember();
                    index += rd.length() - 1;
                    commandEnd = index + 1;
                    continue;
                }
                if (!started && words.isEmpty() && !invocation && !expression && clause == null && ch == ':') {
                    Matcher label = matchAt(POWERSHELL_LABEL_RE, input, index);
                    if (label != null) {
                        index += label.group().length() - 1;
                        continue;
                    }
                }
                if (!started
                        && !invocation
                        && clause == null
                        && (words.isEmpty() ? !expression : allStartBracket(words))
                        && ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z'))) {
                    Matcher km = matchAt(POWERSHELL_KEYWORD_RE, input, index);
                    String keyword = km == null ? null : km.group().toLowerCase(Locale.ROOT);
                    if (keyword != null
                            && (!words.isEmpty()
                                    ? (keyword.equals("param") && testAt(POWERSHELL_PARAM_RE, input, index) >= 0)
                                            || keyword.equals("class")
                                            || keyword.equals("enum")
                                    : (keyword.equals("param") && testAt(POWERSHELL_PARAM_RE, input, index) >= 0)
                                            || (keyword.equals("foreach") && testAt(POWERSHELL_FOREACH_RE, input, index) >= 0)
                                            || (keyword.equals("until") && "do".equals(after))
                                            || ((keyword.equals("else") || keyword.equals("elseif")) && "if".equals(after))
                                            || ((keyword.equals("catch") || keyword.equals("finally")) && "try".equals(after))
                                            || full(P_PS_KEYWORDS_FULL, keyword))) {
                        expression = keyword.equals("class") || keyword.equals("enum") || keyword.equals("break") || keyword.equals("continue");
                        clause = keyword.equals("using") || keyword.equals("break") || keyword.equals("continue")
                                ? "member"
                                : keyword.equals("param") || keyword.equals("until") || (keyword.equals("while") && "do".equals(after))
                                        ? "paren"
                                        : keyword.equals("do")
                                                ? "do"
                                                : keyword.equals("if") || keyword.equals("elseif")
                                                        ? "if"
                                                        : keyword.equals("try") || keyword.equals("catch")
                                                                ? "try"
                                                                : keyword.equals("switch")
                                                                        ? "switch"
                                                                        : keyword.equals("class") || keyword.equals("enum") ? "clause" : "block";
                        after = null;
                        index += keyword.length() - 1;
                        continue;
                    }
                    if (words.isEmpty() && keyword != null && (keyword.equals("return") || keyword.equals("throw") || keyword.equals("exit"))) {
                        after = null;
                        index += keyword.length() - 1;
                        continue;
                    }
                }
                boolean assign = inExpression && clause == null && (ch == '=' || ("-+*/%".indexOf(ch) >= 0 && at(input, index + 1) == '='));
                if (assign || (inExpression && close == ')' && !started && testAt(POWERSHELL_IN_RE, input, index) >= 0)) {
                    if (assign) finishWord(index);
                    words.clear();
                    rawWords.clear();
                    wordEnds.clear();
                    expression = false;
                    hasFileRedirect = false;
                    resetMember();
                    if (!assign || ch != '=') index++;
                    continue;
                }
                if (atBoundary && ch == '@' && testAt(POWERSHELL_AT_OPENER_RE, input, index + 1) < 0) return op(IS);
                if (atBoundary && ch == '@' && (at(input, index + 1) == '\'' || at(input, index + 1) == '"')) {
                    if (started) finishWord(index);
                    wordStart = index;
                    Object lit = powerShellHereString(input, index, depth, budget, skipped);
                    if (lit instanceof Opaque) return (Opaque) lit;
                    HereString literal = (HereString) lit;
                    if (words.isEmpty() && !invocation) expression = true;
                    nestedCommands.addAll(literal.commands());
                    word = literal.source();
                    started = true;
                    index = literal.end();
                    finishWord(index + 1);
                    memberChainStart = wordStart;
                    hasMemberAccess = false;
                    indexable = "closed";
                    continue;
                }
                if (ch == '$' && at(input, index + 1) == '{') {
                    Integer end = powerShellBracedVariable(input, index, skipped);
                    if (end == null) return op(IS);
                    if (!started && words.isEmpty() && !invocation && !"switch".equals(hash)) expression = true;
                    boolean dynamicMember = afterMemberOperator();
                    if (dynamicMember) {
                        indexable = "closed";
                        hasMemberAccess = true;
                    } else if (atBoundary) {
                        memberChainStart = index;
                        hasMemberAccess = false;
                        indexable = "closed";
                    } else resetMember();
                    word += sl(input, index, end + 1);
                    started = true;
                    index = end;
                    if (expression && !redirectTarget && at(input, index + 1) != '[') finishWord(index + 1);
                    continue;
                }
                Integer opener = (ch == '$' || (atBoundary && ch == '@')) && at(input, index + 1) == '('
                        ? Integer.valueOf(index + 1)
                        : atBoundary && ch == '@' && at(input, index + 1) == '{'
                                ? Integer.valueOf(index + 1)
                                : ch == '('
                                                || ch == '{'
                                                || (ch == '['
                                                        && (inExpression
                                                                || indexable != null
                                                                || (!started
                                                                        && !invocation
                                                                        && (words.isEmpty() || "block".equals(clause) || "try".equals(clause)))))
                                        ? Integer.valueOf(index)
                                        : null;
                if (opener != null) {
                    int tokenIndex = index;
                    char openChar = input.charAt(opener);
                    boolean dynamicMemberOpener = afterMemberOperator();
                    boolean priorIndexable = indexable != null;
                    boolean isMethodCall = ch == '('
                            && opener == tokenIndex
                            && memberChainStart != null
                            && (("member".equals(indexable) && started && !(word.endsWith(".") || word.endsWith(":")))
                                    || ("closed".equals(indexable) && !started && hasMemberAccess));
                    boolean standaloneBlock = atBoundary || inExpression || ch == '(' || openChar == '{';
                    int blockClose = openChar == '(' ? ')' : openChar == '[' ? ']' : '}';
                    String blockHash = openChar == '['
                            ? "true"
                            : ch == '@' && openChar == '{'
                                    ? "true"
                                    : "switch".equals(clause) && openChar == '{'
                                            ? "switch"
                                            : "clause".equals(clause) && openChar == '{'
                                                    ? "clause"
                                                    : close == ']' && ch == '(' && started ? "clause" : null;
                    if (started && (ch == '{' || ch == '(' || (ch == '@' && atBoundary))) {
                        finishWord(index);
                        if (stopParsing) {
                            index--;
                            continue;
                        }
                        wordStart = index;
                    }
                    if (!started && words.isEmpty() && !invocation) expression = true;
                    BashResult result = new PsList(input, opener + 1, depth + 1, budget, blockClose, blockHash, skipped).run();
                    if (result instanceof Opaque) return result;
                    BashScanned rs = (BashScanned) result;
                    nestedCommands.addAll(rs.commands());
                    started = true;
                    word += sl(input, index, rs.end() + 1);
                    index = rs.end();
                    if (isMethodCall && memberChainStart != null) {
                        finishWord(index + 1);
                        String callResource = sl(input, memberChainStart, rs.end() + 1);
                        String head = sl(input, memberChainStart, opener);
                        String args = sl(input, opener, rs.end() + 1);
                        Command call = new Command(callResource, new ArrayList<>(List.of(head, args)), new ArrayList<>(List.of(head, args)));
                        call.wordEnds = new ArrayList<>(List.of(head.length(), callResource.length()));
                        nestedCommands.add(call);
                        indexable = "closed";
                        hasMemberAccess = false;
                    } else if (openChar == '[') {
                        indexable = "closed";
                        if (!priorIndexable) memberChainStart = tokenIndex;
                        if (at(input, index + 1) != '[') finishWord(index + 1);
                    } else if (standaloneBlock) {
                        finishWord(index + 1);
                        indexable = "closed";
                        if (!dynamicMemberOpener) memberChainStart = tokenIndex;
                        hasMemberAccess = dynamicMemberOpener;
                    }
                    if (("paren".equals(clause) && ch == '(') || (clause != null && !clause.equals("paren") && ch == '{')) {
                        String completed = clause.equals("do") || clause.equals("if") || clause.equals("try") ? clause : null;
                        clause = "member";
                        finishCommand(index + 1, false);
                        after = completed;
                    }
                    continue;
                }
                if (ch == close) break;
                if (ch == '}' || ch == ')' || (ch == ']' && inExpression)) return op(IS);
                if (!started
                        && words.isEmpty()
                        && ((ch == '&' && at(input, index + 1) != '&')
                                || (ch == '.' && (at(input, index + 1) < 0 || find(P_PS_AFTER_AMP, String.valueOf((char) at(input, index + 1))))))) {
                    if (invocation) return op(IS);
                    segment = index;
                    invocation = true;
                    after = null;
                    continue;
                }
                if (isJsSpace(ch) && ch != '\n' && ch != '\r') {
                    boolean memberOperator = afterMemberOperator();
                    finishWord(index);
                    if (!memberOperator) resetMember();
                    continue;
                }
                int next = at(input, index + 1);
                String separator = ch == '\r' && next == '\n'
                        ? "\r\n"
                        : (ch == '&' && next == '&') || (ch == '|' && next == '|')
                                ? "" + ch + (char) next
                                : ch == ';' || ch == '|' || ch == '&' || ch == '\n' || ch == '\r' ? String.valueOf(ch) : null;
                if (separator != null) {
                    if (close == ']'
                            && (separator.equals(";") || separator.equals("|") || separator.equals("||") || separator.equals("&&") || separator.equals("&")))
                        return op(IS);
                    if (separator.equals("\n") || separator.equals("\r") || separator.equals("\r\n")) {
                        String prev = previousWord();
                        boolean memberOperator = afterMemberOperator();
                        if ((clause != null && !clause.equals("member")) || prev.endsWith(",") || memberOperator) {
                            finishWord(index);
                            index += separator.length() - 1;
                            if (!memberOperator) resetMember();
                            continue;
                        }
                        if (!started && words.isEmpty() && !invocation) {
                            index += separator.length() - 1;
                            resetMember();
                            continue;
                        }
                    }
                    boolean nl = separator.equals(";") || separator.equals("\n") || separator.equals("\r") || separator.equals("\r\n");
                    finishCommand(index, dangling || !nl);
                    dangling = !(separator.equals(";") || separator.equals("&") || separator.equals("\n") || separator.equals("\r") || separator.equals("\r\n"));
                    statementHead = !dangling;
                    index += separator.length() - 1;
                    continue;
                }
                if (!started && words.isEmpty() && !invocation && !"switch".equals(hash) && testAt(POWERSHELL_EXPRESSION_RE, input, index) >= 0)
                    expression = true;
                if ((atBoundary || afterMemberOperator()) && ch == '$') {
                    if (testAt(POWERSHELL_INDEXABLE_VAR_RE, input, index + 1) >= 0) {
                        if (afterMemberOperator()) hasMemberAccess = true;
                        else {
                            memberChainStart = index;
                            hasMemberAccess = false;
                        }
                        indexable = "variable";
                    } else resetMember();
                } else if ("closed".equals(indexable)) {
                    int n1 = at(input, index + 1), n2 = at(input, index + 2);
                    indexable = (ch == '.' && n1 != '.' && (!isJsSpace(n1) || inExpression))
                                    || (!started && ch == ':' && n1 == ':')
                                    || (!started && ch == '?' && n1 == '.' && n2 != '.' && (!isJsSpace(n2) || inExpression))
                            ? "member"
                            : !started && ch == '?' && n1 == '[' ? "closed" : null;
                    if ("member".equals(indexable)) hasMemberAccess = true;
                    else if (indexable == null) resetMember();
                } else if ("variable".equals(indexable)) {
                    int n1 = at(input, index + 1);
                    indexable = (ch == '.' && n1 != '.' && (!isJsSpace(n1) || inExpression)) || (ch == ':' && n1 == ':')
                            ? "member"
                            : (ch == '.' && n1 == '.') || !find(P_PS_VAR_CHAR, String.valueOf(ch)) ? null : "variable";
                    if ("member".equals(indexable)) hasMemberAccess = true;
                    else if (indexable == null) resetMember();
                } else if ("member".equals(indexable)) {
                    int n1 = at(input, index + 1), n2 = at(input, index + 2);
                    indexable = ch == '.' && n1 == '.'
                            ? null
                            : (ch == '.' && (!isJsSpace(n1) || inExpression))
                                            || (ch == ':' && (n1 == ':' || at(input, index - 1) == ':'))
                                            || (ch == '?' && n1 == '.' && n2 != '.')
                                            || find(P_PS_MEMBER_CHAR, String.valueOf(ch))
                                    ? "member"
                                    : null;
                    if (indexable == null) resetMember();
                }
                after = null;
                started = true;
                dangling = false;
                word += ch;
            }

            if (close >= 0 && at(input, index) != close) return op(IS);
            if (quote >= 0) return op(OpaqueReason.UNTERMINATED_QUOTE);
            finishCommand(index, false);
            if (redirectTarget || invalid || dangling) return op(IS);
            for (Command c : commands) if (c.words.isEmpty() || c.words.get(0).isEmpty()) return op(OpaqueReason.DYNAMIC_COMMAND_NAME);
            return new BashScanned(commands, index);
        }
    }

    private static final Pattern P_PS_KEYWORDS_FULL = P_PS_KEYWORDS;

    private static boolean allStartBracket(List<String> words) {
        for (String w : words) if (!w.startsWith("[")) return false;
        return true;
    }

    private static PsEscape powerShellEscape(String input, int start, boolean lineContinuation, Set<Integer> skipped) {
        int next = start + 1;
        while (skipped != null && skipped.contains(next)) next++;
        int c = at(input, next);
        if (c < 0) return null;
        char ch = (char) c;
        if (ch == '\r' || ch == '\n') {
            boolean crlf = lineContinuation && ch == '\r' && at(input, next + 1) == '\n';
            return new PsEscape(crlf ? "\r\n" : String.valueOf(ch), next + (crlf ? 1 : 0));
        }
        if (ch == 'u' && at(input, next + 1) == '{') {
            Matcher code = matchAt(POWERSHELL_UNICODE_ESCAPE_RE, input, next);
            if (code == null || Long.parseLong(code.group(1), 16) > 0x10ffff) return null;
            return new PsEscape(new String(Character.toChars((int) Long.parseLong(code.group(1), 16))), next + code.group().length() - 1);
        }
        String v = POWERSHELL_ESCAPES.get(ch);
        return new PsEscape(v != null ? v : String.valueOf(ch), next);
    }

    private static Integer powerShellBracedVariable(String input, int start, Set<Integer> skipped) {
        for (int index = start + 2; index < input.length(); index++) {
            if (skipped != null && skipped.contains(index)) continue;
            if (input.charAt(index) == '`') {
                PsEscape escape = powerShellEscape(input, index, false, skipped);
                if (escape == null) return null;
                index = escape.end();
                continue;
            }
            if (input.charAt(index) == '}') return index > start + 2 ? index : null;
        }
        return null;
    }

    private static PsSub powerShellSubExpression(String input, int start, boolean hereString, int[] budget, Set<Integer> skipped) {
        Set<Integer> nextSkipped = skipped == null ? new HashSet<>() : new HashSet<>(skipped);
        int depth = 1;
        Integer rawEnd = null;
        for (int index = start; index < input.length(); index++) {
            if (--budget[0] < 0) return null;
            if (nextSkipped.contains(index)) continue;
            char ch = input.charAt(index);
            if (ch == '(') depth++;
            else if (ch == ')') {
                if (--depth == 0 && rawEnd == null) rawEnd = index;
            } else if (!hereString && (ch == '"' || ch == '`')) {
                int next = index + 1;
                while (nextSkipped.contains(next)) next++;
                if (at(input, next) == '"') {
                    nextSkipped.add(index);
                    index = next;
                }
            }
        }
        return new PsSub(nextSkipped, rawEnd);
    }

    private static int powerShellStopParsing(String input, int start, Set<Integer> skipped) {
        boolean quoted = false;
        for (int index = start; index < input.length(); index++) {
            if (skipped != null && skipped.contains(index)) continue;
            char ch = input.charAt(index);
            if (ch == '"') quoted = !quoted;
            if (ch == '\r' || ch == '\n' || ((ch == '|' || (ch == '&' && at(input, index + 1) == '&')) && !quoted)) return index;
        }
        return input.length();
    }

    private record HereString(List<Command> commands, String source, int end) {}

    /** Returns HereString or Opaque. */
    private static Object powerShellHereString(String input, int start, int depth, int[] budget, Set<Integer> skipped) {
        Matcher header = matchAt(POWERSHELL_HERE_HEADER_RE, input, start);
        if (header == null) return op(OpaqueReason.UNTERMINATED_QUOTE);
        char quote = input.charAt(start + 1);
        int body = start + header.group().length();
        List<Command> commands = new ArrayList<>();
        boolean lineStart = true;
        for (int index = body; index < input.length(); index++) {
            if (--budget[0] < 0) return op(IS);
            if (skipped != null && skipped.contains(index)) continue;
            if (lineStart && input.charAt(index) == quote && at(input, index + 1) == '@') {
                int end = index > body && at(input, index - 1) == '\n' && at(input, index - 2) == '\r'
                        ? index - 2
                        : index > body ? index - 1 : index;
                return new HereString(commands, sl(input, body, end), index + 1);
            }
            if (quote == '"') {
                if (input.charAt(index) == '`') {
                    PsEscape escape = powerShellEscape(input, index, false, skipped);
                    if (escape == null) return op(OpaqueReason.UNTERMINATED_ESCAPE);
                    index = escape.end();
                    lineStart = false;
                    continue;
                }
                if (input.charAt(index) == '$' && at(input, index + 1) == '{') {
                    Integer end = powerShellBracedVariable(input, index, skipped);
                    if (end == null) return op(IS);
                    index = end;
                    lineStart = false;
                    continue;
                }
                if (input.charAt(index) == '$' && at(input, index + 1) == '(') {
                    PsSub sub = powerShellSubExpression(input, index + 2, true, budget, skipped);
                    if (sub == null) return op(IS);
                    BashResult result = new PsList(input, index + 2, depth + 1, budget, ')', null, sub.skipped()).run();
                    if (result instanceof Opaque) return result;
                    BashScanned rs = (BashScanned) result;
                    commands.addAll(rs.commands());
                    index = sub.rawEnd() != null && sub.rawEnd() > rs.end() ? sub.rawEnd() : rs.end();
                    lineStart = false;
                    continue;
                }
            }
            lineStart = input.charAt(index) == '\r' || input.charAt(index) == '\n';
        }
        return op(OpaqueReason.UNTERMINATED_QUOTE);
    }

    /** Returns the redirect text, Boolean.FALSE when invalid, or null when not a redirect. */
    private static Object powerShellRedirect(String input, int index) {
        int cursor = index;
        if (at(input, cursor) == '*') cursor++;
        else while (isDigit(at(input, cursor))) cursor++;
        if (at(input, cursor) != '>') return null;
        cursor++;
        if (at(input, cursor) == '>') cursor++;
        if (at(input, cursor) == '&') {
            cursor++;
            while (isDigit(at(input, cursor))) cursor++;
        }
        String redirect = sl(input, index, cursor);
        return find(P_PS_REDIRECT, redirect) ? redirect : Boolean.FALSE;
    }
}
