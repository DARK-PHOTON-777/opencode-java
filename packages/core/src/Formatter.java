package opencode.core;

import effect4j.Effect;

/** STAND-IN for upstream core/src/formatter.ts (not ported); only {@code file} is used by file-write.ts. */
public final class Formatter {
    private Formatter() {}

    public interface Service {
        /** Upstream {@code formatter.file(target)}: true when a formatter ran on the file. */
        Effect<Boolean, Object> file(FileAccess.Target target);
    }
}
