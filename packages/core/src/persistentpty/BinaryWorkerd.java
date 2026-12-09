package opencode.core.persistentpty;

/** Upstream core/src/persistent-pty/binary.workerd.ts (workerd runtime: persistent PTYs unavailable). */
public final class BinaryWorkerd {
    private BinaryWorkerd() {}

    public static final boolean available = false;

    public static String resolveBinary() {
        throw new UnsupportedOperationException("Persistent PTYs are unavailable in this runtime");
    }
}
