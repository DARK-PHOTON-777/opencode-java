package opencode.core.persistentpty;

/** Upstream core/src/persistent-pty/binary.node.ts. */
public final class BinaryNode {
    private BinaryNode() {}

    public static final boolean available = true;

    public static String resolveBinary() {
        String env = System.getenv("OPENCODE_PTY_BIN");
        return env != null && !env.isEmpty() ? env : "opencode-pty";
    }
}
