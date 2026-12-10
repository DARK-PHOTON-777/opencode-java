package opencode.core.ripgrep;

import effect4j.Context;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Layer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import opencode.core.util.PrivateExecutable;
import opencode.core.util.Which;
import opencode.util.GlobalRoots;

/**
 * Port of ripgrep/binary.ts ({@code export namespace RipgrepBinary}).
 *
 * <p>Upstream services are inlined: FSUtil and Global become java.nio calls and {@code global.bin} is passed to
 * {@link #create}; ChildProcessSpawner becomes ProcessBuilder; HttpClient becomes java.net.http. The bundled-copy
 * path uses {@link Bundled} and {@link PrivateExecutable}. {@code filepath} is memoized like {@code Effect.cached}.
 */
public final class Binary {
    private Binary() {}

    /** Upstream {@code Interface}. {@code installed} resolves to null when no copy is found (upstream undefined). */
    public interface Interface {
        Effect<String, Throwable> filepath();

        Effect<String, Void> installed();
    }

    /** Upstream {@code RipgrepBinary.Service} tag. */
    public static final Context.Service<Interface> Service =
            Context.Service.of("@opencode/RipgrepBinary", Interface.class);

    static final String executable = isWindows() ? "rg.exe" : "rg";

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    /** Upstream {@code verify}: refuses a download whose SHA-256 differs from the pinned hash. */
    public static void verify(byte[] bytes, String filename, String expected) {
        String actual = PrivateExecutable.sha256(bytes);
        if (!actual.equals(expected)) {
            throw new IllegalStateException(
                    "ripgrep download " + filename + " failed SHA-256 verification: expected " + expected + ", got " + actual);
        }
    }

    /** Upstream {@code node} layer; the bin folder is {@code <cache>/bin} from the XDG global roots. */
    public static Layer<Interface> node() {
        String bin = Path.of(GlobalRoots.roots("opencode").cache(), "bin").toString();
        return Service.layer(Effect.<Interface, Void>succeed(create(bin)));
    }

