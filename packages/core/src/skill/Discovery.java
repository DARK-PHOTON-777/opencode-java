package opencode.core.skill;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Layer;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import opencode.util.GlobalRoots;
import opencode.util.Hash;

/**
 * Port of skill/discovery.ts ({@code export * as SkillDiscovery}).
 *
 * <p>Upstream's FSUtil, Global and HttpClient services are inlined: files use java.nio, requests use
 * java.net.http. The retry schedule (2 retries on transient failures, exponential from 200ms) is kept; upstream's
 * jitter is approximated with a random factor in [0.5, 1.5).
 */
public final class Discovery {
    private Discovery() {}

    private static final int skillConcurrency = 4;
    private static final int fileConcurrency = 8;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern URL_SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.\\-]*:");
    private static final Pattern WIN_DRIVE = Pattern.compile("^[A-Za-z]:[\\\\/]");
    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();

    /** Upstream {@code Interface}: {@code pull(url)} returns the installed skill directories. */
    public interface Interface {
        Effect<List<String>, Void> pull(String url);
    }

    /** Upstream {@code SkillDiscovery.Service} tag. */
    public static final Context.Service<Interface> Service = Context.Service.of("@opencode/SkillDiscovery", Interface.class);

    private static final Schema<Rec> IndexSkill = Schema.struct(
            "name", Schema.string(),
            "version", Schema.optional(Schema.string()),
            "files", Schema.array(Schema.string()));

    private static final Schema<Rec> Index = Schema.struct("skills", Schema.array(IndexSkill));

    /** A skill planned for download: its root, version file and resolved file entries. */
    record FileEntry(String url, Path destination, String file) {}

    record Plan(Rec skill, Path root, Path versionFile, List<FileEntry> files) {}

    /** Upstream {@code isSafeSegment}. */
    public static boolean isSafeSegment(String value) {
        return !value.isEmpty()
                && !value.equals(".")
                && !value.equals("..")
                && !value.contains("/")
                && !value.contains("\\")
                && !value.contains("\0");
    }

    /** Upstream {@code isSafeRelativePath}. */
    public static boolean isSafeRelativePath(String value) {
        if (value.isEmpty() || value.contains("\\") || value.contains("\0") || value.contains("?") || value.contains("#")) {
            return false;
        }
        if (URL_SCHEME.matcher(value).find()) return false; // URL.canParse(value)
        if (value.startsWith("/") || value.startsWith("\\") || WIN_DRIVE.matcher(value).find()) return false;
        for (String segment : value.split("/", -1)) {
            try {
                if (!isSafeSegment(decodeURIComponent(segment))) return false;
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return true;
    }

    /** JS {@code decodeURIComponent}: percent-decoding where "+" stays a plus sign. */
    static String decodeURIComponent(String s) {
        return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    /** JS {@code encodeURIComponent}. */
    static String encodeURIComponent(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || "-_.!~*'()".indexOf(c) >= 0) {
                sb.append(c);
            } else {
                sb.append(String.format("%%%02X", b & 0xff));
            }
        }
        return sb.toString();
    }

    /** Upstream {@code fs-util.contains(parent, child)}. */
    static boolean contains(Path parent, Path child) {
        Path rel = parent.relativize(child);
        String r = rel.toString();
        return r.isEmpty() || (!rel.isAbsolute() && !r.equals("..") && !r.startsWith(".." + rel.getFileSystem().getSeparator()));
    }

    /** Upstream {@code node} layer, with the cache root from the global XDG roots. */
    public static Layer<Interface> node() {
        return Service.layer(Effect.<Interface, Void>succeed(create(GlobalRoots.roots("opencode").cache())));
    }

    /** Builds the service with {@code cacheRoot} as {@code global.cache}. */
    public static Interface create(String cacheRoot) {
        Path cache = Path.of(cacheRoot).toAbsolutePath().normalize();
        return url -> Effect.fn("SkillDiscovery.pull", () -> pull(cache, url));
    }

    // ------------------------------------------------------------------ HTTP (retryTransient + filterStatusOk)

    static boolean transientStatus(int status) {
        return status == 408 || status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    /** GET that retries transient failures twice, then requires a 2xx status. */
    static byte[] get(String url, boolean acceptJson) throws IOException, InterruptedException {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url));
        if (acceptJson) req.header("Accept", "application/json");
        HttpRequest request = req.GET().build();
        IOException last = null;
        for (int attempt = 0; ; attempt++) {
            try {
                HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
                if (!transientStatus(response.statusCode()) || attempt == 2) {
                    if (response.statusCode() < 200 || response.statusCode() > 299) {
                        throw new IOException("HTTP " + response.statusCode() + " for " + url);
                    }
                    return response.body();
                }
            } catch (IOException e) {
                last = e;
                if (attempt == 2) throw e;
            }
            long base = 200L << attempt;
            Thread.sleep((long) (base * (0.5 + Math.random())));
        }
    }

    // ------------------------------------------------------------------ file helpers (FSUtil)

    static void writeWithDirs(Path destination, byte[] bytes) throws IOException {
        Path parent = destination.getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.write(destination, bytes);
    }

    static void removeRecursive(Path path) {
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> walk = Files.walk(path)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Cleanup is best effort (upstream: Effect.ignore).
                }
            });
        } catch (IOException ignored) {
            // Cleanup is best effort.
        }
    }

    static String readFileStringSafe(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** {@code fs.exists(...)} with the upstream orDie. */
    static boolean exists(Path p) {
        return Files.exists(p);
    }

    // ------------------------------------------------------------------ download

    /** Upstream {@code download}: skips an existing file, otherwise fetches it; failures are logged and read as false. */
    static boolean download(String url, Path destination) {
        if (exists(destination)) return true;
        try {
            writeWithDirs(destination, get(url, false));
            return true;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            Eff.await(Effect.logError("failed to download skill file url=" + url + " error=" + e.getMessage()));
            return false;
        }
    }

    private static boolean hasManifest(Path dir, String name) {
        return exists(dir.resolve("SKILL.md")) || exists(dir.resolve(name + ".md"));
    }

    private static boolean sameOrigin(URI a, URI b) {
        return Objects.equals(a.getScheme(), b.getScheme())
                && Objects.equals(a.getHost(), b.getHost())
                && port(a) == port(b);
    }

    private static int port(URI u) {
        if (u.getPort() != -1) return u.getPort();
        return "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80;
    }

    // ------------------------------------------------------------------ pull

    /** Upstream {@code pull}: fetches the index and installs every safe skill under {@code cache/skills/<hash>}. */
    static List<String> pull(Path cache, String url) {
        String base = url.endsWith("/") ? url : url + "/";
        URI source = URI.create(base);
        String index = source.resolve("index.json").toString();

        Rec data;
        try {
            JsonNode node = JSON.readTree(get(index, true));
            data = Schema.decodeUnknownSync(Index, node);
        } catch (IOException | InterruptedException | RuntimeException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            Eff.await(Effect.logError("failed to fetch skill index url=" + index + " error=" + e.getMessage()));
            return List.of();
        }

        Path sourceRoot = cache.resolve("skills").resolve(Hash.fast(base)).toAbsolutePath().normalize();
        List<Plan> plans = new ArrayList<>();
        for (Rec skill : data.recs("skills")) {
            Plan plan = plan(skill, source, sourceRoot);
            if (plan != null) plans.add(plan);
        }

        List<List<String>> directories = Eff.await(Effect.forEach(
                plans,
                (Plan p) -> Effect.fnUntraced(() -> installPlan(p)),
                Effect.ForEachOptions.concurrency(skillConcurrency)));
        return directories.stream().flatMap(List::stream).toList();
    }

    /** Upstream planning step: returns null when the skill is unsafe or incomplete (it is then skipped). */
    static Plan plan(Rec skill, URI source, Path sourceRoot) {
        String name = skill.str("name");
        if (!isSafeSegment(name)) return null;
        List<String> files = skill.strings("files");
        if (!files.contains("SKILL.md") && !files.contains(name + ".md")) return null;

        Path root = sourceRoot.resolve(name).toAbsolutePath().normalize();
        if (!contains(sourceRoot, root) || root.equals(sourceRoot)) return null;

        URI skillUrl = source.resolve(encodeURIComponent(name) + "/");
        Path versionFile = root.resolve(".opencode-version");
        List<FileEntry> entries = new ArrayList<>();
        for (String file : files) {
            if (!isSafeRelativePath(file)) return null;
            URI resource;
            try {
                resource = skillUrl.resolve(file);
            } catch (IllegalArgumentException e) {
                return null;
            }
            if (!sameOrigin(resource, source)) return null;
            Path destination = root.resolve(file).toAbsolutePath().normalize();
            if (!contains(root, destination) || destination.equals(root)) return null;
            entries.add(new FileEntry(resource.toString(), destination, file));
        }
        return new Plan(skill, root, versionFile, entries);
    }

    /** Upstream per-skill install: direct download when unversioned or current, otherwise a staged swap. */
    static List<String> installPlan(Plan plan) {
        Rec skill = plan.skill();
        String name = skill.str("name");
        String version = skill.optStr("version").orElse(null);
        Path root = plan.root();
        String current = version == null ? null : readFileStringSafe(plan.versionFile());
        if (version == null || version.equals(current)) {
            Eff.await(Effect.forEachDiscard(
                    plan.files(),
                    (FileEntry f) -> Effect.fnUntraced(() -> download(f.url(), f.destination())),
                    Effect.ForEachOptions.concurrency(fileConcurrency)));
        } else {
            String token = UUID.randomUUID().toString();
            Path staging = Path.of(root + ".tmp-" + token);
            Path backup = Path.of(root + ".old-" + token);
            try {
                List<Boolean> downloaded = Eff.await(Effect.forEach(
                        plan.files(),
                        (FileEntry f) -> Effect.fnUntraced(() -> download(f.url(), staging.resolve(f.file()))),
                        Effect.ForEachOptions.concurrency(fileConcurrency)));
                if (downloaded.stream().allMatch(Boolean::booleanValue) && hasManifest(staging, name)) {
                    writeWithDirs(staging.resolve(".opencode-version"), version.getBytes(StandardCharsets.UTF_8));
                    boolean cached = exists(root);
                    if (cached) Files.move(root, backup);
                    try {
                        Files.move(staging, root);
                    } catch (IOException e) {
                        if (cached) {
                            try {
                                Files.move(backup, root);
                            } catch (IOException ignored) {
                                // Restoring is best effort (upstream: Effect.ignore).
                            }
                        }
                        throw e;
                    }
                    if (cached) removeRecursive(backup);
                }
            } catch (IOException | RuntimeException e) {
                Eff.await(Effect.logError("failed to refresh skill skill=" + name + " error=" + e.getMessage()));
            } finally {
                removeRecursive(staging);
            }
        }
        return hasManifest(root, name) ? List.of(root.toString()) : List.of();
    }
}
