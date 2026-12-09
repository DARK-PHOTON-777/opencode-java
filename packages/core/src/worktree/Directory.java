package opencode.core.worktree;

import effect4j.Effect;
import effect4j.Schema;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.util.Map;

/** Port of worktree/directory.ts (namespace {@code WorktreeDirectory}). */
public final class Directory {
    private Directory() {}

    static final String TAG = "Worktree.DirectoryUnavailableError";

    /** Upstream {@code DirectoryUnavailableError}, tag {@code Worktree.DirectoryUnavailableError}. */
    public static final Schema<TaggedErr> DirectoryUnavailableError = Schema.taggedError(
            TAG,
            Schema.fields("directory", opencode.schema.Schema.AbsolutePath));

    /** The slice of upstream {@code FSUtil.Interface} that {@link #canonical} uses. */
    public interface FsUtil {
        Effect<String, Object> resolve(String path);

        Effect<Boolean, Object> isDir(String path);
    }

    /**
     * Upstream {@code canonical(fs, input)}: resolves symlinks and checks the result is a directory, failing with
     * {@code DirectoryUnavailableError} (carrying the caller's input) otherwise.
     */
    public static Effect<String, Object> canonical(FsUtil fs, String input) {
        return fs.resolve(input).flatMap(resolved -> fs.isDir(resolved).flatMap(isDir -> isDir
                ? Effect.succeed(resolved)
                : Effect.fail(new TaggedErr(TAG, new Rec(Map.of("directory", input)), null))));
    }
}
