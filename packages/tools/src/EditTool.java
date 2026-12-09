package opencode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Effect;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolFailure;

/** Exact-string replacement edit. */
public final class EditTool {
    private static final ObjectMapper JSON = new ObjectMapper();

    private EditTool() {}

    public static Tool tool(Path root) {
        ObjectNode schema = JSON.createObjectNode().put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("path").put("type", "string")
                .put("description", "File path, absolute or relative to the working directory");
        props.putObject("oldString").put("type", "string").put("description", "Exact text to replace");
        props.putObject("newString").put("type", "string").put("description", "Replacement text");
        props.putObject("replaceAll").put("type", "boolean")
                .put("description", "Replace every occurrence instead of requiring a unique match");
        schema.putArray("required").add("path").add("oldString").add("newString");
        return ToolSupport.of(
                "edit",
                "Replace exact text in a file. Fails if oldString is not found, or matches multiple times "
                        + "without replaceAll. An empty oldString creates a nonexistent or empty file with newString.",
                schema,
                (input, ctx) -> Effect.suspend(() -> run(root, input)));
    }

    private static Effect<String, ToolFailure> fail(String m) {
        return Effect.fail(new ToolFailure(m));
    }

    private static Effect<String, ToolFailure> run(Path root, JsonNode input) {
        if (!input.path("path").isTextual() || input.path("path").asText().isEmpty()) {
            return fail("edit: \"path\" is required");
        }
        if (!input.path("oldString").isTextual() || !input.path("newString").isTextual()) {
            return fail("edit: \"oldString\" and \"newString\" are required");
        }
        Path p = root.resolve(input.get("path").asText());
        String oldS = input.get("oldString").asText();
        String newS = input.get("newString").asText();
        boolean all = input.path("replaceAll").asBoolean(false);
        if (oldS.equals(newS)) return fail("No changes to apply: oldString and newString are identical.");
        try {
            if (Files.isDirectory(p)) return fail("Path is a directory: " + p);
            String content = Files.exists(p) ? Files.readString(p, StandardCharsets.UTF_8) : null;
            if (oldS.isEmpty()) {
                if (content != null && !content.isEmpty()) {
                    return fail("oldString is empty but file " + p + " is not empty; provide text to match.");
                }
                Path parent = p.getParent();
                if (parent != null) Files.createDirectories(parent);
                Files.writeString(p, newS, StandardCharsets.UTF_8);
                return Effect.succeed("Created " + p);
            }
            if (content == null) return fail("File not found: " + p);
            int first = content.indexOf(oldS);
            if (first < 0) return fail("oldString not found in " + p);
            int count = 0;
            for (int i = first; i >= 0; i = content.indexOf(oldS, i + oldS.length())) count++;
            if (count > 1 && !all) {
                return fail("Found " + count + " matches for oldString in " + p
                        + ". Provide more surrounding context to make it unique, or set replaceAll to true.");
            }
            String out = all ? content.replace(oldS, newS) : content.substring(0, first) + newS
                    + content.substring(first + oldS.length());
            Files.writeString(p, out, StandardCharsets.UTF_8);
            return Effect.succeed("Edited " + p + " (" + count + (count == 1 ? " replacement)" : " replacements)"));
        } catch (IOException | RuntimeException e) {
            return fail("Failed to edit " + p + ": " + e.getMessage());
        }
    }
}
