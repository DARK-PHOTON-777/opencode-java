package opencode.util;

import com.fasterxml.jackson.core.io.JsonStringEncoder;
import effect4j.Option;
import effect4j.Schema;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Upstream execute-output.ts. */
public final class ExecuteOutput {
    private ExecuteOutput() {}

    public record Formatted(Optional<String> json, Optional<String> rest, String text) {}

    private static final Pattern SECTION = Pattern.compile("\n\n(Warnings|Logs):\n");

    /**
     * Code Mode's `execute` output for display. A JSON result comes back indented as `json`, the sections as
     * `rest`, and `text` joins them.
     */
    public static Formatted formatExecuteOutput(String output) {
        Matcher m = SECTION.matcher(output);
        int end = m.find() ? m.start() : -1;
        String result = end == -1 ? output : output.substring(0, end);
        Optional<String> rest = end == -1 ? Optional.empty() : Optional.of(output.substring(end).strip());
        Optional<String> json = indentedJson(result);
        String body = json.orElse(result);
        return new Formatted(json, rest, rest.isEmpty() ? body : body + "\n\n" + rest.get());
    }

    private static Optional<String> indentedJson(String text) {
        if (!text.startsWith("{") && !text.startsWith("[")) return Optional.empty();
        Option<Object> decoded = Schema.decodeUnknownOption(Schema.fromJsonString(Schema.unknown()), text);
        if (Option.isNone(decoded)) return Optional.empty();
        StringBuilder sb = new StringBuilder();
        stringify(decoded.getOrNull(), 0, sb);
        return Optional.of(sb.toString());
    }

    private static void indent(StringBuilder sb, int n) {
        sb.append("  ".repeat(n));
    }

    private static void stringify(Object v, int depth, StringBuilder sb) {
        if (v == null) sb.append("null");
        else if (v instanceof String s) sb.append('"').append(JsonStringEncoder.getInstance().quoteAsString(s)).append('"');
        else if (v instanceof Boolean b) sb.append(b);
        else if (v instanceof Number n) {
            double d = n.doubleValue();
            if (n instanceof Double || n instanceof Float) {
                if (Double.isNaN(d) || Double.isInfinite(d)) sb.append("null");
                else if (d == Math.rint(d) && Math.abs(d) < 1e21) sb.append(new java.math.BigDecimal(d).toBigInteger());
                else sb.append(n);
            } else sb.append(n);
        } else if (v instanceof Map<?, ?> map) {
            if (map.isEmpty()) { sb.append("{}"); return; }
            sb.append("{\n");
            int i = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                indent(sb, depth + 1);
                stringify(String.valueOf(e.getKey()), depth + 1, sb);
                sb.append(": ");
                stringify(e.getValue(), depth + 1, sb);
                sb.append(++i < map.size() ? ",\n" : "\n");
            }
            indent(sb, depth);
            sb.append('}');
        } else if (v instanceof List<?> list) {
            if (list.isEmpty()) { sb.append("[]"); return; }
            sb.append("[\n");
            for (int i = 0; i < list.size(); i++) {
                indent(sb, depth + 1);
                stringify(list.get(i), depth + 1, sb);
                sb.append(i + 1 < list.size() ? ",\n" : "\n");
            }
            indent(sb, depth);
            sb.append(']');
        } else sb.append('"').append(JsonStringEncoder.getInstance().quoteAsString(v.toString())).append('"');
    }
}
