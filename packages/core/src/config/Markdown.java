package opencode.core.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.resolver.Resolver;

/**
 * Port of core/src/config/markdown.ts (namespace ConfigMarkdown). gray-matter is replaced by a small
 * frontmatter parser ({@link #matter}) over snakeyaml (YAML language only; yaml 1.2 booleans).
 */
public final class Markdown {
    private Markdown() {}

    /** gray-matter's result object. */
    public record Matter(Map<String, Object> data, String content, String matter, String language, String orig) {}

    /** YAML 1.2 core booleans (true/false only), like js-yaml. */
    private static final class Yaml12Resolver extends Resolver {
        @Override
        public void addImplicitResolver(Tag tag, Pattern regexp, String first) {
            if (Tag.BOOL.equals(tag)) {
                super.addImplicitResolver(tag, Pattern.compile("^(?:true|True|TRUE|false|False|FALSE)$"), "tTfF");
            } else {
                super.addImplicitResolver(tag, regexp, first);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadYaml(String text) {
        LoaderOptions lo = new LoaderOptions();
        DumperOptions dop = new DumperOptions();
        Yaml yaml = new Yaml(new SafeConstructor(lo), new Representer(dop), dop, lo, new Yaml12Resolver());
        Object v = yaml.load(text);
        if (v == null) return new LinkedHashMap<>();
        if (!(v instanceof Map<?, ?> m)) throw new IllegalArgumentException("frontmatter is not a mapping");
        Map<String, Object> out = new LinkedHashMap<>();
        ((Map<Object, Object>) m).forEach((k, val) -> out.put(String.valueOf(k), val));
        return out;
    }

    /** Equivalent of `matter(content, {})`. Throws on invalid YAML. */
    static Matter matter(String input) {
        String str = input;
        if (str.startsWith("\uFEFF")) str = str.substring(1);
        if (!str.startsWith("---") || (str.length() > 3 && str.charAt(3) == '-')) {
            return new Matter(new LinkedHashMap<>(), str, "", "", input);
        }
        String rest = str.substring(3);
        int nl = rest.indexOf('\n');
        String language = nl < 0 ? rest.trim() : rest.substring(0, nl).trim();
        if (!language.isEmpty() && language.indexOf(' ') < 0 && nl >= 0) {
            rest = rest.substring(language.length());
        } else {
            language = "";
        }
        int len = rest.length();
        int close = rest.indexOf("\n---");
        if (close < 0) close = len;
        String matterText = rest.substring(0, close);
        String block = matterText.replaceAll("(?m)^\\s*#[^\\n]+", "").trim();
        Map<String, Object> data;
        if (block.isEmpty()) data = new LinkedHashMap<>();
        else data = loadYaml(matterText);
        String content;
        if (close == len) {
            content = "";
        } else {
            content = rest.substring(close + 4);
            if (content.startsWith("\r")) content = content.substring(1);
            if (content.startsWith("\n")) content = content.substring(1);
        }
        return new Matter(data, content, matterText, language, input);
    }

    public static Matter parse(String content) {
        // Upstream passes options to bypass gray-matter's content cache; there is no cache here.
        try {
            return matter(content);
        } catch (RuntimeException e) {
            return matter(sanitize(content));
        }
    }

    public static Optional<Matter> parseOption(String content) {
        try {
            return Optional.of(parse(content));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Join a legacy separate `variant` into a string `model` so it survives native decoding. */
    public static Map<String, Object> joinLegacyVariant(Map<String, Object> data) {
        if (!(data.get("model") instanceof String model) || model.contains("#")) return data;
        if (!(data.get("variant") instanceof String variant) || !variant.matches("[^#]+")) return data;
        Map<String, Object> out = new LinkedHashMap<>(data);
        out.put("model", model + "#" + variant);
        return out;
    }

    private static final Pattern FRONTMATTER = Pattern.compile("^---\\r?\\n(.*?)\\r?\\n---", Pattern.DOTALL);
    private static final Pattern ENTRY = Pattern.compile("^([a-zA-Z_][a-zA-Z0-9_]*)\\s*:\\s*(.*)$");

    /**
     * Other coding agents accept unquoted colons and leading tags like `[Tag] text` in frontmatter values. Retry
     * those values as YAML block scalars so existing config files keep working.
     */
    public static String sanitize(String content) {
        Matcher match = FRONTMATTER.matcher(content);
        if (!match.find()) return content;
        String frontmatter = match.group(1);
        FlowState[] flow = {null};
        List<String> result = new ArrayList<>();
        for (String line : frontmatter.split("\\r?\\n", -1)) {
            if (flow[0] != null) {
                flow[0] = scanFlow(line, flow[0]).state();
                result.add(line);
                continue;
            }
            String trimmed = line.strip();
            if (trimmed.startsWith("#") || trimmed.isEmpty() || Character.isWhitespace(line.charAt(0))) {
                result.add(line);
                continue;
            }
            Matcher entry = ENTRY.matcher(line);
            if (!entry.matches()) {
                result.add(line);
                continue;
            }
            String key = entry.group(1);
            String value = entry.group(2).strip();
            if (value.isEmpty() || value.startsWith("\"") || value.startsWith("'")) {
                result.add(line);
                continue;
            }
            if (value.startsWith("[") || value.startsWith("{")) {
                Scan scan = scanFlow(value, new FlowState(new ArrayList<>(), null));
                if (scan.status().equals("open")) flow[0] = scan.state();
                if (!scan.status().equals("trailing")) {
                    result.add(line);
                    continue;
                }
                result.add(key + ": |-");
                result.add("  " + value);
                continue;
            }
            if (!value.contains(":") || isValidYaml(line)) {
                result.add(line);
                continue;
            }
            result.add(key + ": |-");
            result.add("  " + value);
        }
        String joined = String.join("\n", result);
        int at = content.indexOf(frontmatter);
        return content.substring(0, at) + joined + content.substring(at + frontmatter.length());
    }

    private static boolean isValidYaml(String line) {
        try {
            matter("---\n" + line + "\n---");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    record FlowState(List<Character> stack, Character quote) {}

    record Scan(String status, FlowState state) {}

    private static boolean isFlowBoundary(char c) {
        return Character.isWhitespace(c) || c == '[' || c == '{' || c == ',' || c == ':';
    }

    static Scan scanFlow(String text, FlowState state) {
        List<Character> stack = new ArrayList<>(state.stack());
        Character quote = state.quote();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quote != null && quote == '"') {
                if (ch == '\\') {
                    i++;
                    continue;
                }
                if (ch == '"') quote = null;
                continue;
            }
            if (quote != null && quote == '\'') {
                if (ch == '\'') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    quote = null;
                }
                continue;
            }
            if ((ch == '"' || ch == '\'') && (i == 0 || isFlowBoundary(text.charAt(i - 1)))) {
                quote = ch;
                continue;
            }
            if (ch == '#' && (i == 0 || Character.isWhitespace(text.charAt(i - 1)))) break;
            if (ch == '[') {
                stack.add(']');
                continue;
            }
            if (ch == '{') {
                stack.add('}');
                continue;
            }
            if (ch == ']' || ch == '}') {
                if (stack.isEmpty() || stack.get(stack.size() - 1) != ch) return new Scan("invalid", null);
                stack.remove(stack.size() - 1);
                if (stack.isEmpty()) {
                    String rest = text.substring(i + 1).strip();
                    if (rest.isEmpty() || rest.startsWith("#")) return new Scan("closed", null);
                    return new Scan("trailing", null);
                }
            }
        }
        return new Scan("open", new FlowState(stack, quote));
    }
}
