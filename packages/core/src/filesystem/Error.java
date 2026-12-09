package opencode.core.filesystem;

import effect4j.Schema;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.util.Map;

/** Port of filesystem/error.ts. */
public final class Error {
    private Error() {}

    /** The location's environment cannot serve filesystem operations, such as a bare Location with no execution plane. */
    public static final class UnavailableError extends TaggedErr {
        public static final String TAG = "FileSystem.UnavailableError";
        public static final Schema<TaggedErr> SCHEMA = Schema.taggedError(TAG, Map.of("message", Schema.string()));

        public UnavailableError(String message) {
            super(TAG, Rec.of("_tag", TAG, "message", message), null);
        }

        public String message() {
            return rec().str("message");
        }
    }
}
