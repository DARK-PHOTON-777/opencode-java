package opencode.core.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import effect4j.Effect;
import effect4j.Eff;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of config/variable.ts ({@code export * as ConfigVariable}).
 *
 * <p>The source may be a file path ({@code path}) or a virtual source ({@code source} + {@code dir}); see
 * {@link SubstituteInput}. Upstream's FSUtil file read is replaced by a java.nio read; a missing or unreadable
 * {@code {file:...}} reference substitutes empty and logs a warning (the log carries the details in its message,
 * since Effect.logWarning here takes a plain message).
 */
public final class Variable {
    private Variable() {}

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper JSONC = new ObjectMapper()
            .configure(JsonParser.Feature.ALLOW_COMMENTS, true)
            .configure(JsonReadFeature.ALLOW_TRAILING_COMMA.mappedFeature(), true);
    private static final Pattern ENV = Pattern.compile("\\{env:([^}]+)\\}");
    private static final Pattern FILE = Pattern.compile("\\{file:[^}]+\\}");

    /** Upstream {@code ParseSource}: a file ({@code type: "path"}) or a virtual source ({@code type: "virtual"}). */
    public sealed interface ParseSource permits PathSource, VirtualSource {}

    public record PathSource(String path) implements ParseSource {}

    public record VirtualSource(String source, String dir) implements ParseSource {}

    /**
     * Upstream {@code SubstituteInput}. {@code env} may be null (use the process environment only); {@code references}
     * may be null, otherwise it collects the resolved path of every {file:path} the text reads.
     */
    public record SubstituteInput(ParseSource source, String text, Map<String, String> env, Set<String> references) {}

    /** Upstream {@code replaceEnv}: {@code escape} JSON-escapes each value. */
    static String replaceEnv(String text, Map<String, String> env, boolean escape) {
        Matcher m = ENV.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = env != null ? env.get(name) : null;
            if (value == null) value = System.getenv(name);
            if (value == null || value.isEmpty()) value = "";
            String replacement = escape ? jsonString(value) : value;
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** {@code JSON.stringify(value).slice(1, -1)}. */
    static String jsonString(String value) {
        try {
            String quoted = JSON.writeValueAsString(value);
            return quoted.substring(1, quoted.length() - 1);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** True when the text parses as JSON with comments and trailing commas (upstream: no jsonc-parser errors). */
    static boolean parsesAsJsonc(String text) {
        try {
            JsonNode ignored = JSONC.readTree(text);
            return ignored != null;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** Apply {env:VAR} substitutions to JSON/JSONC config text, escaping only when raw values break JSON. */
    public static String substituteEnv(String text, Map<String, String> env) {
        if (!text.contains("{env:")) return text;
        String raw = replaceEnv(text, env, false);
        if (parsesAsJsonc(raw)) return raw;
        return replaceEnv(text, env, true);
    }

    /** Upstream {@code substitute}: apply {env:VAR} and {file:path} substitutions to config text. */
    public static Effect<String, Void> substitute(SubstituteInput input) {
        return Effect.fn("ConfigVariable.substitute", () -> {
            if (!input.text().contains("{file:")) return substituteEnv(input.text(), input.env());
            // Escape only when raw values break the JSON (e.g. Windows paths), so configs that parse today keep their meaning.
            String raw = Eff.await(substituteFiles(input, replaceEnv(input.text(), input.env(), false)));
            if (input.text().contains("{env:") && !parsesAsJsonc(raw)) {
                return Eff.await(substituteFiles(input, replaceEnv(input.text(), input.env(), true)));
            }
            return raw;
        });
    }

    private static Effect<String, Void> substituteFiles(SubstituteInput input, String text) {
        return Effect.fnUntraced(() -> {
            String configDir;
            String configSource;
            if (input.source() instanceof PathSource p) {
                configDir = Path.of(p.path()).toAbsolutePath().getParent().toString();
                configSource = p.path();
            } else {
                VirtualSource v = (VirtualSource) input.source();
                configDir = v.dir();
                configSource = v.source();
            }
            StringBuilder out = new StringBuilder();
            int cursor = 0;
            Matcher m = FILE.matcher(text);
            while (m.find()) {
                String token = m.group();
                int index = m.start();
                out.append(text, cursor, index);

                int lineStart = text.lastIndexOf('\n', index - 1) + 1;
                String prefix = text.substring(lineStart, index).stripLeading();
                if (prefix.startsWith("//")) {
                    out.append(token);
                    cursor = index + token.length();
                    continue;
                }

                String filePath = token.substring("{file:".length(), token.length() - 1);
                String expandedPath = filePath.startsWith("~/")
                        ? Path.of(System.getProperty("user.home"), filePath.substring(2)).toString()
                        : filePath;
                String resolvedPath = Path.of(configDir).resolve(expandedPath).toAbsolutePath().normalize().toString();
                if (input.references() != null) input.references().add(resolvedPath);
                // Like a missing {env:VAR}, a missing or unreadable file substitutes empty so one stale secret
                // reference cannot take down every Location that loads this config.
                String fileContent;
                try {
                    fileContent = Files.readString(Path.of(resolvedPath), StandardCharsets.UTF_8);
                } catch (IOException | RuntimeException e) {
                    Eff.await(Effect.logWarning("config file reference is missing or unreadable: source="
                            + configSource + " reference=" + token + " path=" + resolvedPath));
                    fileContent = "";
                }

                out.append(jsonString(fileContent.strip()));
                cursor = index + token.length();
            }
            out.append(text, cursor, text.length());
            return out.toString();
        });
    }
}
