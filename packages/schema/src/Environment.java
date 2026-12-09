package opencode.schema;

import effect4j.Schema;
import effect4j.Tagged;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;

/** Upstream {@code export * as Environment from "./environment.js"}. */
public final class Environment {
    private Environment() {}

    /** An environment's name: what a path will later use to say where it lives. */
    public static final Schema<String> ID = Schema.string().branded("Environment.ID");

    /**
     * The server's own Location/environment name. Unlike core's {@code Environment.local} flag, this still matches on
     * runtimes without a local host OS (such as workerd) so bare server Locations remain distinct from sandboxed
     * workspace Locations.
     */
    public static final String localID = "local";

    /** Where a file or a directory is: an absolute path in an environment. */
    public static final Schema<Rec> Place = Schema.struct(
        "absolute", opencode.schema.Schema.AbsolutePath,
        "environment", Schema.struct("id", ID));

    public static final Schema<Object> FileType = Schema.literals("file", "directory", "symlink", "other");

    public record FileInfo(String type, Number size, Number mtimeMs) implements Schema.Codec {}

    public record DirEntry(String name, String type) implements Schema.Codec {}

    public static final Schema<TaggedErr> NotFound = Schema.taggedError("Environment.NotFound", Schema.fields(
        "path", Schema.string()));

    public static final Schema<TaggedErr> WrongKind = Schema.taggedError("Environment.WrongKind", Schema.fields(
        "path", Schema.string(),
        "actual", FileType));

    public static final Schema<TaggedErr> Failed = Schema.taggedError("Environment.Failed", Schema.fields(
        "path", Schema.string(),
        "cause", Schema.defect(),
        // True when the failure came from a temporary link or transport drop rather than the target path itself.
        "transient", Schema.optionalKey(Schema.bool())));

    /** Upstream {@code type FileError = NotFound | WrongKind | Failed}: any {@link TaggedErr} with one of those tags. */
    public static boolean isFileError(Object value) {
        return Tagged.isTagged(value, "Environment.NotFound")
            || Tagged.isTagged(value, "Environment.WrongKind")
            || Tagged.isTagged(value, "Environment.Failed");
    }

    public sealed interface Availability extends Tagged {
        /** Ready. */
        record Ready() implements Availability {
            @Override public String _tag() { return "Ready"; }
        }

        /** Not running now, and woken by its first operation. */
        record Cold() implements Availability {
            @Override public String _tag() { return "Cold"; }
        }

        /** Cannot take work, as {@code error} says: a machine whose worker is offline, or one that does not exist. */
        record Unavailable(Throwable error) implements Availability {
            @Override public String _tag() { return "Unavailable"; }
        }
    }
}
