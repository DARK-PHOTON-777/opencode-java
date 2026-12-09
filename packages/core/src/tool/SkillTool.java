package opencode.core.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Effect;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolFailure;
import opencode.core.Skill;

/** Reduced port of tool/plugin/skill.ts: loads a skill's body plus a sampled list of its files. */
public final class SkillTool {
    static final int MAX_FILES = 10;
    private static final ObjectMapper JSON = new ObjectMapper();

    private SkillTool() {}

    public static Tool tool(Skill.Registry registry) {
        ObjectNode s = JSON.createObjectNode();
        s.put("type", "object");
        s.putObject("properties").putObject("name").put("type", "string")
                .put("description", "The name of an available skill or a skill explicitly referenced by the user");
        s.putArray("required").add("name");
        return new Tool(
                "skill",
                "Load a specialized skill's instructions and resources into the current conversation when the task at hand matches its description.\n\n"
                        + "The skill name must match an available skill or a skill explicitly referenced by the user.",
                s,
                (input, ctx) -> Effect.suspend(() -> run(registry, input)));
    }

    private static Effect<String, ToolFailure> run(Skill.Registry registry, JsonNode input) {
        JsonNode n = input.has("name") ? input.get("name") : input.get("id");
        String name = n != null && n.isTextual() ? n.asText() : "";
        var found = registry.get(name);
        if (found.isEmpty()) {
            String avail = registry.list().stream().map(Skill.Info::name).collect(Collectors.joining(", "));
            return Effect.fail(new ToolFailure("Unable to load skill " + name + ". Available skills: "
                    + (avail.isEmpty() ? "none" : avail)));
        }
        Skill.Info skill = found.get();
        Path dir = Path.of(skill.path()).getParent();
        List<String> files = new ArrayList<>();
        if (dir != null && Files.isDirectory(dir)) {
            try (Stream<Path> w = Files.walk(dir)) {
                w.filter(Files::isRegularFile)
                        .filter(p -> !p.getFileName().toString().equals(Skill.MANIFEST))
                        .filter(p -> !hidden(dir, p))
                        .map(p -> p.toAbsolutePath().toString())
                        .sorted()
                        .limit(MAX_FILES)
                        .forEach(files::add);
            } catch (IOException e) {
                return Effect.fail(new ToolFailure("Unable to load skill " + name + ": " + e.getMessage()));
            }
        }
        return Effect.succeed(output(skill, dir == null ? "" : dir.toString(), files));
    }

    private static boolean hidden(Path root, Path p) {
        for (Path seg : root.relativize(p)) {
            String s = seg.toString();
            if (s.equals(".git") || s.equals("node_modules")) return true;
        }
        return false;
    }

    static String output(Skill.Info skill, String directory, List<String> files) {
        List<String> out = new ArrayList<>(List.of(
                "<skill_content name=\"" + skill.name() + "\">",
                "# Skill: " + skill.name(),
                "",
                skill.content().strip(),
                "",
                "Base directory for this skill: " + directory,
                "Relative paths in this skill (e.g., scripts/, reference/) are relative to this base directory.",
                "Note: file list is sampled.",
                "",
                "<skill_files>"));
        files.forEach(f -> out.add("<file>" + f + "</file>"));
        out.add("</skill_files>");
        out.add("</skill_content>");
        return String.join("\n", out);
    }
}
