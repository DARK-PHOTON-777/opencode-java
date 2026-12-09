package opencode.core.image;

/** Port of image/photon-wasm.bun.ts (skip: runtime bun). */
public final class PhotonWasmBun {
    private PhotonWasmBun() {}

    /** Default export. */
    public static String path() {
        throw new UnsupportedOperationException("runtime: bun");
    }
}
