package opencode.core.image;

/** Port of image/photon-wasm.node.ts. */
public final class PhotonWasmNode {
    private PhotonWasmNode() {}

    /** Default export: OPENCODE_PHOTON_WASM_PATH, else the resolved photon wasm (unavailable on the JVM). */
    public static String path() {
        String p = System.getenv("OPENCODE_PHOTON_WASM_PATH");
        if (p != null) return p;
        throw new UnsupportedOperationException("stub:@silvia-odwyer/photon-node (cannot resolve photon_rs_bg.wasm on the JVM)");
    }
}
