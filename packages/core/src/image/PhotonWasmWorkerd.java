package opencode.core.image;

/** Port of image/photon-wasm.workerd.ts: workerd has no path to a photon wasm artifact, so the default is empty. */
public final class PhotonWasmWorkerd {
    private PhotonWasmWorkerd() {}

    /** Default export. */
    public static String path() {
        return "";
    }
}
