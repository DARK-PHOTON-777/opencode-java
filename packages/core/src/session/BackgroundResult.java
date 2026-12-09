package opencode.core.session;

/** Upstream namespace {@code BackgroundResult}. */
public final class BackgroundResult {
    private BackgroundResult() {}

    public static String render(String attributes, String body) {
        return "<background-result " + attributes + ">\n" + body + "\n</background-result>";
    }
}
