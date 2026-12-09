package opencode.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.yaml.snakeyaml.Yaml;

/** Reduced skill discovery: finds SKILL.md files under roots and parses their YAML frontmatter. */
public final class SkillScanner {
    private SkillScanner() {}

    public record Result(List<Skill.Info> skills, List<String> warnings) {}

    public static List<Path> defaultRoots(Path projectDir, Path home) {
        return List.of(
                projectDir.resolve(".opencode/skill"),
                projectDir.resolve(".opencode/skills"),
                projectDir.resolve(".claude/skills"),
                home.resolve(".config/opencode/skill"),
                home.resolve(".config/opencode/skills"),
                home.resolve(".claude/skills"));
    }

    public static Result scan(List<Path> roots) {
        List<Skill.Info> skills = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<String, Path> seen = new LinkedHashMap<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) continue;
            List<Path> found = new ArrayList<>();
            try {
                Files.walkFileTree(root, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                        String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
                        return !dir.equals(root) && (n.equals(".git") || n.equals("node_modules"))
                                ? FileVisitResult.SKIP_SUBTREE
                                : FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                        if (f.getFileName().toString().equals(Skill.MANIFEST)) found.add(f);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path f, IOException e) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException e) {
                warnings.add("Failed to scan " + root + ": " + e.getMessage());
            }
            found.sort(null);
            for (Path file : found) {
                Optional<Skill.Info> parsed;
                try {
                    parsed = parse(file, warnings);
                } catch (IOException e) {
                    warnings.add("Failed to read " + file + ": " + e.getMessage());
                    continue;
                }
                if (parsed.isEmpty()) continue;
                Skill.Info info = parsed.get();
                Path prior = seen.putIfAbsent(info.id(), file);
                if (prior != null) {
                    warnings.add("Duplicate skill \"" + info.id() + "\" at " + file + " ignored; using " + prior);
                    continue;
                }
                skills.add(info);
            }
        }
        return new Result(List.copyOf(skills), List.copyOf(warnings));
    }

    public static void registerAll(Skill.Registry registry, Result result) {
        result.skills().forEach(registry::register);
    }

    @SuppressWarnings("unchecked")
    static Optional<Skill.Info> parse(Path file, List<String> warnings) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        if (!text.startsWith("---\n")) {
            warnings.add("Skipped " + file + ": missing frontmatter");
            return Optional.empty();
        }
        int end = text.indexOf("\n---", 3);
        while (end >= 0 && end + 4 < text.length() && text.charAt(end + 4) != '\n') end = text.indexOf("\n---", end + 1);
        if (end < 0) {
            warnings.add("Skipped " + file + ": unterminated frontmatter");
            return Optional.empty();
        }
        String yaml = text.substring(4, end + 1);
        String body = end + 5 <= text.length() ? text.substring(Math.min(text.length(), end + 5)) : "";
        Object data;
        try {
            data = new Yaml().load(yaml);
        } catch (RuntimeException e) {
            warnings.add("Skipped " + file + ": invalid frontmatter: " + e.getMessage());
            return Optional.empty();
        }
        if (!(data instanceof Map<?, ?> m)) {
            warnings.add("Skipped " + file + ": frontmatter is not a mapping");
            return Optional.empty();
        }
        Object name = ((Map<Object, Object>) m).get("name");
        Object desc = ((Map<Object, Object>) m).get("description");
        if (!(name instanceof String n) || n.isBlank()) {
            warnings.add("Skipped " + file + ": missing name");
            return Optional.empty();
        }
        if (!(desc instanceof String d) || d.isBlank()) {
            warnings.add("Skipped " + file + ": missing description");
            return Optional.empty();
        }
        return Optional.of(new Skill.Info(n, n, d, file.toAbsolutePath().toString(), body));
    }
}
