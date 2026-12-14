package opencode.core;

/** STAND-IN for upstream core/src/flag.ts (not ported); only {@code current().full_codemode.enabled} is used. */
public final class Flag {
    private Flag() {}

    public record FullCodemode(boolean enabled) {}

    public record Current(FullCodemode full_codemode) {}

    public interface Service {
        /** Upstream {@code flags.current()}. */
        Current current();
    }
}
