package opencode.core.oauth;

/**
 * Upstream core/src/oauth/page.ts (namespace {@code OauthCallbackPage}). Branded HTML pages for local OAuth callback
 * servers: fully self-contained HTML strings with no external assets.
 */
public final class Page {
    private Page() {}

    /** Upstream {@code CallbackPageOptions}; {@code autoClose} null means the default (true). */
    public record CallbackPageOptions(String provider, Boolean autoClose) {
        public CallbackPageOptions(String provider) {
            this(provider, null);
        }
    }

    /** Upstream {@code BootstrapOptions}. */
    public record BootstrapOptions(String tokenPath, String provider) {}

    public static String success() {
        return success(null);
    }

    public static String success(CallbackPageOptions options) {
        String provider = options == null ? null : options.provider();
        boolean noClose = options != null && Boolean.FALSE.equals(options.autoClose());
        return renderDocument(
                "Authorization successful",
                renderCard(
                        Status.success,
                        "Authorization successful",
                        provider != null && !provider.isEmpty()
                                ? "OpenCode is now connected to " + escapeHtml(provider) + "."
                                : "OpenCode is now authorized.",
                        null,
                        "You can close this window."),
                noClose ? null : AUTO_CLOSE_SCRIPT);
    }

    public static String error(String detail) {
        return error(detail, null);
    }

    public static String error(String detail, CallbackPageOptions options) {
        String provider = options == null ? null : options.provider();
        return renderDocument(
                "Authorization failed",
                renderCard(
                        Status.error,
                        "Authorization failed",
                        provider != null && !provider.isEmpty()
                                ? "OpenCode couldn't finish connecting to " + escapeHtml(provider) + "."
                                : "OpenCode couldn't complete authorization.",
                        detail,
                        "Close this window and try again from OpenCode."),
                null);
    }

    public static String cancelled() {
        return cancelled(null);
    }

    public static String cancelled(CallbackPageOptions options) {
        String provider = options == null ? null : options.provider();
        return renderDocument(
                "Authorization cancelled",
                renderCard(
                        Status.cancelled,
                        "Authorization cancelled",
                        provider != null && !provider.isEmpty()
                                ? "You didn't connect OpenCode to " + escapeHtml(provider) + "."
                                : "OpenCode wasn't connected.",
                        null,
                        "You can close this window."),
                null);
    }

    /**
     * For flows where the credential arrives in the URL fragment (implicit grant), the browser must relay it back to
     * the loopback server. Renders a pending page whose script reads the fragment, POSTs it to {@code tokenPath}, then
     * resolves to the success or error state in place.
     */
    public static String bootstrap(BootstrapOptions options) {
        String provider = options.provider();
        return renderDocument(
                "Finishing sign-in",
                renderCard(
                        Status.pending,
                        "Finishing sign-in",
                        provider != null && !provider.isEmpty()
                                ? "Completing your " + escapeHtml(provider) + " authorization."
                                : "Completing authorization.",
                        null,
                        "You can close this window once sign-in finishes."),
                bootstrapScript(options));
    }

    private enum Status { pending, success, error, cancelled }

    private static String renderCard(Status status, String headline, String message, String detailIn, String footnote) {
        String detail = detailIn == null ? null : detailIn.strip();
        boolean has = detail != null && !detail.isEmpty();
        return "<main class=\"card\" id=\"oc-card\" data-status=\"" + status.name() + "\" role=\"status\" aria-live=\"polite\">\n"
                + "      <div class=\"brand\">" + WORDMARK + "</div>\n"
                + "      <div class=\"status\" aria-hidden=\"true\">\n"
                + "        <span class=\"icon icon-pending\">" + ICON_SPINNER + "</span>\n"
                + "        <span class=\"icon icon-success\">" + ICON_CHECK + "</span>\n"
                + "        <span class=\"icon icon-error\">" + ICON_CROSS + "</span>\n"
                + "        <span class=\"icon icon-cancelled\">" + ICON_DASH + "</span>\n"
                + "      </div>\n"
                + "      <h1 class=\"headline\" id=\"oc-headline\">" + escapeHtml(headline) + "</h1>\n"
                + "      <p class=\"message\" id=\"oc-message\">" + message + "</p>\n"
                + "      <pre class=\"detail\" id=\"oc-detail\"" + (has ? "" : " hidden") + ">" + (has ? escapeHtml(detail) : "") + "</pre>\n"
                + "      <p class=\"footnote\" id=\"oc-footnote\">" + escapeHtml(footnote) + "</p>\n"
                + "    </main>";
    }