    /** Builds the service for {@code bin} (upstream {@code global.bin}). */
    public static Interface create(String bin) {
        Path binDir = Path.of(bin).toAbsolutePath().normalize();
        Path root = binDir.resolve("ripgrep");
        Path target = root.resolve(Release.VERSION).resolve(executable);

        Supplier<String> filepathOnce = memoize(() -> {
            try {
                return resolveFilepath(binDir, root, target);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        });

        return new Interface() {
            @Override
            public Effect<String, Throwable> filepath() {
                return Effect.fn("RipgrepBinary.filepath", () -> filepathOnce.get());
            }

            @Override
            public Effect<String, Void> installed() {
                return Effect.fn("RipgrepBinary.installed", () -> {
                    // With a bundled copy `filepath` never downloads; without one, only what is already there is used.
                    // Any failure, defects included, reads as no copy.
                    try {
                        if (Bundled.bundled != null) return filepathOnce.get();
                        return existing(root, target);
                    } catch (Throwable t) {
                        return null;
                    }
                });
            }
        };
    }

    /** Memoizes a successful result, or rethrows the failure of the first run (like Effect.cached). */
    static <T> Supplier<T> memoize(Supplier<T> fn) {
        Object[] state = new Object[2]; // [0] = done flag, [1] = value or Throwable
        return () -> {
            synchronized (state) {
                if (state[0] == null) {
                    try {
                        state[1] = fn.get();
                    } catch (RuntimeException | Error e) {
                        state[1] = e;
                    }
                    state[0] = Boolean.TRUE;
                }
                if (state[1] instanceof RuntimeException re) throw re;
                if (state[1] instanceof Error er) throw er;
                @SuppressWarnings("unchecked")
                T value = (T) state[1];
                return value;
            }
        };
    }

    /** Upstream {@code existing}: a system rg, the OPENCODE_RIPGREP_PATH copy, or the previously installed copy. */
    static String existing(Path root, Path target) {
        String system = Which.which(executable);
        if (system != null && Files.isRegularFile(Path.of(system))) return system;
        // The Node build ships rg as an executable asset its prelude unpacks, like opencode-pty.
        String shipped = System.getenv("OPENCODE_RIPGREP_PATH");
        if (shipped != null && !shipped.isEmpty() && Files.isRegularFile(Path.of(shipped))) return shipped;
        if (Bundled.bundled != null) return null;
        if (Files.isRegularFile(target)) return target.toString();
        return null;
    }

    /** Upstream {@code installBundled}: copies the embedded rg into its hash-named folder. */
    static String installBundled(Bundled.Entry asset, Path root) {
        return PrivateExecutable.install(new PrivateExecutable.InstallInput(
                root.toString(),
                "rg",
                Release.VERSION,
                asset.sha256(),
                () -> Files.readAllBytes(Path.of(asset.path())),
                Boolean.TRUE));
    }

    static String resolveFilepath(Path binDir, Path root, Path target) throws Exception {
        String found = existing(root, target);
        if (found != null) return found;
        if (Bundled.bundled != null) return installBundled(Bundled.bundled, root);

        // ripgrep's glibc build can't run on musl, so musl arm64 machines, found by their loader, take the musl one.
        String platform = nodePlatform();
        String arch = nodeArch();
        boolean musl = platform.equals("linux") && arch.equals("arm64") && Files.exists(Path.of("/lib/ld-musl-aarch64.so.1"));
        String platformKey = arch + "-" + platform + (musl ? "-musl" : "");
        Release.Platform config = Release.PLATFORM.get(platformKey);
        if (config == null) throw new IllegalStateException("unsupported platform for ripgrep: " + platformKey);

        String filename = "ripgrep-" + Release.VERSION + "-" + config.platform() + "." + config.extension();
        String url = "https://github.com/BurntSushi/ripgrep/releases/download/" + Release.VERSION + "/" + filename;
        Path archive = binDir.resolve(filename);

        Eff.await(Effect.logInfo("downloading ripgrep url=" + url));
        byte[] bytes = download(url);
        if (bytes.length == 0) throw new IllegalStateException("failed to download ripgrep from " + url);
        verify(bytes, filename, config.sha256());

        Files.createDirectories(archive.getParent());
        Files.write(archive, bytes);
        extract(binDir, archive, config, target, root);
        try {
            Files.deleteIfExists(archive);
        } catch (IOException ignored) {
            // Best effort (upstream: Effect.ignore).
        }
        return target.toString();
    }

    static String nodePlatform() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.startsWith("windows")) return "win32";
        if (os.startsWith("mac") || os.startsWith("darwin")) return "darwin";
        return "linux";
    }

    static String nodeArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase();
        return switch (arch) {
            case "amd64", "x86_64" -> "x64";
            case "aarch64" -> "arm64";
            case "x86", "i386", "i686" -> "ia32";
            default -> arch;
        };
    }

    static byte[] download(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();
        HttpResponse<byte[]> response = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
                .send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() < 200 || response.statusCode() > 299) {
            throw new IOException("HTTP " + response.statusCode() + " for " + url);
        }
        return response.body();
    }

    /** Upstream {@code run}: spawns a command in {@code cwd}; returns stdout, stderr and the exit code. */
    record Run(String stdout, String stderr, int code) {}

    static Run run(String command, List<String> args, Path cwd) throws Exception {
        List<String> argv = new java.util.ArrayList<>();
        argv.add(command);
        argv.addAll(args);
        Process process = new ProcessBuilder(argv).directory(cwd.toFile()).start();
        process.getOutputStream().close(); // stdin: "ignore"
        String[] out = new String[2];
        Thread err = Thread.ofVirtual().start(() -> out[1] = read(process.getErrorStream()));
        out[0] = read(process.getInputStream());
        err.join();
        int code = process.waitFor();
        return new Run(out[0], out[1], code);
    }

    private static String read(InputStream in) {
        try (ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            in.transferTo(buf);
            return buf.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    /** Upstream {@code extract}: unpacks the archive in a temp folder and installs the rg executable. */
    static void extract(Path binDir, Path archive, Release.Platform config, Path target, Path root) throws Exception {
        Files.createDirectories(binDir);
        Path dir = Files.createTempDirectory(binDir, "ripgrep-");
        try {
            Release.Extraction command = Release.extraction(archive.toString(), dir.toString(), config.extension());
            Run result = run(command.command(), command.args(), dir);
            if (result.code() != 0) {
                String message = !result.stderr().strip().isEmpty() ? result.stderr().strip()
                        : !result.stdout().strip().isEmpty() ? result.stdout().strip()
                        : "ripgrep extraction failed with code " + result.code();
                throw new IllegalStateException(message);
            }

            Path extracted = dir.resolve("ripgrep-" + Release.VERSION + "-" + config.platform()).resolve(executable);
            if (!Files.isRegularFile(extracted)) {
                throw new IllegalStateException("ripgrep archive did not contain executable: " + extracted);
            }

            PrivateExecutable.privateDirectory(root.toString(), "rg");
            PrivateExecutable.privateDirectory(target.getParent().toString(), "rg");
            byte[] bytes = Files.readAllBytes(extracted);
            PrivateExecutable.write(new PrivateExecutable.WriteInput(
                    target.getParent().toString(), target.toString(), "rg", bytes, PrivateExecutable.sha256(bytes)));
        } finally {
            removeTree(dir);
        }
    }

    static void removeTree(Path path) {
        try (Stream<Path> walk = Files.walk(path)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Best effort (upstream: scoped temp directory).
                }
            });
        } catch (IOException ignored) {
            // Best effort.
        }
    }
}
