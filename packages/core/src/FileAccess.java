package opencode.core;

import effect4j.Eff;
import effect4j.Effect;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import opencode.core.environment.Files;
import opencode.core.environment.Files.Files_;

/**
 * Port of core/src/file-access.ts (namespace {@code FileAccess}), for the local environment only.
 *
 * <p>Path resolution is lexical (POSIX rules, as {@code path.posix} in upstream on a non-Windows host); symlinks are
 * followed only where upstream follows them: the external boundary's type ({@link Files#typeFollowing}) and the
 * repository search ({@link Files#exists}). An internal path (under the working directory or the project worktree) needs
 * no approval; any other path needs {@code external_directory} approval for its boundary, and the file's own
 * {@code read} or {@code edit} rule is checked after that.
 *
 * <p>Not ported here: paired machines and remote environments (the {@code machine} field, the {@code place} cross-
 * environment rules, {@code environments}, the {@code machines} flag), and {@code locate}'s Place result (this port returns
 * a {@link Target}). The narrow {@link Service} keeps the names and shapes the tools use.
 */
public final class FileAccess {
    private FileAccess() {}

    /** Upstream {@code Kind}: the approval-boundary selector. */
    public static final String KIND_FILE = "file";
    public static final String KIND_DIRECTORY = "directory";

    /**
     * Upstream {@code FileAccess.Invocation}: the session and tool call a permission request belongs to. The two-argument
     * constructor is the stand-in shape (no agent, no message ID).
     */
    public record Invocation(String sessionID, String callID, String agent, String messageID) {
        public Invocation(String sessionID, String callID) {
            this(sessionID, callID, null, null);
        }
    }

    /** Upstream {@code Environment} of a target, narrowed to the files backend. */
    public record Environment(Files_ files, String id) {
        /** The local environment, the only id this port produces. */
        public static final String LOCAL_ID = "local";

        public Environment(Files_ files) {
            this(files, LOCAL_ID);
        }
    }

    /** Upstream {@code ExternalDirectoryAuthorization}: the approval boundary of a target outside the Location. */
    public record ExternalDirectory(String action, String directory, String resource, String save) {}

    /**
     * Upstream {@code Target}. {@code externalDirectory} is null for an internal target (no approval needed). The
     * three-argument constructor is the stand-in shape.
     */
    public record Target(String absolute, String resource, Environment environment, ExternalDirectory externalDirectory) {
        public Target(String absolute, String resource, Environment environment) {
            this(absolute, resource, environment, null);
        }
    }

    /**
     * The Location a session works in: its directory (the working directory) and the project directory (the worktree
     * that also counts as internal). Upstream reads these from {@code Location.Service}.
     */
    public record Location(String directory, String projectDirectory) {}

    /** Upstream {@code externalDirectoryRequest}: the batched external_directory request for some targets. */
    public record ExternalRequest(List<String> resources, List<String> save) {}

    /** Narrow upstream {@code FileAccess.Service}. */
    public interface Service {
        /** Upstream {@code access.resolve({ path, kind })}. */
        Effect<Target, Object> resolve(String path, String kind);

        /** Upstream {@code access.authorizeExternal(targets, context)}. */
        Effect<Void, Object> authorizeExternal(List<Target> targets, Invocation context);

        /** Upstream {@code access.authorizeExternal(targets, context, metadata)}. Default ignores the metadata. */
        default Effect<Void, Object> authorizeExternal(List<Target> targets, Invocation context,
                Map<String, Object> metadata) {
            return authorizeExternal(targets, context);
        }

        /** Upstream {@code access.locate(path)}: a typed path located to its target (lexical, no approval). */
        Effect<Target, Object> locate(String path);

        /**
         * Upstream {@code access.authorizeRead(path, context, { siblingOf })}: resolves a path for reading and asks for
         * the read permission. Default throws, so fakes that only serve writes need not implement it.
         */
        default Effect<Target, Object> authorizeRead(String path, Invocation context, Target siblingOf) {
            throw new UnsupportedOperationException("authorizeRead: not implemented by this FileAccess");
        }
    }

    // ------------------------------------------------------------------ pure helpers

    /** Upstream {@code always(target)}: the save pattern for a file action; every file on the local machine. */
    public static String always(Target target) {
        return "*";
    }

    /** Upstream {@code key(target)}: identifies a file across environments, length-prefixed. */
    public static String key(Target target) {
        return target.environment().id().length() + ":" + target.environment().id() + ":" + target.absolute();
    }

