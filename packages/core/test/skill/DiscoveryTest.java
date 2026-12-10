package opencode.core.skill;

import static effect4j.test.Expect.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import effect4j.Eff;
import effect4j.test.T;
import effect4j.test.Tmp;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of core/test/skill-discovery.test.ts ("SkillDiscovery.pull"). */
class DiscoveryTest {
    static final ObjectMapper JSON = new ObjectMapper();

    /** The local catalog server and cache of one test (upstream {@code fixture}). */
    static final class Catalog implements AutoCloseable {
        final Tmp.Dir tmp;
        final HttpServer server;
        final String base;
        final List<String> requests = new CopyOnWriteArrayList<>();
        volatile List<Map<String, Object>> skills = List.of();
        volatile Map<String, String> files = Map.of();

        Catalog(Tmp.Dir tmp) throws IOException {
            this.tmp = tmp;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                requests.add("http://127.0.0.1:" + server.getAddress().getPort() + path);
                String body;
                if (path.equals("/catalog/index.json")) {
                    body = JSON.writeValueAsString(Map.of("skills", skills));
                } else {
                    body = files.get(path);
                }
                byte[] bytes = (body == null ? "Not Found" : body).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
            base = "http://127.0.0.1:" + server.getAddress().getPort() + "/catalog/";
        }

        record Pulled(List<String> directories, List<String> requests) {}

        /** Upstream {@code catalog.pull(skills, files)}: a fresh service per pull, sharing the disk cache. */
        Pulled pull(List<Map<String, Object>> skills, Map<String, String> files) {
            this.skills = skills;
            this.files = files;
            requests.clear();
            List<String> directories = T.live(() -> Eff.await(Discovery.create(tmp.str()).pull(base)));
            return new Pulled(directories, new ArrayList<>(requests));
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    static Map<String, Object> skill(String name, String version, String... files) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        if (version != null) m.put("version", version);
        m.put("files", List.of(files));
        return m;
    }

    static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("rejects skill name traversal without fetching files")
    void rejectsNameTraversal() throws IOException {
        try (Tmp.Dir tmp = Tmp.dir(); Catalog catalog = new Catalog(tmp)) {
            Catalog.Pulled result = catalog.pull(List.of(skill("../outside", null, "SKILL.md")), Map.of());
            expect(result.directories()).toEqual(List.of());
            expect(result.requests()).toEqual(List.of(catalog.base + "index.json"));
            expect(Files.list(tmp.path).count()).toBe(0L);
        }
    }

    @Test
    @DisplayName("rejects file traversal without fetching files")
    void rejectsFileTraversal() throws IOException {
        try (Tmp.Dir tmp = Tmp.dir(); Catalog catalog = new Catalog(tmp)) {
            Catalog.Pulled result = catalog.pull(List.of(skill("deploy", null, "SKILL.md", "../outside.md")), Map.of());
            expect(result.directories()).toEqual(List.of());
            expect(result.requests()).toEqual(List.of(catalog.base + "index.json"));
            expect(Files.list(tmp.path).count()).toBe(0L);
        }
    }

    @Test
    @DisplayName("rejects absolute file paths without fetching files")
    void rejectsAbsolute() throws IOException {
        try (Tmp.Dir tmp = Tmp.dir(); Catalog catalog = new Catalog(tmp)) {
            Catalog.Pulled result = catalog.pull(List.of(skill("deploy", null, "SKILL.md", "/tmp/outside.md")), Map.of());
            expect(result.directories()).toEqual(List.of());
            expect(result.requests()).toEqual(List.of(catalog.base + "index.json"));
            expect(Files.list(tmp.path).count()).toBe(0L);
        }
    }

    @Test
    @DisplayName("rejects cross-origin file URLs without fetching files")
    void rejectsCrossOrigin() throws IOException {
        try (Tmp.Dir tmp = Tmp.dir(); Catalog catalog = new Catalog(tmp)) {
            Catalog.Pulled result = catalog.pull(
                    List.of(skill("deploy", null, "SKILL.md", "https://evil.example.test/outside.md")), Map.of());
            expect(result.directories()).toEqual(List.of());
            expect(result.requests()).toEqual(List.of(catalog.base + "index.json"));
            expect(Files.list(tmp.path).count()).toBe(0L);
        }
    }

    @Test
    @DisplayName("downloads safe nested files under the skill root")
    void downloadsNested() throws IOException {
        try (Tmp.Dir tmp = Tmp.dir(); Catalog catalog = new Catalog(tmp)) {
            Catalog.Pulled result = catalog.pull(
                    List.of(skill("deploy", null, "SKILL.md", "references/guide.md")),
                    Map.of("/catalog/deploy/SKILL.md", "# Deploy", "/catalog/deploy/references/guide.md", "# Guide"));
            expect(result.directories()).toHaveLength(1);
            expect(result.requests().stream().sorted().toList()).toEqual(List.of(
                    catalog.base + "deploy/SKILL.md",
                    catalog.base + "deploy/references/guide.md",
                    catalog.base + "index.json").stream().sorted().toList());
            expect(read(Path.of(result.directories().get(0), "SKILL.md"))).toBe("# Deploy");
            expect(read(Path.of(result.directories().get(0), "references", "guide.md"))).toBe("# Guide");
        }
    }

    @Test
    @DisplayName("refreshes cached files when the version changes")
    void refreshesOnVersionChange() throws IOException {
        try (Tmp.Dir tmp = Tmp.dir(); Catalog catalog = new Catalog(tmp)) {
            Catalog.Pulled first = catalog.pull(List.of(skill("deploy", "1", "SKILL.md")), Map.of("/catalog/deploy/SKILL.md", "# Old"));
            Catalog.Pulled second = catalog.pull(List.of(skill("deploy", "2", "SKILL.md")), Map.of("/catalog/deploy/SKILL.md", "# New"));

            expect(read(Path.of(first.directories().get(0), "SKILL.md"))).toBe("# New");
            expect(second.requests()).toContain(catalog.base + "deploy/SKILL.md");
            Catalog.Pulled third = catalog.pull(List.of(skill("deploy", "2", "SKILL.md")), Map.of("/catalog/deploy/SKILL.md", "# Ignored"));
            expect(third.requests()).toEqual(List.of(catalog.base + "index.json"));
        }
    }

    @Test
    @DisplayName("publishes complete updates and removes stale files")
    void publishesCompleteUpdates() throws IOException {
        try (Tmp.Dir tmp = Tmp.dir(); Catalog catalog = new Catalog(tmp)) {
            Catalog.Pulled first = catalog.pull(
                    List.of(skill("deploy", "1", "SKILL.md", "old.md")),
                    Map.of("/catalog/deploy/SKILL.md", "# Old", "/catalog/deploy/old.md", "old reference"));
            Path root = Path.of(first.directories().get(0));

            catalog.pull(List.of(skill("deploy", "2", "SKILL.md", "missing.md")), Map.of("/catalog/deploy/SKILL.md", "# Partial"));
            expect(read(root.resolve("SKILL.md"))).toBe("# Old");
            expect(read(root.resolve("old.md"))).toBe("old reference");

            catalog.pull(List.of(skill("deploy", "3", "SKILL.md")), Map.of("/catalog/deploy/SKILL.md", "# New"));
            expect(read(root.resolve("SKILL.md"))).toBe("# New");
            expect(Files.exists(root.resolve("old.md"))).toBe(false);
        }
    }
}
