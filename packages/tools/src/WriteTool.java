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

/** Writes a file (creating parent directories, overwriting existing content). */
public final class WriteTool {
    private static final ObjectMapper JSON = new ObjectMapper();

    private WriteTool() {}

    public static Tool tool(Path root) {
        ObjectNode schema = JSON.createObjectNode().put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("path").put("type", "string")
                .put("description", "File path, absolute or relative to the working directory");
        props.putObject("content").put("type", "string").put("description", "Full file content to write");
        schema.putArray("required").add("path").add("content");
        return ToolSupport.of(
                "write",
                "Write a file, creating parent directories and overwriting any existing file.",
                schema,
                (input, ctx) -> Effect.suspend(() -> run(root, input)));
    }

    private static Effect<String, ToolFailure> run(Path root, JsonNode input) {
        if (!input.path("path").isTextual() || input.path("path").asText().isEmpty()) {
            return Effect.fail(new ToolFailure("write: \"path\" is required"));
        }
        if (!input.path("content").isTextual()) {
            return Effect.fail(new ToolFailure("write: \"content\" is required"));
        }
        Path p = root.resolve(input.get("path").asText());
        byte[] bytes = input.get("content").asText().getBytes(StandardCharsets.UTF_8);
        try {
            if (Files.isDirectory(p)) return Effect.fail(new ToolFailure("Path is a directory: " + p));
            Path parent = p.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.write(p, bytes);
        } catch (IOException | RuntimeException e) {
            return Effect.fail(new ToolFailure("Failed to write " + p + ": " + e.getMessage()));
        }
        return Effect.succeed("Wrote " + bytes.length + " bytes to " + p);
    }
}
