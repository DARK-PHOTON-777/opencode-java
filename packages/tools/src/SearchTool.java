package opencode.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import effect4j.Effect;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import opencode.ai.Tool;
import opencode.ai.Tool.ToolFailure;

/** Reduced port of search.ts: pure-Java grep and glob tools. */
public final class SearchTool {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_GREP = 200;
    static final int MAX_GLOB = 500;

    private SearchTool() {}

    private static ObjectNode schema(String[] required, String... props) {
        ObjectNode s = JSON.createObjectNode().put("type", "object");
        ObjectNode p = s.putObject("properties");
        for (String n : props) p.putObject(n).put("type", "string");
        var req = s.putArray("required");
        for (String r : required) req.add(r);
        return s;
    }

    private static Path resolve(Path root, JsonNode in) {
        String p = in.path("path").asText("");
        if (p.isEmpty()) return root;
        Path x = Path.of(p);
        return x.isAbsolute() ? x : root.resolve(x);
    }

    private static boolean skipDir(Path dir) {
        Path n = dir.getFileName();
        return n != null && n.toString().equals(".git");
    }

    private static boolean binary(Path f) throws IOException {
        try (var in = Files.newInputStream(f)) {
            byte[] buf = in.readNBytes(8000);
            for (byte b : buf) if (b == 0) return true;
        }
        return false;
    }

    public static Tool grep(Path root) {
        return ToolSupport.of(
                "grep",
                "Search file contents with a Java regular expression. Returns matches as file:line: text.",
                schema(new String[] {"pattern"}, "pattern", "path", "include"),
                (in, ctx) -> Effect.suspend(() -> {
                    Pattern pat;
                    try {
                        pat = Pattern.compile(in.path("pattern").asText(""));
                    } catch (Exception e) {
                        return Effect.fail(new ToolFailure("Invalid regex: " + e.getMessage()));
                    }
                    Path base = resolve(root, in);
                    if (!Files.exists(base)) return Effect.fail(new ToolFailure("Path not found: " + base));
                    String inc = in.path("include").asText("");
                    PathMatcher m = inc.isEmpty() ? null : FileSystems.getDefault().getPathMatcher("glob:" + inc);
                    List<String> out = new ArrayList<>();
                    boolean[] truncated = {false};
                    try {
                        Files.walkFileTree(base, new SimpleFileVisitor<>() {
                            @Override
                            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
                                return !d.equals(base) && skipDir(d) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                                if (!a.isRegularFile()) return FileVisitResult.CONTINUE;
                                if (m != null && !m.matches(f.getFileName()) && !m.matches(base.relativize(f)))
                                    return FileVisitResult.CONTINUE;
                                try {
                                    if (binary(f)) return FileVisitResult.CONTINUE;
                                    List<String> lines = Files.readAllLines(f, StandardCharsets.ISO_8859_1);
                                    String rel = root.relativize(f).toString().replace('\\', '/');
                                    if (!f.startsWith(root)) rel = f.toString();
                                    for (int i = 0; i < lines.size(); i++) {
                                        if (pat.matcher(lines.get(i)).find()) {
                                            if (out.size() >= MAX_GREP) {
                                                truncated[0] = true;
                                                return FileVisitResult.TERMINATE;
                                            }
                                            out.add(rel + ":" + (i + 1) + ": " + lines.get(i));
                                        }
                                    }
                                } catch (IOException | RuntimeException e) {
                                    // unreadable file: skip
                                }
                                return FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFileFailed(Path f, IOException e) {
                                return FileVisitResult.CONTINUE;
                            }
                        });
                    } catch (IOException e) {
                        return Effect.fail(new ToolFailure("grep failed: " + e.getMessage()));
                    }
                    if (out.isEmpty()) return Effect.succeed("No matches found");
                    String res = String.join("\n", out);
                    if (truncated[0])
                        res += "\n(Results truncated: showing first " + MAX_GREP + " matches. Narrow your search.)";
                    return Effect.succeed(res);
                }));
    }

    public static Tool glob(Path root) {
        return ToolSupport.of(
                "glob",
                "Find files by glob pattern (e.g. **/*.java). Returns sorted relative paths.",
                schema(new String[] {"pattern"}, "pattern", "path"),
                (in, ctx) -> Effect.suspend(() -> {
                    PathMatcher m;
                    try {
                        m = FileSystems.getDefault().getPathMatcher("glob:" + in.path("pattern").asText(""));
                    } catch (Exception e) {
                        return Effect.fail(new ToolFailure("Invalid glob: " + e.getMessage()));
                    }
                    Path base = resolve(root, in);
                    if (!Files.isDirectory(base)) return Effect.fail(new ToolFailure("Directory not found: " + base));
                    List<String> out = new ArrayList<>();
                    try {
                        Files.walkFileTree(base, new SimpleFileVisitor<>() {
                            @Override
                            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
                                return !d.equals(base) && skipDir(d) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                                Path rel = base.relativize(f);
                                if (a.isRegularFile() && (m.matches(rel) || (rel.getNameCount() == 1 && m.matches(rel))))
                                    out.add(rel.toString().replace('\\', '/'));
                                return FileVisitResult.CONTINUE;
                            }

                            @Override
                            public FileVisitResult visitFileFailed(Path f, IOException e) {
                                return FileVisitResult.CONTINUE;
                            }
                        });
                    } catch (IOException e) {
                        return Effect.fail(new ToolFailure("glob failed: " + e.getMessage()));
                    }
                    if (out.isEmpty()) return Effect.succeed("No files found");
                    java.util.Collections.sort(out);
                    boolean trunc = out.size() > MAX_GLOB;
                    String res = String.join("\n", trunc ? out.subList(0, MAX_GLOB) : out);
                    if (trunc) res += "\n(Results truncated: showing first " + MAX_GLOB + " of " + out.size() + " files.)";
                    return Effect.succeed(res);
                }));
    }
}
