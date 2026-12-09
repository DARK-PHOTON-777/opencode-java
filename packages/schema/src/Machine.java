package opencode.schema;

import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Upstream {@code export * as Machine from "./machine.js"}.
 *
 * <p>The machines API: other computers this server works on through their workers. Behind the machines flag.
 * Experimental: may change without compatibility guarantees.
 */
public final class Machine {
    private Machine() {}

    /**
     * A machine's name, as a path will use it: {@code gpu:/work}. Two characters or more, so a Windows drive such as
     * {@code C:} is never a machine, and never {@code local}, which is the server's own machine. At most 63, like a
     * DNS label, so the link's welcome, which carries the name, always fits in one Noise message.
     */
    public static final Schema<String> Name = Schema.string().check(
        Schema.isPattern("^[a-z][a-z0-9-]{1,62}$"),
        Schema.makeFilter(name -> !"local".equals(name), Map.of(
            "expected", "a name other than local",
            "message", "Expected a name other than local"))).annotate("identifier", "Machine.Name");

    /**
     * A worker version: {@code major.minor.patch} in ASCII digits with no leading zeros, as the worker's
     * {@code parse_version} reads it.
     */
    public static final Schema<String> Version = Schema.string().check(
        Schema.isPattern("^(?:0|[1-9]\\d*)\\.(?:0|[1-9]\\d*)\\.(?:0|[1-9]\\d*)$")).annotate("identifier", "Machine.Version");

    /** How an update waits for work in progress: {@code drain} lets it finish and refuses new work; {@code force} stops it. */
    public static final Schema<Object> UpdateMode =
        Schema.literals("drain", "force").annotate("identifier", "Machine.UpdateMode");

    /**
     * Where an update is: fetching and verifying the new version, staged and waiting for work in progress, exiting so
     * the supervisor starts the new version, or already on that version.
     */
    public static final Schema<Object> UpdateState =
        Schema.literals("downloading", "draining", "restarting", "up-to-date").annotate("identifier", "Machine.UpdateState");

    /** Why the server refused a worker that proved its key: it cannot serve the worker's first message. */
    public static final Schema<Object> Refusal = Schema.<Object>union(
        // The worker speaks a different protocol version than this server. Update whichever is older.
        Schema.struct("type", Schema.literal("protocol-mismatch"), "worker", Schema.integer(), "server", Schema.integer()),
        // The worker's first message could not be read.
        Schema.struct("type", Schema.literal("protocol-error"))).annotate("identifier", "Machine.Refusal");

    /** How an online machine's worker is connected to this server. */
    public static final Schema<Object> Transport = Schema.<Object>union(
        Schema.struct("type", Schema.literal("websocket")),
        Schema.struct(
            "type", Schema.literal("iroh"),
            // The path Iroh selected, once it has one.
            "route", Schema.optionalKey(Schema.struct(
                "path", Schema.literals("direct", "relayed"),
                "rtt", Schema.number().annotate("description", "Round-trip time in milliseconds")))))
        .annotate("identifier", "Machine.Transport");

    public static final Schema<Object> Status = Schema.<Object>union(
        // Added, and no worker has joined it yet.
        Schema.struct("type", Schema.literal("unpaired")),
        // Joined, and no worker is connected.
        Schema.struct("type", Schema.literal("offline")),
        Schema.struct(
            "type", Schema.literal("online"),
            "os", Schema.string(),
            "arch", Schema.string(),
            // The worker's version, when it reports one.
            "version", Schema.optionalKey(Schema.string()),
            "connection", Schema.optionalKey(Transport)),
        // The worker's last connection was refused, and none has been served since.
        Schema.struct("type", Schema.literal("incompatible"), "reason", Refusal)).annotate("identifier", "Machine.Status");

    public record Info(String id, Object status) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct(
        "id", Schema.string(),
        "status", Status).annotate("identifier", "Machine.Info");

    /** A URL the machine's worker can dial this server at. */
    public record Reach(String type, String url) implements Schema.Codec {}

    public static final Schema<Rec> Reach = Schema.struct(
        "type", Schema.literal("url"),
        "url", Schema.string()).annotate("identifier", "Machine.Reach");

