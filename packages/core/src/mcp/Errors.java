package opencode.core.mcp;

import effect4j.Schema;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Port of mcp/errors.ts (namespace McpError). Kept free of the MCP SDK so modules that load at startup can match these
 * errors without loading it.
 */
public final class Errors {
    private Errors() {}

    private static Map<String, Schema<?>> fields(Object... kv) {
        Map<String, Schema<?>> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Schema<?>) kv[i + 1]);
        return m;
    }

    public static final class NeedsAuthError extends TaggedErr {
        public static final String TAG = "MCP.NeedsAuthError";
        public static final Schema<TaggedErr> SCHEMA =
                Schema.taggedError(TAG, fields("server", Schema.string(), "message", Schema.string()));

        public NeedsAuthError(String server, String message) {
            super(TAG, Rec.of("_tag", TAG, "server", server, "message", message), null);
        }

        public String server() { return rec().str("server"); }
        public String message() { return rec().str("message"); }
    }

    /** A server's config can't be used as written, so it is never connected or offered for sign-in. */
    public static final class InvalidConfigError extends TaggedErr {
        public static final String TAG = "MCP.InvalidConfigError";
        public static final Schema<TaggedErr> SCHEMA =
                Schema.taggedError(TAG, fields("server", Schema.string(), "message", Schema.string()));

        public InvalidConfigError(String server, String message) {
            super(TAG, Rec.of("_tag", TAG, "server", server, "message", message), null);
        }

        public String server() { return rec().str("server"); }
        public String message() { return rec().str("message"); }
    }

    public static final class ConnectError extends TaggedErr {
        public static final String TAG = "MCP.ConnectError";
        public static final Schema<TaggedErr> SCHEMA = Schema.taggedError(
                TAG,
                fields(
                        "server", Schema.string(),
                        "message", Schema.string(),
                        "refusal", Schema.optional(Schema.literals("answered", "missing"))));

        /**
         * refusal (nullable): `answered`, the server was reached but refused or broke the handshake, so only different
         * connect options might succeed; `missing`, the server isn't there (a local command that doesn't exist, or a URL
         * that answers 404 or 410).
         */
        public ConnectError(String server, String message, String refusal) {
            super(TAG, refusal == null
                    ? Rec.of("_tag", TAG, "server", server, "message", message)
                    : Rec.of("_tag", TAG, "server", server, "message", message, "refusal", refusal), null);
        }

        public ConnectError(String server, String message) {
            this(server, message, null);
        }

        public String server() { return rec().str("server"); }
        public String message() { return rec().str("message"); }
        /** Nullable. */
        public String refusal() { return rec().optStr("refusal").orElse(null); }
    }

    /** A legacy Streamable HTTP server no longer recognizes this connection's session; the lifecycle reconnects. */
    public static final class SessionExpiredError extends TaggedErr {
        public static final String TAG = "MCP.SessionExpiredError";
        public static final Schema<TaggedErr> SCHEMA = Schema.taggedError(
                TAG, fields("server", Schema.string()), r -> "MCP server session expired: " + r.str("server"));

        public SessionExpiredError(String server) {
            super(TAG, Rec.of("_tag", TAG, "server", server), r -> "MCP server session expired: " + r.str("server"));
        }

        public String server() { return rec().str("server"); }
    }

    /**
     * A request still in flight when the reconnect after a session expiry closed its client. It had been sent, so unlike
     * an expiry the server may have acted on it.
     */
    public static final class RequestInterruptedError extends TaggedErr {
        public static final String TAG = "MCP.RequestInterruptedError";
        private static String msg(Rec r) {
            return "MCP request to " + r.str("server") + " was interrupted when the connection was replaced";
        }
        public static final Schema<TaggedErr> SCHEMA = Schema.taggedError(TAG, fields("server", Schema.string()), RequestInterruptedError::msg);

        public RequestInterruptedError(String server) {
            super(TAG, Rec.of("_tag", TAG, "server", server), RequestInterruptedError::msg);
        }

        public String server() { return rec().str("server"); }
    }

    /**
     * A request whose response stream ended before its reply arrived, and which could not be resumed. It had been sent,
     * so the server may have acted on it, and another connection would not get the reply either.
     */
    public static final class ReplyLostError extends TaggedErr {
        public static final String TAG = "MCP.ReplyLostError";
        private static String msg(Rec r) {
            return "MCP request to " + r.str("server") + " lost its reply: the response stream ended and could not be resumed";
        }
        public static final Schema<TaggedErr> SCHEMA = Schema.taggedError(TAG, fields("server", Schema.string()), ReplyLostError::msg);

        public ReplyLostError(String server) {
            super(TAG, Rec.of("_tag", TAG, "server", server), ReplyLostError::msg);
        }

        public String server() { return rec().str("server"); }
    }

    /** A skill file the server served doesn't match its entry: not listed, or a different size, digest or frontmatter. */
    public static final class SkillMismatchError extends TaggedErr {
        public static final String TAG = "McpClient.SkillMismatchError";
        public static final Schema<TaggedErr> SCHEMA = Schema.taggedError(
                TAG,
                fields(
                        "uri", Schema.string(),
                        "check", Schema.literals("unlisted", "size", "digest", "frontmatter"),
                        "message", Schema.string()));

        /** check: one of unlisted, size, digest, frontmatter. */
        public SkillMismatchError(String uri, String check, String message) {
            super(TAG, Rec.of("_tag", TAG, "uri", uri, "check", check, "message", message), null);
        }

        public String uri() { return rec().str("uri"); }
        public String check() { return rec().str("check"); }
        public String message() { return rec().str("message"); }
    }
}
