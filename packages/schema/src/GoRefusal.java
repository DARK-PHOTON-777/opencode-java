package opencode.schema;

import effect4j.Option;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Upstream {@code export * as GoRefusal from "./go-refusal.js"}. */
public final class GoRefusal {
    private GoRefusal() {}

    /** The next step OpenCode Console offers on a Go refusal; clients label it by kind and open its URL. */
    public static final Schema<Object> ActionKind =
        Schema.literals("renew", "pay", "update_payment", "resume", "extra_usage", "upgrade");

    public record Action(String kind, String url) implements Schema.Codec {}

    public static final Schema<Rec> Action = Schema.struct("kind", ActionKind, "url", Schema.string());

    /** Why a Go subscription refused: none without one, otherwise the access phase that refused. */
    public static final Schema<Object> Reason = Schema.literals("none", "upcoming", "lapsed", "paused", "ended");

    /** Result of {@link #decode}: {@code Info} type upstream. Absent fields are null. */
    public record Info(
        String workspace, String reason, Long resumesAt, String limitName, String product, Action action,
        Action secondary) {}

    /** Shim gap: Option cannot carry undefined, so a failed field decodes to this sentinel, read back as absent. */
    private static final Object UNDEFINED = new Object();

    // A field the gateway adds later, or one of the wrong shape, decodes as absent instead of discarding the rest.
    private static <A> Schema<A> lenient(Schema<A> schema) {
        Function<Schema<A>, Schema<A>> f = Schema.catchDecoding(issue -> Option.some((A) UNDEFINED));
        return Schema.optionalKey(schema.pipe(f));
    }

    private static final Schema<Rec> bodySchema = Schema.fromJsonString(
        Schema.struct(
            "metadata", Schema.struct(
                "workspace", lenient(Schema.string()),
                "reason", lenient(Reason),
                "resumesAt", lenient(Schema.string()),
                "limitName", lenient(Schema.string()),
                "product", lenient(Schema.string()),
                "action", lenient(Action),
                "secondary", lenient(Action))));

    private static final Pattern WORKSPACE = Pattern.compile("^(?:org|wrk)_[\\w-]+$");

    /** What OpenCode Console's Go refusal says in its envelope's top-level {@code metadata}, from a provider error body. */
    public static Info decode(String body) {
        if (body == null) return null;
        Option<Rec> decoded = Schema.decodeUnknownOption(bodySchema, body);
        Rec root = decoded.getOrNull();
        if (root == null) return null;
        Rec metadata = root.rec("metadata");
        if (metadata == null) return null;
        String resumesAtStr = nullableStr(metadata, "resumesAt");
        Long resumesAt = resumesAtStr == null ? null : parseDate(resumesAtStr);
        String workspace = nullableStr(metadata, "workspace");
        return new Info(
            workspace != null && !workspace.isEmpty() && WORKSPACE.matcher(workspace).matches() ? workspace : null,
            nullableStr(metadata, "reason"),
            resumesAt,
            nullableStr(metadata, "limitName"),
            nullableStr(metadata, "product"),
            consoleAction(action(metadata, "action")),
            consoleAction(action(metadata, "secondary")));
    }

    private static String nullableStr(Rec r, String key) {
        Object v = r.get(key);
        return v instanceof String s ? s : null;
    }

    private static Action action(Rec r, String key) {
        Object v = r.get(key);
        if (v instanceof Rec a) return new Action(a.str("kind"), a.str("url"));
        return null;
    }

    private static Long parseDate(String s) {
        try {
            return OffsetDateTime.parse(s).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(s).toEpochMilli();
            } catch (DateTimeParseException e2) {
                try {
                    return java.time.LocalDate.parse(s).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
                } catch (DateTimeParseException e3) {
                    try {
                        return java.time.LocalDateTime.parse(s).toInstant(java.time.ZoneOffset.UTC).toEpochMilli();
                    } catch (DateTimeParseException e4) {
                        return null;
                    }
                }
            }
        }
    }

    // Any provider can send an error body, so only an action that opens OpenCode Console is offered.
    private static Action consoleAction(Action action) {
        if (action == null) return null;
        URI url;
        try {
            url = new URI(action.url());
        } catch (java.net.URISyntaxException e) {
            return null;
        }
        if (!"https".equals(url.getScheme()) || url.getHost() == null) return null;
        String userInfo = url.getRawUserInfo();
        if (userInfo != null && !userInfo.isEmpty()) return null;
        String host = url.getHost().toLowerCase();
        if (host.equals("opencode.ai") || host.endsWith(".opencode.ai")) {
            return new Action(action.kind(), url.normalize().toString());
        }
        return null;
    }

    /** The workspace's Go page in OpenCode Console, or Console's own Go page when the refusal names no workspace. */
    public static String goPage(String workspace) {
        return workspace != null && !workspace.isEmpty()
            ? "https://opencode.ai/console/" + URLEncoder.encode(workspace, StandardCharsets.UTF_8).replace("+", "%20") + "/go"
            : "https://opencode.ai/console/go";
    }
}
