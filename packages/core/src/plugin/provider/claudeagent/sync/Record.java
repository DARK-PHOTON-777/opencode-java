package opencode.core.plugin.provider.claudeagent.sync;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Option;
import effect4j.Schema;
import effect4j.schema.Rec;
import java.util.ArrayList;
import java.util.List;

/** Port of claude-agent/sync/record.ts (namespace SessionRecord). Optional fields are nullable. */
public final class Record {
    private Record() {}

    /** SessionRecord.Checkpoint: claudeMessageID may be null (absent). */
    public record Checkpoint(String hash, String claudeMessageID) implements Fingerprint.Hashed, Schema.Codec {}

    /** SessionRecord.Record: history and interrupted may be null (absent). */
    public record SessionRecord(String claudeSessionID, List<Checkpoint> history, Boolean interrupted) implements Schema.Codec {}

    public static final Schema<Checkpoint> CHECKPOINT = Schema.struct(
                    "hash", Schema.string(), "claudeMessageID", Schema.optional(Schema.string()))
            .as(r -> new Checkpoint(r.str("hash"), r.optStr("claudeMessageID").orElse(null)));

    // After cancellation, Claude owns the partial reply; history ends at the input it received.
    public static final Schema<SessionRecord> RECORD = Schema.struct(
                    "claudeSessionID", Schema.string(),
                    "history", Schema.optional(Schema.array(CHECKPOINT)),
                    "interrupted", Schema.optional(Schema.bool()))
            .as(r -> new SessionRecord(
                    r.str("claudeSessionID"),
                    r.get("history") == null ? null : checkpoints(r.list("history")),
                    r.optBool("interrupted").orElse(null)));

    private static List<Checkpoint> checkpoints(List<?> l) {
        List<Checkpoint> out = new ArrayList<>();
        for (Object o : l) out.add(o instanceof Checkpoint c ? c : (Checkpoint) ((Rec) o).as(x -> new Checkpoint(x.str("hash"), x.optStr("claudeMessageID").orElse(null))));
        return out;
    }

    public interface Storage {
        Effect<Object, RuntimeException> get(String key);

        Effect<Void, RuntimeException> set(String key, SessionRecord value);

        Effect<Void, RuntimeException> remove(String key);

        /** Returns the keys of entries whose key starts with prefix. */
        Effect<List<String>, RuntimeException> scan(String prefix);
    }

    public static final class Api {
        private final Storage storage;

        Api(Storage storage) {
            this.storage = storage;
        }

        public Effect<SessionRecord, RuntimeException> get(String sessionID) {
            return get(sessionID, null);
        }

        /** Resolves to null when nothing valid is saved. */
        public Effect<SessionRecord, RuntimeException> get(String sessionID, String configDir) {
            return Eff.fn("SessionRecord.get", () -> {
                Object raw = Eff.await(storage.get(key(sessionID, configDir)));
                Option<SessionRecord> saved = Schema.decodeUnknownOption(RECORD, raw);
                return saved.getOrNull();
            });
        }

        public Effect<Void, RuntimeException> set(String sessionID, SessionRecord record) {
            return set(sessionID, record, null);
        }

        public Effect<Void, RuntimeException> set(String sessionID, SessionRecord record, String configDir) {
            return storage.set(key(sessionID, configDir), record);
        }

        public Effect<Void, RuntimeException> remove(String sessionID) {
            return Eff.fn("SessionRecord.remove", () -> {
                Eff.await(storage.remove(key(sessionID, null)));
                List<String> folders = Eff.await(storage.scan(key(sessionID, null) + ":"));
                for (String k : folders) Eff.await(storage.remove(k));
                return null;
            });
        }
    }

    public static Api make(Storage storage) {
        return new Api(storage);
    }

    // Each Claude config folder has its own transcripts, so a chat keeps one record per folder.
    static String key(String sessionID, String configDir) {
        return configDir != null && !configDir.isEmpty() ? "sessions/" + sessionID + ":" + configDir : "sessions/" + sessionID;
    }
}
