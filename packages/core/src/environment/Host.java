package opencode.core.environment;

import effect4j.Context;
import effect4j.Effect;
import effect4j.Layer;

/**
 * Port of environment/host.ts (namespace {@code EnvironmentHost}). Says whether the server host has a local execution
 * plane (OS process spawning and host filesystem).
 *
 * <p>STUB:effect/process. The upstream {@code ChildProcessSpawner} layer is not ported; {@link #unavailableSpawnerFail}
 * carries its failure value instead. {@code node} is the Node/JVM variant: a host with a local plane.
 */
public final class Host {
    private Host() {}

    /** Upstream {@code Interface}. */
    public record Interface(boolean available) {}

    /** Upstream {@code Service} (id {@code @opencode/EnvironmentHost}). */
    public static final Context.Service<Interface> Service = Context.Service.of("@opencode/EnvironmentHost", Interface.class);

    /** Upstream {@code PlatformError.systemError} payload for {@code unavailableSpawner}. */
    public record SystemError(String _tag, String module, String method, String description) {}

    /** Upstream {@code unavailableSpawner}: every spawn fails with this error. */
    public static <A> Effect<A, SystemError> unavailableSpawnerFail() {
        return Effect.fail(new SystemError("Unknown", "Environment", "spawn",
                "This location has no execution plane: no workspace is attached and the host cannot spawn processes"));
    }

    /** Upstream {@code unavailableLayer}: explicit layer for hosts without a local execution plane (workerd). */
    public static final Layer<Interface> unavailableLayer = Layer.succeed(Service, new Interface(false));

    /** Upstream {@code node}: the server host has a local execution plane. */
    public static final Layer<Interface> node = Layer.succeed(Service, new Interface(true));
}
