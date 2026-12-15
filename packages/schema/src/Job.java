package opencode.schema;

import java.util.List;

/**
 * Upstream {@code schema/src/job.ts} ({@code export * as Job}). Listed job shapes are a tagged union on {@code kind}:
 * each record's {@code kind()} returns its tag. Schema validation (effect4j Schema) is not applied here; the records
 * carry the same field names as the upstream JSON keys.
 */
public final class Job {
    private Job() {}

    /** Upstream {@code Kind} literals. */
    public static final List<String> KINDS = List.of("shell", "subagent", "image", "video", "codemode");

    /** Upstream {@code Status} literals. */
    public static final List<String> STATUSES = List.of("running", "completed", "error", "cancelled");

    /** Upstream {@code Event.Updated} type: a background job started, moved to the background, or ended. Experimental. */
    public static final String EVENT_UPDATED = "experimental.job.updated";

    /** Upstream {@code Time}: {@code completed} is null while the job runs. */
    public record Time(long started, Long completed) {}

    /** Upstream {@code Info} union (tagged on {@code kind}). */
    public sealed interface Info permits Shell, Subagent, Image, Video, CodeMode {
        String kind();

        String id();

        String sessionID();

        String status();

        String title();

        Time time();
    }

    /** Upstream {@code Job.Shell}. */
    public record Shell(String id, String sessionID, String status, String title, Time time, String shellID,
            String command) implements Info {
        @Override
        public String kind() {
            return "shell";
        }
    }

    /** Upstream {@code Job.Subagent}; {@code childSessionID} is the child Session. */
    public record Subagent(String id, String sessionID, String status, String title, Time time,
            String childSessionID, String agent, String description) implements Info {
        @Override
        public String kind() {
            return "subagent";
        }
    }

    /** Upstream {@code Job.Image}. */
    public record Image(String id, String sessionID, String status, String title, Time time, String path,
            String model) implements Info {
        @Override
        public String kind() {
            return "image";
        }
    }

    /** Upstream {@code Job.Video}. */
    public record Video(String id, String sessionID, String status, String title, Time time, String path)
            implements Info {
        @Override
        public String kind() {
            return "video";
        }
    }

    /** Upstream {@code Job.CodeMode}. */
    public record CodeMode(String id, String sessionID, String status, String title, Time time) implements Info {
        @Override
        public String kind() {
            return "codemode";
        }
    }

    /** Payload of the {@link #EVENT_UPDATED} event: {@code { info }}. */
    public record Updated(Info info) {}
}