    private static final Pattern RELAY_IPV4 =
        Pattern.compile("^(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final Pattern RELAY_LABEL = Pattern.compile("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$");
    private static final Pattern RELAY_NUMERIC_TLD = Pattern.compile("^(?:\\d+|0[xX][0-9A-Fa-f]*)$");
    private static final Pattern RELAY_PORT = Pattern.compile("^\\d+$");

    private static boolean isRelayHost(String host) {
        if (host.length() == 0) return false;
        if (RELAY_IPV4.matcher(host).find()) return true;
        String domain = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        if (domain.length() == 0 || domain.length() > 253) return false;
        String[] labels = domain.split("\\.", -1);
        for (String label : labels) {
            if (!RELAY_LABEL.matcher(label).find()) return false;
        }
        return !RELAY_NUMERIC_TLD.matcher(labels[labels.length - 1]).find();
    }

    private static boolean isRelayPort(String port) {
        if (!RELAY_PORT.matcher(port).find()) return false;
        double parsed;
        try {
            parsed = Double.parseDouble(port);
        } catch (NumberFormatException e) {
            return false;
        }
        return parsed >= 1 && parsed <= 65_535;
    }

    private static boolean isRelayAuthority(String authority) {
        if (authority.length() == 0 || authority.contains("@")) return false;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) return false;
            String tail = authority.substring(close + 1);
            if (tail.length() == 0) return true;
            if (!tail.startsWith(":")) return false;
            return isRelayPort(tail.substring(1));
        }
        int colon = authority.lastIndexOf(':');
        if (colon < 0) return isRelayHost(authority);
        return isRelayHost(authority.substring(0, colon)) && isRelayPort(authority.substring(colon + 1));
    }

    private static final Pattern RELAY_FORBIDDEN = Pattern.compile("[\\x00-\\x20\\x7f\\\\]");

    /** Equivalent of {@code URL.canParse}: absolute http(s) URL parseable by the JDK. */
    private static boolean canParse(String value) {
        try {
            URI uri = new URI(value);
            return uri.getScheme() != null && uri.getRawAuthority() != null;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    // Kept identical to opencode-worker's `join::is_valid_relay_url` so invites emitted by the server are never dropped.
    private static boolean isRelayUrl(String value) {
        if (value.length() == 0 || RELAY_FORBIDDEN.matcher(value).find()) return false;
        String rest = value.startsWith("https://")
            ? value.substring("https://".length())
            : value.startsWith("http://") ? value.substring("http://".length()) : null;
        if (rest == null) return false;
        int end = -1;
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String authority = end < 0 ? rest : rest.substring(0, end);
        return isRelayAuthority(authority) && canParse(value);
    }

    /** An {@code http://} or {@code https://} URL for an Iroh relay server. */
    public static final Schema<String> RelayUrl = Schema.string().check(Schema.makeFilter(
        v -> v instanceof String s && isRelayUrl(s),
        Map.of(
            // Portable metadata (pattern) as upstream; isRelayUrl enforces the full rule set.
            "pattern", "^https?:\\/\\/[^/?#\\\\@\\x00-\\x20\\x7f]+(?:[/?#][^\\\\\\x00-\\x20\\x7f]*)?$",
            "expected", "an http:// or https:// relay URL",
            "message", "Expected an http:// or https:// relay URL")));

    /** A way a join string tells the worker to reach this server. {@code iroh} dials the join string's {@code home} key. */
    public static final Schema<Object> InviteReach = Schema.<Object>union(
        Reach,
        Schema.struct(
            "type", Schema.literal("iroh"),
            // Custom Iroh relay URLs to use instead of n0's public relays. Omitted when using n0 defaults.
            "relays", Schema.optionalKey(Schema.array(RelayUrl))));

    public record AddPayload(String name, List<Rec> reach, Boolean replace) implements Schema.Codec {}

    public static final Schema<Rec> AddPayload = Schema.struct(
        "name", Schema.string(),
        "reach", Schema.array(Reach),
        "replace", Schema.optional(Schema.bool())).annotate("identifier", "Machine.AddPayload");

    public record UpdatePayload(String version, String mode) implements Schema.Codec {}

    public static final Schema<Rec> UpdatePayload = Schema.struct(
        // The worker version to run, `major.minor.patch`. The version this server recommends when absent.
        "version", optional(Schema.string()),
        // `drain` when absent.
        "mode", optional(UpdateMode)).annotate("identifier", "Machine.UpdatePayload");

    /** The worker's first answer to an update, and the work in progress a draining update waits for. */
    public record UpdateResult(String machine, String version, String state, Number runningProcesses,
                               Number activeForwards) implements Schema.Codec {}

    public static final Schema<Rec> UpdateResult = Schema.struct(
        "machine", Schema.string(),
        "version", Version,
        "state", UpdateState,
        "runningProcesses", Schema.optionalKey(Schema.integer()),
        "activeForwards", Schema.optionalKey(Schema.integer())).annotate("identifier", "Machine.UpdateResult");

    public record Invite(String name, String join, Number expires, List<Object> reach) implements Schema.Codec {}

    public static final Schema<Rec> Invite = Schema.struct(
        "name", Schema.string(),
        "join", Schema.string(),
        "expires", Schema.integer(),
        "reach", Schema.array(InviteReach));
}
