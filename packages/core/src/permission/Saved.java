package opencode.core.permission;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Port of core/src/permission/saved.ts (namespace {@code PermissionSaved}), narrowed to the store interface the
 * permission engine needs. Upstream persists rows in the database; here {@link Store} is the seam and {@link Memory} is
 * the in-process implementation.
 *
 * <p>Upstream's unique index on (project, action, resource) is kept: {@code add} of a duplicate is a no-op, and
 * {@code update} to a duplicate fails with {@link ConflictError}.
 */
public final class Saved {
    private Saved() {}

    /** Upstream {@code Info}. */
    public record Info(String id, String projectID, String action, String resource) {}

    /**
     * Upstream {@code PermissionSaved.NotFoundError} and {@code PermissionSaved.ConflictError}, as one typed failure
     * whose {@link #_tag()} names which.
     */
    public static final class UpdateError extends RuntimeException implements effect4j.Tagged {
        private final String tag;
        public final String id;

        UpdateError(String tag, String id, String message) {
            super(message);
            this.tag = tag;
            this.id = id;
        }

        @Override
        public String _tag() {
            return tag;
        }
    }

    /** Upstream {@code Interface}, narrowed: the saved-approval operations the engine and its tests use. */
    public interface Store {
        /** Upstream {@code list({ projectID })}; a null projectID lists every project. */
        List<Info> list(String projectID);

        /** Upstream {@code add({ projectID, action, resources })}: empty input is a no-op; duplicates are ignored. */
        void add(String projectID, String action, List<String> resources);

        /** Upstream {@code update({ id, action?, resource? })}: null fields keep their value. */
        Info update(String id, String action, String resource);

        /** Upstream {@code remove(id)}. */
        void remove(String id);
    }

    /** In-memory {@link Store}: the saved approvals of this process. */
    public static final class Memory implements Store {
        private final List<Info> rows = new ArrayList<>();

        @Override
        public synchronized List<Info> list(String projectID) {
            List<Info> out = new ArrayList<>();
            for (Info row : rows) {
                if (projectID == null || row.projectID().equals(projectID)) out.add(row);
            }
            return out;
        }

        @Override
        public synchronized void add(String projectID, String action, List<String> resources) {
            if (resources == null || resources.isEmpty()) return;
            for (String resource : resources) {
                if (indexOf(projectID, action, resource) >= 0) continue;
                rows.add(new Info("psv_" + UUID.randomUUID().toString().replace("-", ""), projectID, action, resource));
            }
        }

        @Override
        public synchronized Info update(String id, String action, String resource) {
            int at = indexOfId(id);
            if (at < 0) throw new UpdateError("PermissionSaved.NotFoundError", id, "Saved permission not found: " + id);
            Info current = rows.get(at);
            String nextAction = action != null ? action : current.action();
            String nextResource = resource != null ? resource : current.resource();
            int clash = indexOf(current.projectID(), nextAction, nextResource);
            if (clash >= 0 && clash != at)
                throw new UpdateError("PermissionSaved.ConflictError", id,
                        "Saved permission conflicts with an existing rule: " + nextAction + " " + nextResource);
            Info updated = new Info(id, current.projectID(), nextAction, nextResource);
            rows.set(at, updated);
            return updated;
        }

        @Override
        public synchronized void remove(String id) {
            rows.removeIf(row -> row.id().equals(id));
        }

        private int indexOf(String projectID, String action, String resource) {
            for (int i = 0; i < rows.size(); i++) {
                Info row = rows.get(i);
                if (row.projectID().equals(projectID) && row.action().equals(action) && row.resource().equals(resource))
                    return i;
            }
            return -1;
        }

        private int indexOfId(String id) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).id().equals(id)) return i;
            }
            return -1;
        }
    }
}
