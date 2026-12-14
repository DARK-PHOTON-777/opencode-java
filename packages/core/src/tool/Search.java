package opencode.core.tool;

import effect4j.Effect;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import opencode.core.FileAccess;
import opencode.core.environment.Files;
import opencode.core.environment.Files.Files_;

/**
 * Port of core/src/tool/search.ts (namespace {@code ToolSearch}): the checks and the bounded-search helper the glob and
 * grep leaves share. The {@code FileSystem} constants that upstream defines in core/src/filesystem.ts are kept here
 * under the same names, because that module is not ported.
 */
public final class Search {
    private Search() {}

    /** Upstream {@code FileSystem.DEFAULT_SEARCH_LIMIT}. */
    public static final long DEFAULT_SEARCH_LIMIT = 100;

    /** Upstream {@code FileSystem.DEFAULT_SEARCH_TIMEOUT_MS}. Not enforced here; see the status file. */
    public static final long DEFAULT_SEARCH_TIMEOUT_MS = 30_000;

    /**
     * The result of a search leaf's {@code execute}: the output the tool returns, the model-facing text and the metadata.
     * Upstream returns {@code { output, content, metadata }}.
     */
    public record Result(Object output, String content, Map<String, Object> metadata) {}

    /** Upstream {@code ToolSearch.bounded} result: the first {@code limit} items and whether more existed. */
    public record Bounded<A>(List<A> items, boolean truncated) {}

    /**
     * Upstream {@code available}: refuses a search where none can run. Upstream checks the environment's ripgrep
     * binary; the Java backend walks any files backend in process, so every environment that has files qualifies.
     */
    public static Effect<Void, Object> available(FileAccess.Environment environment) {
        return Effect.void_();
    }

    /**
     * Upstream {@code pathType}: the kind of the path, following a symlink. A missing path fails with
     * {@code Search path does not exist: <display>}.
     */
    public static Effect<String, Object> pathType(Files_ files, String absolute, String display) {
        return Files.typeFollowing(files, absolute).catchTag("Environment.NotFound",
                error -> Effect.fail(new Runtime.Failure("Search path does not exist: " + display, error)));
    }

    /**
     * Upstream {@code bounded}: runs the search for {@code limit + 1} items so truncation shows without a second
     * search, then keeps {@code limit}. The timeout branch of upstream is not enforced (see the status file).
     */
    public static <A> Effect<Bounded<A>, Object> bounded(long limit,
            java.util.function.Function<Long, Effect<List<A>, Object>> search) {
        return search.apply(limit + 1).map(items -> new Bounded<>(
                items.size() > limit ? List.copyOf(items.subList(0, (int) limit)) : items,
                items.size() > limit));
    }

    /** Upstream {@code path.resolve(location, value)}: the absolute form of a path the search output names. */
    public static String absoluteFrom(String location, String value) {
        return Path.of(location).resolve(value).normalize().toString();
    }

    /** Upstream {@code path.relative(location, path.resolve(root, entryPath))}: the form shown to the model. */
    public static String relativeFrom(String location, String root, String entryPath) {
        return Path.of(location).relativize(Path.of(root).resolve(entryPath).normalize()).toString();
    }
}