    /**
     * Upstream {@code externalDirectoryRequest}: the resources of the external targets, de-duplicated by resource in
     * first-seen order; {@code save} is the saves in the same order, or null when any of them has none.
     */
    public static ExternalRequest externalDirectoryRequest(List<Target> targets) {
        List<ExternalDirectory> external = new ArrayList<>();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (Target target : targets) {
            ExternalDirectory item = target.externalDirectory();
            if (item == null) continue;
            if (seen.add(item.resource())) external.add(item);
        }
        if (external.isEmpty()) return null;
        List<String> resources = external.stream().map(ExternalDirectory::resource).toList();
        boolean allSaved = external.stream().allMatch(item -> item.save() != null);
        List<String> save = allSaved ? external.stream().map(ExternalDirectory::save).toList() : null;
        return new ExternalRequest(resources, save);
    }

    /**
     * Upstream {@code resolvePath}: expands a leading {@code ~} against {@code home}, normalizes Windows shell drive paths
     * (via {@code FsUtil.windowsPath}, a no-op off Windows), and resolves the result lexically against {@code directory}.
     */
    public static String resolvePath(String directory, String input, String home) {
        String normalized = opencode.util.FsUtil.windowsPath(input);
        String expanded;
        if (normalized.equals("~")) {
            expanded = home;
        } else if (normalized.startsWith("~/") || (isWindows() && normalized.startsWith("~\\"))) {
            expanded = join(home, normalized.substring(2));
        } else {
            expanded = normalized;
        }
        return resolvePosix(directory, expanded);
    }

