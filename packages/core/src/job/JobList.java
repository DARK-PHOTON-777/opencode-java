package opencode.core.job;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import opencode.core.Job;

/**
 * Upstream {@code core/src/job/list.ts} ({@code export * as JobList}). The listed shape of jobs: {@link #item} projects
 * one live job, and {@link #read} merges the durable {@code job} rows with the live registry, as the list endpoint
 * shows them. The file is named {@code JobList} because {@code List} clashes with {@code java.util.List}.
 *
 * <p>Items are the schema shapes {@code opencode.schema.Job.Info} (upstream {@code Job.Info}). The registry type
 * {@code opencode.core.Job.Info} is upstream's {@code Info} from {@code job.ts}.
 */
public final class JobList {
    private JobList() {}

    /** One live registry entry, as {@link #read} sees it (upstream {@code Live}). */
    public interface Live {
        Job.Info info();

        boolean isBackgrounded();

        boolean consumed();

        boolean settling();

        Recovery recovery();
    }

    /** Upstream {@code item}: the listed shape of one live job. */
    public static opencode.schema.Job.Info item(Job.Info info, Recovery recovery) {
        return toItem(info.id, info.status, info.title, info.started_at, info.completed_at, recovery);
    }

    /**
     * Upstream {@code read}: rows of the durable table (decodable recovery only), then live backgrounded entries whose
     * row is absent. {@code active} is a snapshot of the registry keyed by job ID.
     */
    public static List<opencode.schema.Job.Info> read(Sql.Store db, Supplier<Map<String, ? extends Live>> active) {
        List<Sql.Row> rows = db.selectOrdered();
        Map<String, ? extends Live> jobs = active.get();
        Set<String> seen = new HashSet<>();
        List<opencode.schema.Job.Info> items = new ArrayList<>();
        for (Sql.Row row : rows) {
            if (row.recovery() == null) continue;
            seen.add(row.notificationID());
            Live live = jobs.get(row.id());
            boolean sameGeneration = live != null && row.notificationID().equals(live.info().notificationID);
            String status = sameGeneration ? live.info().status : row.status();
            Long completed = sameGeneration ? live.info().completed_at
                    : !"running".equals(row.status()) ? (Long) row.timeUpdated() : null;
            String title = sameGeneration && live.info().title != null ? live.info().title : row.title();
            items.add(toItem(row.id(), status, title, row.timeCreated(), completed, row.recovery()));
        }
        for (Live live : jobs.values()) {
            if (live.consumed() || live.settling()) continue;
            if (!live.isBackgrounded() || live.recovery() == null) continue;
            if (live.info().notificationID != null && seen.contains(live.info().notificationID)) continue;
            Job.Info info = live.info();
            items.add(toItem(info.id, info.status, info.title, info.started_at, info.completed_at, live.recovery()));
        }
        return items;
    }

    private static opencode.schema.Job.Info toItem(String id, String status, String title, long started,
            Long completed, Recovery recovery) {
        opencode.schema.Job.Time time = new opencode.schema.Job.Time(started, completed);
        return switch (recovery) {
            case Recovery.CodeMode r -> new opencode.schema.Job.CodeMode(id, r.sessionID(), status, title, time);
            case Recovery.Shell r -> new opencode.schema.Job.Shell(id, r.sessionID(), status, title, time, r.shellID(),
                    r.command());
            case Recovery.Subagent r -> new opencode.schema.Job.Subagent(id, r.parentSessionID(), status, title, time,
                    r.childSessionID(), r.agent(), r.description());
            case Recovery.Video r -> new opencode.schema.Job.Video(id, r.sessionID(), status, title, time, r.path());
            case Recovery.Image r -> new opencode.schema.Job.Image(id, r.sessionID(), status, title, time, r.path(),
                    r.model());
        };
    }
}
