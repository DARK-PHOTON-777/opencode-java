package opencode.core.tool;

import effect4j.Tagged;
import java.util.function.Function;
import opencode.core.Permission;

/**
 * Port of the parts of core/src/tool/runtime.ts that the write and edit tools use: {@code toolFailure} and the
 * settlement lookup behind {@code settleError}. The rest of runtime.ts (schema codecs, normalizeContent, effective
 * names, ...) is not ported here.
 *
 * <p>Upstream {@code ToolFailure} is a {@code Tool.Error} that carries a cause; {@link Failure} is that record in Java.
 * The public {@code opencode.ai.Tool.ToolFailure} has no cause field, so {@code Failure} is what the core tools fail with
 * and adapters convert it at the tool boundary.
 */
public final class Runtime {
    private Runtime() {}

    /** Upstream {@code ToolFailure}: a {@code Tool.Error} with a message and an optional cause. */
    public record Failure(String message, Object error) implements Tagged {
        @Override
        public String _tag() {
            return "Tool.Error";
        }
    }

    /** For {@code Effect.mapError}: keep a {@link Failure} as is, wrap anything else with {@code message}. */
    public static Function<Object, Object> toolFailure(String message) {
        return error -> error instanceof Failure ? error : new Failure(message, error);
    }

    /** The permission settlement a failure carries, looked through {@link Failure} wrappers, or null. */
    public static Permission.BlockedError findSettlement(Object error) {
        if (error instanceof Permission.BlockedError blocked) return blocked;
        if (error instanceof Failure failure) return findSettlement(failure.error());
        return null;
    }

    /**
     * Upstream {@code settleError}: a permission settlement keeps its own message so the leaf's generic text cannot
     * replace the policy reason; other values become a {@link Failure} with their message.
     */
    public static Failure settleError(Object error) {
        Permission.BlockedError settlement = findSettlement(error);
        if (settlement != null) {
            String message = settlement.message();
            if (error instanceof Failure failure && message.equals(failure.message())) return failure;
            return new Failure(message, settlement);
        }
        if (error instanceof Failure failure) return failure;
        return new Failure(error instanceof Throwable t ? t.getMessage() : String.valueOf(error), null);
    }
}