    /** {@link #resolvePath} with the user's home directory. */
    public static String resolvePath(String directory, String input) {
        return resolvePath(directory, input, System.getProperty("user.home"));
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    /** {@code path.posix.resolve(base, p)} for an absolute base. */
    static String resolvePosix(String base, String p) {
        return normalize(p.startsWith("/") ? p : base + "/" + p);
    }

    /** {@code path.posix.join(a, b)}. */
    static String join(String a, String b) {
        return normalize(a + "/" + b);
    }

    /** {@code path.posix.normalize} for an absolute path: drops {@code .} and empty segments, pops on {@code ..}, clamps at root. */
    static String normalize(String p) {
        List<String> stack = new ArrayList<>();
        for (String segment : p.split("/")) {
            if (segment.isEmpty() || segment.equals(".")) continue;
            if (segment.equals("..")) {
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
                continue;
            }
            stack.add(segment);
        }
        return "/" + String.join("/", stack);
    }

    /** {@code path.posix.dirname} for a normalized absolute path. */
    static String dirname(String p) {
        if (p.equals("/")) return "/";
        int at = p.lastIndexOf('/');
        return at <= 0 ? "/" : p.substring(0, at);
    }

    /** {@code path.posix.relative(from, to)} for normalized absolute paths; empty when they are the same. */
    static String relative(String from, String to) {
        List<String> a = segments(from);
        List<String> b = segments(to);
        int common = 0;
        while (common < a.size() && common < b.size() && a.get(common).equals(b.get(common))) common++;
        List<String> out = new ArrayList<>();
        for (int i = common; i < a.size(); i++) out.add("..");
        out.addAll(b.subList(common, b.size()));
        return String.join("/", out);
    }

    private static List<String> segments(String p) {
        List<String> out = new ArrayList<>();
        for (String segment : p.split("/")) {
            if (!segment.isEmpty()) out.add(segment);
        }
        return out;
    }

    /** Upstream {@code FSUtil.contains}: the child is the parent or lies under it. */
    static boolean contains(String parent, String child) {
        String rel = relative(parent, child);
        return rel.isEmpty() || (!rel.equals("..") && !rel.startsWith("../") && !rel.startsWith("/"));
    }

    /** Matches a local reserved environment prefix (`local:`, `wrk_...:`) at the start of a path's text. */
    private static final Pattern RESERVED_PREFIX = Pattern.compile("^(?:local|wrk_[A-Za-z0-9_]+):");

    /**
     * Upstream {@code EnvironmentPath.local(path, { reservedOnly: true })}: a relative local path whose text would read as a
     * reserved environment prefix gets a leading {@code ./}; anything else is kept as it is.
     */
    static String localResource(String relative) {
        return RESERVED_PREFIX.matcher(relative).find() ? "./" + relative : relative;
    }

    /** Upstream {@code Project.root} with the default markers: the nearest directory at or above {@code start} holding a marker. */
    static String projectRoot(Files_ files, String start) {
        String current = start;
        while (true) {
            for (String marker : List.of(".git", ".hg")) {
                try {
                    if (Eff.await(Files.exists(files, join(current, marker)))) return current;
                } catch (Eff.Failed failed) {
                    // Upstream orElseSucceed(undefined): a failed probe means no root.
                    return null;
                }
            }
            if (dirname(current).equals(current)) return null;
            current = dirname(current);
        }
    }

    // ------------------------------------------------------------------ live implementation

    /**
     * The local FileAccess: upstream {@code layer} with the environment files, the Location and a {@link Permission.Service}
     * for the approvals. {@code home} is upstream's {@code Global.Path.home}.
     */
    public static final class Live implements Service {
        private final Files_ files;
        private final Location location;
        private final Permission.Service permission;
        private final String home;

        public Live(Files_ files, Location location, Permission.Service permission, String home) {
            this.files = files;
            this.location = location;
            this.permission = permission;
            this.home = home;
        }

        public Live(Files_ files, Location location, Permission.Service permission) {
            this(files, location, permission, System.getProperty("user.home"));
        }

        /** Upstream {@code resolve}: lexical resolution, internal or external classification. */
        @Override
        public Effect<Target, Object> resolve(String path, String kind) {
            return Eff.fn(() -> resolveNow(path, kind));
        }

        private Target resolveNow(String path, String kind) {
            String absolute = resolvePath(location.directory(), path, home);
            String worktree = resolvePosix("/", location.projectDirectory());
            boolean internal = contains(location.directory(), absolute)
                    || (!worktree.equals("/") && contains(worktree, absolute));
            Environment environment = new Environment(files);
            if (internal) {
                String relative = relative(location.directory(), absolute);
                return new Target(absolute, localResource(relative.isEmpty() ? "." : relative), environment, null);
            }
            return new Target(absolute, absolute, environment, externalBoundary(absolute, kind));
        }

        /**
         * Upstream {@code externalBoundary}: the directory the approval covers. A directory target is its own boundary;
         * otherwise the parent. The save pattern widens to the enclosing repository when one exists.
         */
        private ExternalDirectory externalBoundary(String absolute, String kind) {
            String type = kind;
            if (type == null) {
                // A missing target has no type yet (a prospective file): upstream's catchTag(NotFound) gives undefined.
                type = Eff.await(Files.typeFollowing(files, absolute)
                        .catchTag("Environment.NotFound", error -> Effect.succeed(null)));
            }
            String directory = KIND_DIRECTORY.equals(type) ? absolute : dirname(absolute);
            String contents = join(directory, "*");
            String root = projectRoot(files, directory);
            return new ExternalDirectory("external_directory", directory, contents,
                    root != null ? join(root, "*") : contents);
        }

        /** Upstream {@code authorizeExternal}: one batched external_directory request for the targets. */
        @Override
        public Effect<Void, Object> authorizeExternal(List<Target> targets, Invocation context) {
            return authorizeExternal(targets, context, null);
        }

        @Override
        public Effect<Void, Object> authorizeExternal(List<Target> targets, Invocation context,
                Map<String, Object> metadata) {
            return Eff.fn(() -> {
                authorizeExternalNow(targets, context, metadata);
                return null;
            });
        }

        private void authorizeExternalNow(List<Target> targets, Invocation context, Map<String, Object> metadata) {
            ExternalRequest request = externalDirectoryRequest(targets);
            if (request == null) return;
            Permission.AssertInput input = Permission.request(context, "external_directory", request.resources(),
                    request.save(), metadata);
            Eff.await(permission.assertPermission(input));
        }

        /** Upstream {@code locate}: the lexical target of a path, with no approval. */
        @Override
        public Effect<Target, Object> locate(String path) {
            return Eff.fn(() -> {
                String absolute = resolvePath(location.directory(), path, home);
                return new Target(absolute, absolute, new Environment(files), null);
            });
        }

        /** Upstream {@code authorizeRead}: filename recovery shares the directory approval; the read rule is checked last. */
        @Override
        public Effect<Target, Object> authorizeRead(String path, Invocation context, Target siblingOf) {
            return Eff.fn(() -> {
                Target target = resolveNow(path, siblingOf != null ? KIND_FILE : null);
                boolean sibling = siblingOf != null
                        && dirname(target.absolute()).equals(dirname(siblingOf.absolute()));
                if (!sibling) authorizeExternalNow(List.of(target), context, null);
                Eff.await(permission.assertPermission(Permission.request(context, "read",
                        List.of(target.resource()), List.of(always(target)), null)));
                return target;
            });
        }
    }
}
