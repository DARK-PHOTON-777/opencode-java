package opencode.core;

import effect4j.Duration;
import effect4j.Eff;
import effect4j.Effect;
import java.time.Instant;
import java.util.List;
import opencode.util.FsUtil;

/**
 * Port of core/src/file-retention.ts (namespace {@code FileRetention}).
 *
 * <p>Depends on the {@code FSUtil} service of util/src/fs-util.ts, which has no Java port yet; see the status file.
 */
public final class FileRetention {
    private FileRetention() {}

    /**
     * Removes each file whose mtime is older than {@code retention} (a Duration input). Missing files and failed
     * removals are ignored; at most eight files are checked at once.
     */
    public static Effect<Void, Object> cleanup(FsUtil.Interface fs, List<String> files, Object retention) {
        return Effect.fn("FileRetention.cleanup", () -> {
            long cutoff = System.currentTimeMillis() - Duration.toMillis(Duration.fromInputUnsafe(retention));
            Eff.await(Effect.forEachDiscard(
                    files,
                    file -> Eff.gen(() -> {
                        FsUtil.FileInfo info = Eff.await(fs.stat(file).orElseSucceed(null));
                        Instant mtime = info == null ? null : info.mtime();
                        if (mtime == null || mtime.toEpochMilli() >= cutoff) return null;
                        Eff.await(fs.remove(file, false, false).ignore());
                        return null;
                    }),
                    Effect.ForEachOptions.concurrency(8)));
            return null;
        });
    }
}
