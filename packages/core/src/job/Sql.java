package opencode.core.job;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Upstream {@code core/src/job/sql.ts} ({@code JobTable}, table {@code job}, indexes {@code job_session_idx},
 * {@code job_child_session_idx}, {@code job_id_idx}). Column names map to {@link Row} components as: {@code
 * notification_id} = {@code notificationID}, {@code session_id} = {@code sessionID}, {@code child_session_id} =
 * {@code childSessionID}, {@code time_created} = {@code timeCreated}, {@code time_updated} = {@code timeUpdated}.
 *
 * <p>Stand-in: drizzle's {@code Database} is not ported. {@link Store} is the narrow surface the Job registry uses
 * (the queries of {@code job.ts} and {@code job/list.ts}); {@link Memory} is the in-process implementation. The
 * session and inbox tables that {@code acknowledge} touches are modelled by {@link Memory} as well.
 */
public final class Sql {
    private Sql() {}

    /** Table name and index names, as in the upstream {@code sqliteTable} definition. */
    public static final String TABLE = "job";
    public static final List<String> INDEXES = List.of("job_session_idx", "job_child_session_idx", "job_id_idx");

    /** One {@code job} row. {@code childSessionID}, {@code title}, {@code output}, {@code error} may be null. */
    public record Row(String notificationID, String id, String sessionID, String childSessionID, String kind,
            String title, String status, String output, String error, Recovery recovery, long timeCreated,
            long timeUpdated) {}

    /** The queries the Job registry runs against the {@code job} table. */
    public interface Store {
        /** Insert, or on a {@code notificationID} conflict update status, output, error, recovery, timeUpdated. */
        void upsert(Row row);

        /** Delete the row with this {@code notificationID}. */
        void delete(String notificationID);

        /** Delete rows whose {@code sessionID} or {@code childSessionID} equals {@code sessionID}. */
        void deleteForSession(String sessionID);

        /** All rows ordered by {@code timeCreated}, then {@code notificationID}. */
        List<Row> selectOrdered();

        /**
         * Upstream {@code acknowledge} transaction: when {@code wakeParent} is non-null, mark the matching synthetic
         * inbox row as wake-on-restart (only if the parent Session is live), then delete the {@code job} row.
         */
        void acknowledge(String notificationID, String wakeParent);
    }

    /** In-process {@link Store}. Thread-safe; every operation is atomic. */
    public static final class Memory implements Store {
        /** Upstream {@code session_inbox} columns the acknowledge transaction reads. */
        public record Inbox(String id, String sessionID, String type, boolean wakeOnRestart) {}

        /** Upstream {@code session} columns the acknowledge transaction reads: {@code revert} is null when live. */
        public record SessionRow(String id, boolean reverted) {}

        private final Map<String, Row> rows = new HashMap<>();
        private final Map<String, Inbox> inbox = new HashMap<>();
        private final Map<String, SessionRow> sessions = new HashMap<>();

        @Override
        public synchronized void upsert(Row row) {
            Row existing = rows.get(row.notificationID());
            if (existing == null) {
                rows.put(row.notificationID(), row);
                return;
            }
            rows.put(row.notificationID(), new Row(existing.notificationID(), existing.id(), existing.sessionID(),
                    existing.childSessionID(), existing.kind(), existing.title(), row.status(), row.output(),
                    row.error(), row.recovery(), existing.timeCreated(), row.timeUpdated()));
        }

        @Override
        public synchronized void delete(String notificationID) {
            rows.remove(notificationID);
        }

        @Override
        public synchronized void deleteForSession(String sessionID) {
            rows.values().removeIf(r -> sessionID.equals(r.sessionID()) || sessionID.equals(r.childSessionID()));
        }

        @Override
        public synchronized List<Row> selectOrdered() {
            List<Row> out = new ArrayList<>(rows.values());
            out.sort(Comparator.comparingLong(Row::timeCreated).thenComparing(Row::notificationID));
            return out;
        }

        @Override
        public synchronized void acknowledge(String notificationID, String wakeParent) {
            if (wakeParent != null) {
                Inbox item = inbox.get(notificationID);
                SessionRow parent = sessions.get(wakeParent);
                boolean live = parent != null && !parent.reverted();
                if (item != null && wakeParent.equals(item.sessionID()) && "synthetic".equals(item.type()) && live) {
                    inbox.put(notificationID, new Inbox(item.id(), item.sessionID(), item.type(), true));
                }
            }
            rows.remove(notificationID);
        }

        /** Test and host hook: register a Session row (upstream {@code SessionTable}). */
        public synchronized void putSession(String id, boolean reverted) {
            sessions.put(id, new SessionRow(id, reverted));
        }

        /** Test and host hook: register a session-inbox row (upstream {@code SessionInboxTable}). */
        public synchronized void putInbox(String id, String sessionID, String type) {
            inbox.put(id, new Inbox(id, sessionID, type, false));
        }

        /** The inbox row's wake-on-restart flag, or false when absent. */
        public synchronized boolean wakeOnRestart(String id) {
            Inbox item = inbox.get(id);
            return item != null && item.wakeOnRestart();
        }

        /** Test hook: the stored row for {@code notificationID}, or null. */
        public synchronized Row get(String notificationID) {
            return rows.get(notificationID);
        }

        /** Test hook: the number of stored rows. */
        public synchronized int size() {
            return rows.size();
        }

        /** Test hook: a copy of the row map, keyed by notification ID (for legacy-migration fixtures). */
        public synchronized Map<String, Row> snapshot() {
            return new HashMap<>(rows);
        }
    }
}
