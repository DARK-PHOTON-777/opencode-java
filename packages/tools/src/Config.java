package opencode.tools;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Slim port of config.ts + config/variable.ts: layered JSONC config with {env:VAR} / {file:path} substitution. */
public record Config(Provider provider, String systemPrompt, int maxSteps, List<String> skillPaths,
        boolean skillsAsTools) {
    public static final int DEFAULT_MAX_STEPS = 25;

    public record Provider(String baseUrl, String apiKey, String model, Double temperature, Integer maxTokens) {}

    public static final class ConfigError extends RuntimeException {
        public ConfigError(String message) {
            super(message);
        }

        public ConfigError(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(JsonParser.Feature.ALLOW_COMMENTS)
            .enable(JsonParser.Feature.ALLOW_TRAILING_COMMA)
            .build();
    private static final Pattern ENV = Pattern.compile("\\{env:([^}]+)\\}");
    private static final Pattern FILE = Pattern.compile("\\{file:[^}]+\\}");

    public static Config load(Path projectDir, Path home, Path explicitFile) {
        return load(projectDir, home, explicitFile, System.getenv());
    }

    public static Config load(Path projectDir, Path home, Path explicitFile, Map<String, String> env) {
        List<Path> files = new ArrayList<>();
        Path g = home.resolve(".config/opencode");
        files.add(g.resolve("opencode.json"));
        files.add(g.resolve("opencode.jsonc"));
        files.add(projectDir.resolve("opencode.json"));
        files.add(projectDir.resolve("opencode.jsonc"));
        if (explicitFile != null) {
            if (!Files.isRegularFile(explicitFile)) throw new ConfigError("Config file not found: " + explicitFile);
            files.add(explicitFile);
        }
        ObjectNode merged = JSON.createObjectNode();
        for (Path f : files) {
            if (!Files.isRegularFile(f)) continue;
            merged = merge(merged, parseFile(f, env));
        }
        return fromTree(merged);
    }

    static ObjectNode parseFile(Path file, Map<String, String> env) {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ConfigError("Failed to read config " + file + ": " + e.getMessage(), e);
        }
        text = substitute(text, file.toAbsolutePath().getParent(), env);
        try {
            JsonNode n = JSON.readTree(text);
            if (n == null || n.isMissingNode() || n.isNull()) return JSON.createObjectNode();
            if (!n.isObject()) throw new ConfigError("Config " + file + " must be a JSON object");
            return (ObjectNode) n;
        } catch (IOException e) {
            throw new ConfigError("Invalid config " + file + ": " + e.getMessage(), e);
        }
    }

    private static boolean parses(String text) {
        try {
            JSON.readTree(text);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String replaceEnv(String text, Map<String, String> env, boolean escape) {
        Matcher m = ENV.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = env.get(m.group(1));
            if (v == null) v = "";
            if (escape) v = escapeJson(v);
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String escapeJson(String v) {
        String s = JSON.valueToTree(v).toString();
        return s.substring(1, s.length() - 1);
    }

    /** Apply {env:VAR} and {file:path} substitutions; escaping is used only when raw values break the JSON. */
    static String substitute(String text, Path configDir, Map<String, String> env) {
        if (!text.contains("{env:") && !text.contains("{file:")) return text;
        String raw = substituteFiles(replaceEnv(text, env, false), configDir, false);
        if (!text.contains("{env:") && !text.contains("{file:") || parses(raw)) return raw;
        return substituteFiles(replaceEnv(text, env, true), configDir, true);
    }

    private static String substituteFiles(String text, Path configDir, boolean escape) {
        Matcher m = FILE.matcher(text);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (m.find()) {
            String token = m.group();
            int lineStart = text.lastIndexOf('\n', m.start() - 1) + 1;
            String prefix = text.substring(lineStart, m.start()).stripLeading();
            out.append(text, cursor, m.start());
            cursor = m.end();
            if (prefix.startsWith("//")) {
                out.append(token);
                continue;
            }
            String p = token.substring("{file:".length(), token.length() - 1);
            if (p.startsWith("~/")) p = System.getProperty("user.home") + "/" + p.substring(2);
            Path resolved = configDir.resolve(p).normalize();
            String content = "";
            try {
                content = Files.readString(resolved, StandardCharsets.UTF_8).trim();
            } catch (IOException e) {
                // like a missing env var: substitute empty
            }
            out.append(escape ? escapeJson(content) : content);
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }

    /** Deep-merge objects; any other value (including arrays) in {@code over} replaces {@code base}. */
    static ObjectNode merge(ObjectNode base, ObjectNode over) {
        ObjectNode out = base.deepCopy();
        Iterator<Map.Entry<String, JsonNode>> it = over.fields();
        while (it.hasNext()) {
            var e = it.next();
            JsonNode cur = out.get(e.getKey());
            if (cur != null && cur.isObject() && e.getValue().isObject()) {
                out.set(e.getKey(), merge((ObjectNode) cur, (ObjectNode) e.getValue()));
            } else {
                out.set(e.getKey(), e.getValue().deepCopy());
            }
        }
        return out;
    }

    private static String str(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v != null && v.isTextual() ? v.asText() : null;
    }

    static Config fromTree(ObjectNode root) {
        JsonNode p = root.path("provider");
        String baseUrl = str(p, "baseUrl");
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new ConfigError("Missing provider.baseUrl: set it in opencode.json (e.g. {\"provider\": {\"baseUrl\": \"http://localhost:11434/v1\", \"model\": \"...\"}})");
        }
        Double temp = p.hasNonNull("temperature") && p.get("temperature").isNumber() ? p.get("temperature").asDouble() : null;
        Integer maxTokens = p.hasNonNull("maxTokens") && p.get("maxTokens").isNumber() ? p.get("maxTokens").asInt() : null;
        Provider provider = new Provider(baseUrl, str(p, "apiKey"), str(p, "model"), temp, maxTokens);
        int maxSteps = root.path("maxSteps").isInt() && root.get("maxSteps").asInt() > 0
                ? root.get("maxSteps").asInt()
                : DEFAULT_MAX_STEPS;
        List<String> paths = new ArrayList<>();
        JsonNode sp = root.path("skills").path("paths");
        if (sp.isArray()) sp.forEach(x -> {
            if (x.isTextual()) paths.add(x.asText());
        });
        JsonNode asTools = root.path("skills").path("asTools");
        boolean skillsAsTools = asTools.isBoolean() && asTools.booleanValue();
        return new Config(provider, str(root, "systemPrompt"), maxSteps, List.copyOf(paths), skillsAsTools);
    }
}
