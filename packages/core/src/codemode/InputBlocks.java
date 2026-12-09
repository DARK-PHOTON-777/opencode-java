package opencode.core.codemode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Upstream namespace {@code CodeModeInputBlocks}.
 *
 * <p>Note: upstream uses {@code CodeMode.Diagnostic} / {@code CodeMode.formatLocation} from {@code @opencode/codemode},
 * a package outside the ported set; minimal faithful equivalents live here as {@link Diagnostic}, {@link Location}
 * and {@link #formatLocation}.
 */
public final class InputBlocks {
    private InputBlocks() {}

    public record Location(int line, int column) {}

    /** {@code CodeMode.Diagnostic}: location and suggestions are null when absent. */
    public record Diagnostic(String kind, String message, Location location, List<String> suggestions) {
        public Diagnostic(String kind, String message) {
            this(kind, message, null, null);
        }

        public Diagnostic(String kind, String message, Location location) {
            this(kind, message, location, null);
        }
    }

    /** {@code CodeMode.formatLocation}: the stack line a located diagnostic message ends with. */
    public static String formatLocation(Location location) {
        return "\n    at <program>:" + location.line() + ":" + location.column();
    }

    // Lenient about spacing and the tag's quotes, as shell heredocs are: a near miss would otherwise run its text as code.
    private static final Pattern OPENER = Pattern.compile(
            "^\\s*//\\s*@input:\\s*([A-Za-z_$][\\w$]*)\\s*<<\\s*(['\"]?)([A-Za-z_$][\\w$]*)\\2\\s*$");

    /** A program line equal to a block's tag: if the program fails to parse, that block may have ended there early. */
    public record Collision(int line, int opener) {}

    public sealed interface Parsed permits Ok, Err {}

    /** inputs is null without blocks, so a program without any sees no {@code inputs}. */
    public record Ok(String code, Map<String, String> inputs, Collision collision) implements Parsed {
        public boolean ok() {
            return true;
        }
    }

    public record Err(Diagnostic error) implements Parsed {
        public boolean ok() {
            return false;
        }
    }

    private record Opener(String tag, int index) {}

    /**
     * Removes {@code // @input: <name> <<'TAG'} ... {@code TAG} blocks from a program and returns their text by name. A
     * block's text runs up to the first line equal to its tag. Blocks may stand anywhere, though the description asks
     * for them before the program. Each block is replaced by empty lines, so line numbers in errors still match.
     */
    public static Parsed parse(String source) {
        String[] lines = source.split("\n", -1);
        Map<String, String> inputs = new LinkedHashMap<>();
        List<Opener> openers = new ArrayList<>();
        List<String> program = new ArrayList<>();
        // Once program code has started, an opener without a closing line is a plain comment.
        boolean started = false;
        for (int index = 0; index < lines.length; index++) {
            Matcher match = OPENER.matcher(stripCR(lines[index]));
            boolean matched = match.matches();
            int close = -1;
            if (matched) {
                for (int at = index + 1; at < lines.length; at++) {
                    if (stripCR(lines[at]).equals(match.group(3))) {
                        close = at;
                        break;
                    }
                }
            }
            if (!matched || (close == -1 && started)) {
                if (!lines[index].strip().isEmpty()) started = true;
                program.add(lines[index]);
                continue;
            }
            String name = match.group(1);
            String tag = match.group(3);
            if (inputs.containsKey(name))
                return new Err(diagnostic(index + 1, "duplicate input block name \"" + name + "\""));
            if (close == -1)
                return new Err(diagnostic(index + 1, "input block \"" + name + "\" has no closing " + tag + " line"));
            // The last body line's \r belongs to the line break before the closing tag.
            inputs.put(name, stripCR(String.join("\n", java.util.Arrays.asList(lines).subList(index + 1, close))));
            openers.add(new Opener(tag, index));
            for (int i = 0; i < close - index + 1; i++) program.add("");
            index = close;
        }
        Collision collision = null;
        for (int index = 0; index < program.size() && collision == null; index++) {
            String line = stripCR(program.get(index));
            for (int k = openers.size() - 1; k >= 0; k--) {
                Opener o = openers.get(k);
                if (o.tag().equals(line) && o.index() < index) {
                    collision = new Collision(index + 1, o.index() + 1);
                    break;
                }
            }
        }
        return new Ok(String.join("\n", program), inputs.isEmpty() ? null : inputs, collision);
    }

    /** A program's parse failure, with a hint when an input block may have ended early. */
    public static Diagnostic explain(Ok parsed, Diagnostic error) {
        if (!error.kind().equals("ParseError") || parsed.collision() == null) return error;
        // The hint goes after the error's text and before its "    at <program>:line:col" line, when it has one.
        int at = error.message().indexOf("\n    at ");
        String text = at == -1 ? error.message() : error.message().substring(0, at);
        Collision c = parsed.collision();
        String message = text + (text.endsWith(".") ? "" : ".") + " Line " + c.line()
                + " equals the tag of the input block opened at line " + c.opener()
                + "; if the block ended early before line " + c.line()
                + ", pick a tag the text doesn't contain." + (at == -1 ? "" : error.message().substring(at));
        return new Diagnostic(error.kind(), message, error.location(), error.suggestions());
    }

    private static Diagnostic diagnostic(int line, String message) {
        Location location = new Location(line, 1);
        return new Diagnostic("ParseError", "SyntaxError: " + message + formatLocation(location), location);
    }

    private static String stripCR(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }
}
