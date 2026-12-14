package opencode.core;

import effect4j.Effect;
import effect4j.Tagged;
import java.util.List;
import java.util.Map;

/**
 * STAND-IN for upstream core/src/permission.ts (dependency cycle; not ported). Declares the narrow surface the write
 * and edit tools use: {@code assert}, {@code allows}, the {@code BlockedError} settlement and the input shape.
 */
public final class Permission {
    private Permission() {}

    /** Upstream {@code Permission.AssertInput} (the fields these tools set). */
    public record AssertInput(String sessionID, String callID, String action, List<String> resources,
            List<String> save, Map<String, Object> metadata) {}

    /**
     * Upstream {@code Permission.BlockedError}: a denied request. {@code reason} is the policy's own text (null when the
     * stand-in is built without one); the message is the reason when present, else the generic upstream text.
     */
    public record BlockedError(List<Object> rules, String permission, List<String> resources, String reason)
            implements Tagged {
        public BlockedError(List<Object> rules, String permission, List<String> resources) {
            this(rules, permission, resources, null);
        }

        @Override
        public String _tag() {
            return "Permission.BlockedError";
        }

        public String message() {
            return reason != null ? reason : "Permission denied: " + permission;
        }
    }

    /** Narrow upstream {@code Permission.Service}. */
    public interface Service {
        /** Upstream {@code permission.assert(input)}: fails with {@link BlockedError} when denied. */
        Effect<Void, Object> assertPermission(AssertInput input);

        /** Upstream {@code permission.allows(input)}. */
        Effect<Boolean, Object> allows(AssertInput input);
    }

    /** Upstream {@code Permission.invocation(context)} spread into a request. */
    public static AssertInput request(FileAccess.Invocation context, String action, List<String> resources,
            List<String> save, Map<String, Object> metadata) {
        return new AssertInput(context.sessionID(), context.callID(), action, resources, save, metadata);
    }
}
