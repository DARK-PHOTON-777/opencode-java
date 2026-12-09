package opencode.core.machine;

import java.util.concurrent.CompletableFuture;

/** Port of machine/iroh-binding.ts (stub:@number0/iroh, a Node native module). */
public final class IrohBinding {
    private IrohBinding() {}

    /** The Iroh binding; each member is the native class/enum upstream. */
    public interface Binding {
        Object Endpoint();
        Object EndpointAddr();
        Object EndpointId();
        Object RelayMode();
    }

    public static final String name = "@number0/iroh";

    /** Default export; upstream resolves undefined when there is no build for the platform. */
    public static CompletableFuture<Binding> load() {
        return CompletableFuture.completedFuture(null);
    }
}