    private static String renderDocument(String title, String body, String script) {
        return "<!doctype html>\n"
                + "<html lang=\"en\">\n"
                + "  <head>\n"
                + "    <meta charset=\"utf-8\" />\n"
                + "    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />\n"
                + "    <meta name=\"robots\" content=\"noindex\" />\n"
                + "    <title>" + escapeHtml(title) + " \u00b7 OpenCode</title>\n"
                + "    <style>" + STYLES + "</style>\n"
                + "  </head>\n"
                + "  <body>\n"
                + "    " + body + (script != null && !script.isEmpty() ? "\n    <script>" + script + "</script>" : "") + "\n"
                + "  </body>\n"
                + "</html>";
    }

    private static final String AUTO_CLOSE_SCRIPT = "setTimeout(function(){try{window.close()}catch(e){}},2500)";

    private static String bootstrapScript(BootstrapOptions options) {
        return "var PROVIDER="
                + scriptString(options.provider() == null ? "" : options.provider())
                + ";\n"
                + "var TOKEN_URL=new URL("
                + scriptString(options.tokenPath())
                + ",window.location.origin).href;\n"
                + "(function(){\n"
                + "  var card=document.getElementById(\"oc-card\"),headline=document.getElementById(\"oc-headline\"),message=document.getElementById(\"oc-message\"),detail=document.getElementById(\"oc-detail\"),footnote=document.getElementById(\"oc-footnote\");\n"
                + "  function fail(text){card.dataset.status=\"error\";headline.textContent=\"Authorization failed\";message.textContent=PROVIDER?(\"OpenCode couldn't finish connecting to \"+PROVIDER+\".\"):\"OpenCode couldn't complete authorization.\";if(text){detail.textContent=text;detail.hidden=false}footnote.textContent=\"Close this window and try again from OpenCode.\"}\n"
                + "  function ok(){card.dataset.status=\"success\";headline.textContent=\"Authorization successful\";message.textContent=PROVIDER?(\"OpenCode is now connected to \"+PROVIDER+\".\"):\"OpenCode is now authorized.\";detail.hidden=true;footnote.textContent=\"You can close this window.\";setTimeout(function(){try{window.close()}catch(e){}},2500)}\n"
                + "  try{\n"
                + "    var hash=new URLSearchParams((window.location.hash||\"\").slice(1));\n"
                + "    var search=new URLSearchParams(window.location.search||\"\");\n"
                + "    var err=hash.get(\"error\")||search.get(\"error\");\n"
                + "    var errDescription=hash.get(\"error_description\")||search.get(\"error_description\");\n"
                + "    var body=err?{error:err,error_description:errDescription||\"\"}:{access_token:hash.get(\"access_token\")||\"\",expires_in:hash.get(\"expires_in\")||\"0\",state:hash.get(\"state\")||\"\"};\n"
                + "    fetch(TOKEN_URL,{method:\"POST\",headers:{\"Content-Type\":\"application/json\"},body:JSON.stringify(body)}).then(function(res){\n"
                + "      if(!res.ok)return res.text().catch(function(){return\"\"}).then(function(t){throw new Error(t||(\"callback failed (\"+res.status+\")\"))});\n"
                + "      if(err){fail(errDescription||err);return}\n"
                + "      ok();\n"
                + "    }).catch(function(e){fail(String(e&&e.message?e.message:e))});\n"
                + "  }catch(e){fail(String(e&&e.message?e.message:e))}\n"
                + "})()";
    }

    private static String scriptString(String value) {
        return jsonStringify(value).replace("<", "\\u003c");
    }

