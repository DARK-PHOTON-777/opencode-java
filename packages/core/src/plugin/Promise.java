package opencode.core.plugin;

/**
 * Upstream core/src/plugin/promise.ts (namespace {@code PluginPromise}), which re-exports {@code fromPromise} from
 * {@code @opencode/plugin/promise/adapter} (stub: the plugin package is outside the ported packages).
 */
public final class Promise {
    private Promise() {}

    /** Stand-in for {@code fromPromise}; the plugin promise adapter is not ported. */
    public static Object fromPromise(Object plugin) {
        throw new UnsupportedOperationException("stub: @opencode/plugin/promise/adapter");
    }
}
