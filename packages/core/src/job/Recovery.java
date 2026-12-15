package opencode.core.job;

import java.util.List;
import java.util.Map;

/**
 * Upstream {@code core/src/job/recovery.ts} ({@code Recovery} type and {@code RecoverySchema}). The tagged union of what
 * a durable job row needs to resume: each record's {@code kind()} is its upstream {@code kind} tag.
 *
 * <p>Stand-ins: {@code Environment.Place} is carried as its encoded map (null when absent); {@code Agent.ID},
 * {@code Tool.CallID} and {@code VideoID} are strings. Schema decoding ({@code Schema.decodeUnknownOption}) is not
 * ported: rows are already typed here, so the SQL JSON column is not re-validated.
 */
public sealed interface Recovery permits Recovery.CodeMode, Recovery.Shell, Recovery.Image, Recovery.Video,
        Recovery.Subagent {

    String kind();

    /** Upstream {@code codemode} recovery. */
    record CodeMode(String sessionID, String jobID) implements Recovery {
        @Override
        public String kind() {
            return "codemode";
        }
    }

    /** Upstream {@code shell} recovery. */
    record Shell(String sessionID, String shellID, String command) implements Recovery {
        @Override
        public String kind() {
            return "shell";
        }
    }

    /** Upstream {@code image} recovery. */
    record Image(String sessionID, String path, String model) implements Recovery {
        @Override
        public String kind() {
            return "image";
        }
    }

    /** Upstream {@code video} recovery; {@code target} is optional (null when absent). */
    record Video(String sessionID, String path, String videoID, Target target) implements Recovery {
        @Override
        public String kind() {
            return "video";
        }
    }

    /** Upstream {@code video}.target: where the generation was started. */
    record Target(Map<String, Object> base, Map<String, Object> cwd, String agent, String messageID, String callID,
            List<String> authorizedExternal) {}

    /** Upstream {@code subagent} recovery; {@code outstanding} is optional (null when absent). */
    record Subagent(String childSessionID, String agent, String description, String parentSessionID,
            List<OutstandingItem> outstanding) implements Recovery {
        @Override
        public String kind() {
            return "subagent";
        }
    }

    /** Upstream {@code OutstandingItem}: work a subagent left running. Subagent items carry their own sessionID. */
    sealed interface OutstandingItem permits OutstandingItem.Shell, OutstandingItem.Image, OutstandingItem.Video,
            OutstandingItem.CodeMode, OutstandingItem.Subagent {

        String kind();

        record Shell(String sessionID, String shellID, String command) implements OutstandingItem {
            @Override
            public String kind() {
                return "shell";
            }
        }

        record Image(String sessionID, String path, String model) implements OutstandingItem {
            @Override
            public String kind() {
                return "image";
            }
        }

        record Video(String sessionID, String path) implements OutstandingItem {
            @Override
            public String kind() {
                return "video";
            }
        }

        record CodeMode(String sessionID, String jobID) implements OutstandingItem {
            @Override
            public String kind() {
                return "codemode";
            }
        }

        record Subagent(String sessionID, String childSessionID, String agent, String description)
                implements OutstandingItem {
            @Override
            public String kind() {
                return "subagent";
            }
        }
    }
}