    /** {@code JSON.stringify} of a string. */
    private static String jsonStringify(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private static final String LIGHT_VARS =
            "\n"
            + "    --oc-bg: #f8f8f8;\n"
            + "    --oc-card: #fcfcfc;\n"
            + "    --oc-text-strong: #171717;\n"
            + "    --oc-text-base: #6f6f6f;\n"
            + "    --oc-text-weak: #8f8f8f;\n"
            + "    --oc-border-weak: #e5e5e5;\n"
            + "    --oc-icon-strong: #171717;\n"
            + "    --oc-icon-base: #8f8f8f;\n"
            + "    --oc-icon-weak: #dbdbdb;\n"
            + "    --oc-success: #2dba26;\n"
            + "    --oc-error: #ed4831;\n"
            + "    --oc-detail-bg: #fff8f6;\n"
            + "    --oc-detail-border: #fdc3b7;\n"
            + "    --oc-shadow: 0 16px 48px -6px rgba(0,0,0,.10), 0 6px 12px -2px rgba(0,0,0,.05), 0 1px 2px rgba(0,0,0,.06);";

    private static final String DARK_VARS =
            "\n"
            + "    --oc-bg: #101010;\n"
            + "    --oc-card: #161616;\n"
            + "    --oc-text-strong: rgba(255,255,255,.936);\n"
            + "    --oc-text-base: rgba(255,255,255,.618);\n"
            + "    --oc-text-weak: rgba(255,255,255,.422);\n"
            + "    --oc-border-weak: #282828;\n"
            + "    --oc-icon-strong: #ededed;\n"
            + "    --oc-icon-base: #7e7e7e;\n"
            + "    --oc-icon-weak: #343434;\n"
            + "    --oc-success: #12c905;\n"
            + "    --oc-error: #fc533a;\n"
            + "    --oc-detail-bg: #28110c;\n"
            + "    --oc-detail-border: #6a1206;\n"
            + "    --oc-shadow: 0 16px 48px -6px rgba(0,0,0,.55), 0 6px 12px -2px rgba(0,0,0,.35), 0 1px 2px rgba(0,0,0,.4);";

    private static final String STYLES =
            "\n"
            + "  :root { color-scheme: light dark;"
            + LIGHT_VARS
            + "\n"
            + "    --oc-font-sans: ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, \"Segoe UI\", sans-serif;\n"
            + "    --oc-font-mono: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, \"Liberation Mono\", \"Courier New\", monospace;\n"
            + "  }\n"
            + "  @media (prefers-color-scheme: dark) { :root:not([data-theme=\"light\"]) {"
            + DARK_VARS
            + " } }\n"
            + "  :root[data-theme=\"dark\"] {"
            + DARK_VARS
            + " }\n"
            + "  :root[data-theme=\"light\"] {"
            + LIGHT_VARS
            + " }\n"
            + "\n"
            + "  * { box-sizing: border-box; }\n"
            + "  html, body { margin: 0; height: 100%; }\n"
            + "  body {\n"
            + "    min-height: 100vh;\n"
            + "    display: grid;\n"
            + "    place-items: center;\n"
            + "    padding: 24px;\n"
            + "    background: var(--oc-bg);\n"
            + "    color: var(--oc-text-base);\n"
            + "    font-family: var(--oc-font-sans);\n"
            + "    line-height: 1.5;\n"
            + "    -webkit-font-smoothing: antialiased;\n"
            + "    text-rendering: optimizeLegibility;\n"
            + "  }\n"
            + "  .card {\n"
            + "    width: min(100%, 28rem);\n"
            + "    padding: 2.25rem 2rem 1.75rem;\n"
            + "    background: var(--oc-card);\n"
            + "    border: 1px solid var(--oc-border-weak);\n"
            + "    border-radius: 14px;\n"
            + "    box-shadow: var(--oc-shadow);\n"
            + "    text-align: center;\n"
            + "  }\n"
            + "  .brand { display: flex; justify-content: center; margin-bottom: 1.75rem; }\n"
            + "  .brand svg { height: 19px; width: auto; }\n"
            + "  .status { display: flex; justify-content: center; margin-bottom: 1.125rem; }\n"
            + "  .icon { display: none; line-height: 0; }\n"
            + "  .icon svg { display: block; }\n"
            + "  .card[data-status=\"pending\"] .icon-pending,\n"
            + "  .card[data-status=\"success\"] .icon-success,\n"
            + "  .card[data-status=\"error\"] .icon-error,\n"
            + "  .card[data-status=\"cancelled\"] .icon-cancelled { display: block; }\n"
            + "  .icon-success { color: var(--oc-success); }\n"
            + "  .icon-error { color: var(--oc-error); }\n"
            + "  .icon-pending { color: var(--oc-text-weak); }\n"
            + "  .icon-cancelled { color: var(--oc-icon-base); }\n"
            + "  .headline { margin: 0; font-size: 1.1875rem; font-weight: 500; line-height: 1.3; letter-spacing: -0.012em; color: var(--oc-text-strong); }\n"
            + "  .message { margin: 0.5rem 0 0; font-size: 0.9375rem; color: var(--oc-text-base); }\n"
            + "  .detail {\n"
            + "    margin: 1.25rem 0 0;\n"
            + "    padding: 0.75rem 0.875rem;\n"
            + "    text-align: left;\n"
            + "    font-family: var(--oc-font-mono);\n"
            + "    font-size: 0.8125rem;\n"
            + "    line-height: 1.55;\n"
            + "    color: var(--oc-text-strong);\n"
            + "    background: var(--oc-detail-bg);\n"
            + "    border: 1px solid var(--oc-detail-border);\n"
            + "    border-radius: 8px;\n"
            + "    white-space: pre-wrap;\n"
            + "    word-break: break-word;\n"
            + "    max-height: 9.5rem;\n"
            + "    overflow: auto;\n"
            + "  }\n"
            + "  .detail[hidden] { display: none; }\n"
            + "  .footnote { margin: 1.5rem 0 0; font-size: 0.8125rem; color: var(--oc-text-weak); }\n"
            + "  .spinner { animation: oc-spin 0.8s linear infinite; transform-origin: center; }\n"
            + "  @keyframes oc-spin { to { transform: rotate(360deg); } }\n";

    private static final String WORDMARK =
            "<svg class=\"wordmark\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 234 42\" fill=\"none\" aria-label=\"OpenCode\" role=\"img\">\n"
            + "        <path d=\"M18 30H6V18H18V30Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M18 12H6V30H18V12ZM24 36H0V6H24V36Z\" fill=\"var(--oc-icon-base)\" />\n"
            + "        <path d=\"M48 30H36V18H48V30Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M36 30H48V12H36V30ZM54 36H36V42H30V6H54V36Z\" fill=\"var(--oc-icon-base)\" />\n"
            + "        <path d=\"M84 24V30H66V24H84Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M84 24H66V30H84V36H60V6H84V24ZM66 18H78V12H66V18Z\" fill=\"var(--oc-icon-base)\" />\n"
            + "        <path d=\"M108 36H96V18H108V36Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M108 12H96V36H90V6H108V12ZM114 36H108V12H114V36Z\" fill=\"var(--oc-icon-base)\" />\n"
            + "        <path d=\"M144 30H126V18H144V30Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M144 12H126V30H144V36H120V6H144V12Z\" fill=\"var(--oc-icon-strong)\" />\n"
            + "        <path d=\"M168 30H156V18H168V30Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M168 12H156V30H168V12ZM174 36H150V6H174V36Z\" fill=\"var(--oc-icon-strong)\" />\n"
            + "        <path d=\"M198 30H186V18H198V30Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M198 12H186V30H198V12ZM204 36H180V6H198V0H204V36Z\" fill=\"var(--oc-icon-strong)\" />\n"
            + "        <path d=\"M234 24V30H216V24H234Z\" fill=\"var(--oc-icon-weak)\" />\n"
            + "        <path d=\"M216 12V18H228V12H216ZM234 24H216V30H234V36H210V6H234V24Z\" fill=\"var(--oc-icon-strong)\" />\n"
            + "      </svg>";

    private static final String ICON_CHECK =
            "<svg viewBox=\"0 0 24 24\" width=\"30\" height=\"30\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><circle cx=\"12\" cy=\"12\" r=\"9\" /><path d=\"m8.5 12.5 2.4 2.4 4.6-5.4\" /></svg>";

    private static final String ICON_CROSS =
            "<svg viewBox=\"0 0 24 24\" width=\"30\" height=\"30\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><circle cx=\"12\" cy=\"12\" r=\"9\" /><path d=\"m9 9 6 6m0-6-6 6\" /></svg>";

    private static final String ICON_DASH =
            "<svg viewBox=\"0 0 24 24\" width=\"30\" height=\"30\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\"><circle cx=\"12\" cy=\"12\" r=\"9\" /><path d=\"M8.5 12h7\" /></svg>";

    private static final String ICON_SPINNER =
            "<svg class=\"spinner\" viewBox=\"0 0 24 24\" width=\"30\" height=\"30\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\"><circle cx=\"12\" cy=\"12\" r=\"9\" opacity=\"0.2\" /><path d=\"M21 12a9 9 0 0 0-9-9\" /></svg>";
}
