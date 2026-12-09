package effect4j.test;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/// `tmpdir()` / `tmpdirScoped()` fixture: a real temp directory removed at the end of the enclosing
/// `T.live`/`T.scoped` body (or at JVM exit), or on `close()` (try-with-resources == `await using`).
public final class Tmp {
    private Tmp() {}

    public static final String PREFIX = "opencode-core-test-";

    public static final class Dir implements AutoCloseable {
        /// Real (symlink-resolved) path, like upstream's `fs.realpath`.
        public final Path path;

        Dir(Path path) {
            this.path = path;
        }

        public Path path() {
            return path;
        }

        public String str() {
            return path.toString();
        }

        public Path resolve(String child) {
            return path.resolve(child);
        }

        /// Writes a file (creating parents) and returns its path.
        public Path write(String rel, String content) {
            try {
                Path p = path.resolve(rel);
                if (p.getParent() != null) Files.createDirectories(p.getParent());
                Files.writeString(p, content);
                return p;
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        public String read(String rel) {
            try {
                return Files.readString(path.resolve(rel));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
            remove(path);
        }

        @Override
        public String toString() {
            return path.toString();
        }
    }

    public static Dir dir() {
        return dir(PREFIX);
    }

    public static Dir dir(String prefix) {
        try {
            Path p = Files.createTempDirectory(prefix).toRealPath();
            Dir d = new Dir(p);
            T.onCleanup(() -> remove(p));
            return d;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /// `withTempDir`: runs the body then deletes the directory.
    public static <A> A with(java.util.function.Function<Dir, A> body) {
        try (Dir d = dir()) {
            return body.apply(d);
        }
    }

    static void remove(Path root) {
        if (!Files.exists(root)) return;
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                    Files.deleteIfExists(f);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                    Files.deleteIfExists(d);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
