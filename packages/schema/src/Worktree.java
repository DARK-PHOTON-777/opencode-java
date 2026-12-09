package opencode.schema;

import static opencode.schema.Event.durable;
import static opencode.schema.Event.ephemeral;
import static opencode.schema.Event.inventory;
import static opencode.schema.Schema.AbsolutePath;
import static opencode.schema.Schema.optional;

import effect4j.Schema;
import effect4j.schema.Rec;
import effect4j.schema.TaggedErr;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Upstream {@code export * as Worktree from "./worktree.js"}. {@code List} (schema) is {@link #List_}. */
public final class Worktree {
    private Worktree() {}

    public static final Schema<String> StrategyID = Schema.trim()
        .check(Schema.isNonEmpty())
        .branded("Worktree.StrategyID");

    /** {@code CreateInput}: from/branch/directory/name may be null. */
    public record CreateInput(String projectID, String from, String branch, String directory, String name)
        implements Schema.Codec {}

    public static final Schema<Rec> CreateInput = Schema.struct(
            "projectID", Project.ID,
            "from", optional(AbsolutePath),
            "branch", optional(Schema.trim().check(Schema.isNonEmpty())),
            "directory", optional(AbsolutePath).annotate("description",
                "Parent directory for the new worktree. Uses the project's canonical configuration, then defaults to the server's data directory under worktree/<first six project ID characters>."),
            "name", optional(Schema.string()))
        .annotate("identifier", "Worktree.CreateInput");

    public record RemoveInput(String projectID, String directory, Boolean force) implements Schema.Codec {}

    public static final Schema<Rec> RemoveInput = Schema.struct(
            "projectID", Project.ID,
            "directory", AbsolutePath,
            "force", Schema.bool())
        .annotate("identifier", "Worktree.RemoveInput");

    public record Info(String directory) implements Schema.Codec {}

    public static final Schema<Rec> Info = Schema.struct("directory", AbsolutePath)
        .annotate("identifier", "Worktree.Info");

    public record Directory(String directory, String strategy) implements Schema.Codec {}

    public static final Schema<Rec> Directory = Schema.struct(
            "directory", AbsolutePath,
            "strategy", optional(Schema.string()))
        .annotate("identifier", "Worktree.Directory");

    public record ListEntry(String directory, String type) implements Schema.Codec {}

    public static final Schema<Rec> ListEntry = Schema.struct(
            "directory", AbsolutePath,
            "type", Schema.literals("root", "worktree"))
        .annotate("identifier", "Worktree.ListEntry");

    public static final Schema<TaggedErr> OperationError = Schema.taggedError("Worktree.OperationError", Schema.fields(
        "message", Schema.string(),
        "forceRequired", optional(Schema.bool())));

    /** Upstream {@code export const List}: renamed because {@code List} is java.util.List. */
    public static final Schema<java.util.List<Rec>> List_ = Schema.array(Directory).annotate("identifier", "Worktree.List");

    private static final opencode.schema.Event.Definition Updated =
        ephemeral("worktree.updated", Schema.fields("projectID", Project.ID));

    private static final opencode.schema.Event.Definition Resolved = durable(
        "worktree.resolved",
        new opencode.schema.Event.Durable(1, "projectID"),
        Schema.fields(
            "projectID", Project.ID,
            "directory", AbsolutePath,
            "previous", Project.ID,
            "adopted", optional(Schema.array(Project.ID))));

    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = Worktree.Updated;
        public static final opencode.schema.Event.Definition Resolved = Worktree.Resolved;
        public static final java.util.List<opencode.schema.Event.Definition> Definitions =
            inventory(Worktree.Updated, Worktree.Resolved);
    }

    /** {@code { readonly projectID, directory, workspaceID? }}: workspaceID may be null. */
    public record AdoptSession(String projectID, String directory, String workspaceID) {}

    /** {@code { projectID, directory, previous, adopted? }}: adopted may be null. */
    public record AdoptEvent(String projectID, String directory, String previous, java.util.List<String> adopted) {}

    /** {@code { projectID, subpath }}: subpath is null when the session is at the root. */
    public record Adoption(String projectID, String subpath) {}

    private static final Pattern WINDOWS = Pattern.compile("^/[a-z]:", Pattern.CASE_INSENSITIVE);

    private static String normalize(String value) {
        String[] segments = value.replace("\\", "/").split("/", -1);
        String result = "";
        for (String segment : segments) {
            if (segment.isEmpty() || segment.equals(".")) continue;
            if (segment.equals("..")) {
                // result.slice(0, result.lastIndexOf("/")): lastIndexOf -1 drops the final character
                int idx = result.lastIndexOf('/');
                result = idx < 0 ? result.substring(0, Math.max(0, result.length() - 1)) : result.substring(0, idx);
                continue;
            }
            result = result + "/" + segment;
        }
        return result;
    }

    /** Returns null when the session is not adopted (upstream {@code undefined}). */
    public static Adoption adopt(AdoptSession session, AdoptEvent event) {
        if (session.workspaceID() != null && !session.workspaceID().isEmpty()) return null;
        if (!session.projectID().equals(event.previous())
            && !session.projectID().equals("global") // Project.ID.global
            && !(event.adopted() != null && event.adopted().contains(session.projectID()))) {
            return null;
        }
        if (session.projectID().equals(event.projectID())) return null;
        String directory = normalize(session.directory());
        String root = normalize(event.directory());
        boolean windows = WINDOWS.matcher(root).find();
        String key = windows ? directory.toLowerCase(Locale.ROOT) : directory;
        String parent = windows ? root.toLowerCase(Locale.ROOT) : root;
        if (!key.equals(parent) && !key.startsWith(parent + "/")) return null;
        return new Adoption(event.projectID(), key.equals(parent) ? null : directory.substring(root.length() + 1));
    }
}
