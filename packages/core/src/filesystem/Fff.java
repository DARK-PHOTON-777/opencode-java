package opencode.core.filesystem;

import java.util.List;

/** Port of filesystem/fff.ts. */
public final class Fff {
    private Fff() {}

    public sealed interface Result<T> permits Ok, Err {}

    public record Ok<T>(T value) implements Result<T> {}

    public record Err<T>(String error) implements Result<T> {}

    /** Optional fields are nullable. */
    public record Init(String basePath, Boolean aiMode, Boolean disableMmapCache, Boolean disableContentIndexing) {}

    public record SearchOptions(String currentFile, Integer pageIndex, Integer pageSize) {}

    public record File(String relativePath) {}

    public record Directory(String relativePath) {}

    public sealed interface Mixed permits MixedFile, MixedDirectory {}

    public record MixedFile(File item) implements Mixed {
        public String type() { return "file"; }
    }

    public record MixedDirectory(Directory item) implements Mixed {
        public String type() { return "directory"; }
    }

    public record Score(double total) {}

    public record Search(List<File> items, List<Score> scores) {}

    public record DirSearch(List<Directory> items, List<Score> scores) {}

    public record MixedSearch(List<Mixed> items, List<Score> scores) {}

    public interface Picker {
        void destroy();
        boolean isScanning();
        Result<Search> fileSearch(String query, SearchOptions options);
        Result<DirSearch> directorySearch(String query, SearchOptions options);
        Result<MixedSearch> mixedSearch(String query, SearchOptions options);
    }

    public interface Backend {
        boolean isAvailable();
        Result<Picker> create(Init options);
    }

    public record Bound(Backend backend, String unavailable) {
        public boolean available() {
            return backend != null && backend.isAvailable();
        }

        public Result<Picker> create(Init options) {
            Result<Picker> r = backend == null ? null : backend.create(options);
            return r != null ? r : new Err<>(unavailable);
        }
    }

    public static Bound bind(Backend backend) {
        return bind(backend, "fff unavailable");
    }

    public static Bound bind(Backend backend, String unavailable) {
        return new Bound(backend, unavailable);
    }
}
