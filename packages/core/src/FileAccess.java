package opencode.core;

import effect4j.Effect;
import java.util.List;
import opencode.core.environment.Files;

/**
 * STAND-IN for upstream core/src/file-access.ts (not ported; that module sits in the dependency cycle). Only the
 * members file-write.ts, file-mutation.ts and the write/edit tools use are declared, with the upstream names and
 * shapes. The real resolution rules (symlink handling, project-root approval scope) are NOT implemented here; the
 * tests' fake implements a simplified version.
 */
public final class FileAccess {
    private FileAccess() {}

    /** Upstream {@code FileAccess.Invocation}: the session and call a permission request belongs to. */
    public record Invocation(String sessionID, String callID) {}

    /** Upstream {@code environment} of a target, narrowed to the files backend. */
    public record Environment(Files.Files_ files, String id) {
        /** The local environment, the only id this stand-in produces by default. */
        public static final String LOCAL_ID = "local";

        public Environment(Files.Files_ files) {
            this(files, LOCAL_ID);
        }
    }

    /** Upstream {@code FileAccess.Target}: a resolved file. */
    public record Target(String absolute, String resource, Environment environment) {}

    /** Narrow upstream {@code FileAccess.Service}. */
    public interface Service {
        /** Upstream {@code access.resolve({ path, kind })}. */
        Effect<Target, Object> resolve(String path, String kind);

        /** Upstream {@code access.authorizeExternal(targets, context)}. */
        Effect<Void, Object> authorizeExternal(List<Target> targets, Invocation context);

        /** Upstream {@code access.locate(path)}: a typed path located to its target. */
        Effect<Target, Object> locate(String path);

        /**
         * Upstream {@code access.authorizeRead(path, context, { siblingOf })}: resolves a path for reading and asks for
         * the read permission. Default throws, so fakes that only serve writes need not implement it.
         */
        default Effect<Target, Object> authorizeRead(String path, Invocation context, Target siblingOf) {
            throw new UnsupportedOperationException("authorizeRead: not implemented by this FileAccess");
        }
    }

    /** Upstream {@code FileAccess.always(target)}: the permission save pattern for a file. */
    public static String always(Target target) {
        return "*";
    }

    /** Upstream {@code FileAccess.key(target)}: the lock key of a file (absolute path only in this stand-in). */
    public static String key(Target target) {
        return target.absolute();
    }
}
