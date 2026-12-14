package opencode.core;

import effect4j.Eff;
import effect4j.Effect;
import effect4j.Tagged;
import effect4j.schema.Rec;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import opencode.core.permission.Policy;
import opencode.core.skill.Discovery;
import opencode.schema.Instruction;
import opencode.schema.Skill.Info;
import opencode.util.FsUtil;
import opencode.util.Glob;

/**
 * Port of core/src/skill.ts (namespace {@code Skill}).
 *
 * <p>Deviations from upstream (see port/status/m13-skill.md): the {@code Layer}/{@code node} wiring and the Bus are not
 * ported. {@link Registry} replaces {@code State.create}: the state is rebuilt from the active transforms, and a
 * {@code Runnable} stands in for {@code bus.publish(Skill.Event.Updated)}. Schema types ({@code Info}, {@code ID},
 * {@code Source}, {@code Event}) come from {@code opencode.schema.Skill}. Upstream branded strings are plain strings;
 * {@code FilePath} is a string that {@link #parseFilePath} has checked.
 */
public final class Skill {
    private Skill() {}

    /** Upstream {@code Skill.ID}: a skill identifier (a plain string here). */
    public static final effect4j.Schema<String> ID = opencode.schema.Skill.ID;
    /** Upstream {@code Skill.Name}. */
    public static final effect4j.Schema<String> Name = opencode.schema.Skill.Name;
    /** Upstream {@code Skill.Event}: the {@code skill.updated} definition. */
    public static final class Event {
        private Event() {}

        public static final opencode.schema.Event.Definition Updated = opencode.schema.Skill.Event.Updated;
    }

    /** The manifest file every skill folder has. Upstream {@code manifest}. */
    public static final String manifest = "SKILL.md";

    /** Upstream {@code NotFoundError}: no skill with this ID. */
    public record NotFoundError(String skill) implements Tagged {
        @Override
        public String _tag() {
            return "Skill.NotFoundError";
        }
    }

    /** Upstream {@code FileNotFoundError}: the skill has no such file. */
    public record FileNotFoundError(String skill, String file) implements Tagged {
        @Override
        public String _tag() {
            return "Skill.FileNotFoundError";
        }
    }

    /** Upstream {@code LoadReason}: why a skill or one of its files couldn't be loaded. */
    public sealed interface LoadReason extends Tagged
            permits LoadReason.Unavailable, LoadReason.Mismatch, LoadReason.NotConfirmed {
        /** The server failed or couldn't be reached. */
        record Unavailable(String file, String detail) implements LoadReason {
            @Override
            public String _tag() {
                return "Unavailable";
            }
        }

        /** The file the server served doesn't match what it listed. {@code check} is one of the four upstream literals. */
        record Mismatch(String file, String check, String detail) implements LoadReason {
            @Override
            public String _tag() {
                return "Mismatch";
            }
        }

        /** The server didn't confirm a skill named by address. */
        record NotConfirmed(String server, String uri, String detail) implements LoadReason {
            @Override
            public String _tag() {
                return "NotConfirmed";
            }
        }
    }

    /** Upstream {@code LoadError}. */
    public record LoadError(String skill, LoadReason reason) implements Tagged {
        @Override
        public String _tag() {
            return "Skill.LoadError";
        }

        /** Upstream {@code message} getter. */
        public String message() {
            if (reason instanceof LoadReason.NotConfirmed n) {
                return "MCP server \"" + n.server() + "\" did not confirm " + n.uri() + ": " + n.detail();
            }
            if (reason instanceof LoadReason.Unavailable u) {
                return "Failed to load " + u.file() + " of skill " + skill + ": " + u.detail();
            }
            LoadReason.Mismatch m = (LoadReason.Mismatch) reason;
            return "Failed to load " + m.file() + " of skill " + skill + ": " + m.detail();
        }
    }

    /**
     * Upstream {@code Resolver}: finds a skill no registered skill has the ID of and registers it. Effect value is the ID it
     * registered, or null when the ID isn't one this source can look up.
     */
    @FunctionalInterface
    public interface Resolver {
        Effect<String, Object> resolve(String id);
    }

    /** Upstream {@code Origin}: where a skill not on this machine comes from. {@code version} changes with its files. */
    public record Origin(String type, String server, String version) {}

    /** Upstream {@code Location}: a folder on disk, or only in the registry under {@code skill://<id>/}. */
    public sealed interface Location permits Location.Disk, Location.Virtual {
        record Disk(String directory) implements Location {}

        record Virtual() implements Location {}
    }

    /** Upstream {@code available(skills, policy)}: skills the policy does not deny. */
    public static List<Info> available(List<Info> skills, Policy.Value policy) {
        List<Info> out = new ArrayList<>();
        for (Info skill : skills) {
            if (!"deny".equals(Policy.evaluate(policy, "skill", skill.id(), null).effect())) out.add(skill);
        }
        return out;
    }

    /** Upstream {@code uri(id, file?)}. */
    public static String uri(String id) {
        return "skill://" + id;
    }

    public static String uri(String id, String file) {
        return file != null ? "skill://" + id + "/" + file : uri(id);
    }

    /** Upstream {@code isUri(value)}. */
    public static boolean isUri(String value) {
        return value.startsWith("skill://");
    }

    /** Upstream {@code locate(skill)}. Directory is the path's dirname (POSIX form). */
    public static Location locate(Info skill) {
        return isUri(skill.path()) ? new Location.Virtual() : new Location.Disk(dirname(skill.path()));
    }

    private static String dirname(String path) {
        int slash = path.lastIndexOf('/');
        if (slash < 0) return ".";
        if (slash == 0) return "/";
        return path.substring(0, slash);
    }

    private static String basename(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /**
     * Upstream {@code parseFilePath(value)}: a safe path relative to a skill's folder, or null. Upstream's branded
     * {@code FilePath} is the plain string here.
     */
    public static String parseFilePath(String value) {
        return Discovery.isSafeRelativePath(value) ? value : null;
    }

    /** Upstream {@code Address}: {@code file} is null for the skill's folder. */
    public record Address(String id, String file, String uri) {}

    /** Upstream {@code parseAddress(value)}: a {@code skill://<id>/<file>} path, or null when it isn't a safe one. */
    public static Address parseAddress(String value) {
        if (!isUri(value)) return null;
        String trimmed = value.substring("skill://".length()).replaceAll("/+$", "");
        int slash = trimmed.indexOf('/');
        String id = slash == -1 ? trimmed : trimmed.substring(0, slash);
        if (!Discovery.isSafeSegment(id)) return null;
        if (slash == -1) return new Address(id, null, uri(id));
        String file = parseFilePath(trimmed.substring(slash + 1));
        return file == null ? null : new Address(id, file, uri(id, file));
    }

    private static final Pattern JS_WS = Pattern.compile(
            "^[\\s\\uFEFF\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+"
                    + "|[\\s\\uFEFF\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+$");

    /** JavaScript {@code String.prototype.trim}. */
    static String jsTrim(String s) {
        return JS_WS.matcher(s).replaceAll("");
    }

    /** Collation for {@code localeCompare} (ICU in upstream); the JDK collator is the closest stand-in. */
    private static final Collator COLLATOR = Collator.getInstance(Locale.ROOT);

    /** Upstream {@code toModelOutput(skill, files)}. */
    public static String toModelOutput(Info skill, List<String> files) {
        Location location = locate(skill);
        String directory = location instanceof Location.Disk disk ? disk.directory() : uri(skill.id());
        List<String> lines = new ArrayList<>(List.of(
                "<skill_content name=\"" + skill.name() + "\">",
                "# Skill: " + skill.name(),
                "",
                jsTrim(skill.content()),
                "",
                "Base directory for this skill: " + directory,
                "Relative paths in this skill (e.g., scripts/, reference/) are relative to this base directory.",
                "Note: file list is sampled.",
                "",
                "<skill_files>"));
        for (String file : files) lines.add("<file>" + file + "</file>");
        lines.add("</skill_files>");
        lines.add("</skill_content>");
        return String.join("\n", lines);
    }

    /**
     * Upstream {@code Skill.prepare}: where the skill lives and its model-facing output. The scan is the upstream
     * {@code fs.scan}; {@link Scanner} is the narrow form of {@link FsUtil.Interface#scan}.
     */
    @FunctionalInterface
    public interface Scanner {
        Effect<List<String>, Object> scan(String pattern, Glob.Options options);
    }

    /** Upstream {@code prepare} result. */
    public record Prepared(String directory, String output) {}

    /**
     * Upstream {@code prepare(fs, skill, virtualFiles?)}. {@code virtualFiles} may be null (upstream {@code undefined}).
     */
    public static Effect<Prepared, Object> prepare(Scanner scanner, Info skill, List<String> virtualFiles) {
        Location location = locate(skill);
        if (location instanceof Location.Virtual) {
            String directory = uri(skill.id());
            List<String> files = (virtualFiles == null ? List.<String>of() : virtualFiles).stream()
                    .filter(file -> !file.equals(manifest))
                    .sorted()
                    .limit(10)
                    .map(file -> uri(skill.id(), file))
                    .toList();
            return Effect.succeed(new Prepared(directory, toModelOutput(skill, files)));
        }
        String directory = ((Location.Disk) location).directory();
        Effect<List<String>, Object> files = basename(skill.path()).equals(manifest)
                ? scanner.scan("**/*", new Glob.Options(directory, true, "file", true, null, FsUtil.ignoreGlobs))
                        .map(found -> found.stream()
                                .filter(file -> !basename(file).equals(manifest))
                                .sorted()
                                .limit(10)
                                .toList())
                : Effect.succeed(List.<String>of());
        return files.map(listed -> new Prepared(directory, toModelOutput(skill, listed)));
    }

    /** Mutable working copy of a skill inside the editor ({@code DeepMutable<Info>}). */
    public static final class Draft {
        public String id;
        public String name;
        public String description;
        public Boolean autoinvoke;
        public String path;
        public String content;

        Draft(Info skill, String content) {
            this.id = skill.id();
            this.name = skill.name();
            this.description = skill.description();
            this.autoinvoke = skill.autoinvoke();
            this.path = skill.path();
            this.content = content;
        }

        /** The immutable Info this draft currently holds. */
        public Info toInfo() {
            return new Info(id, name, description, autoinvoke, path, content);
        }
    }

    /** Upstream {@code Editor}: the mutation surface handed to {@code transform} callbacks. */
    public interface Editor {
        /** Upstream {@code list()}: the drafts in registration order. */
        List<Draft> list();

        /** Upstream {@code get(id)}: the draft, or null. */
        Draft get(String id);

        /**
         * Upstream {@code add(skill, files, origin)} with inline {@code content}. Files are {@code String}, {@code byte[]}
         * or an {@code Effect<Object, LoadError>} that loads them on first use.
         */
        void add(Info skill, Map<String, Object> files, Origin origin);

        /**
         * Upstream {@code add} with an effect as {@code content}: listed with {@code content: ""} until it is loaded.
         */
        void addLazy(Info skill, Effect<String, Object> content, Map<String, Object> files, Origin origin);

        /** Upstream {@code update(id, fn)}: a missing ID is a no-op. The draft's ID is kept. */
        void update(String id, Consumer<Draft> update);

        /** Upstream {@code remove(id)}. */
        void remove(String id);

        /** Upstream {@code resolve(resolver)}. */
        void resolve(Resolver resolver);
    }

    /** Upstream {@code Skill.Approval}: the {@code resources} and {@code save} patterns a permission request uses. */
    public record Approval(List<String> resources, List<String> save) {}

    /** Narrow upstream {@code Skill.Interface}. Effects fail with the upstream error types; absent values are null. */
    public interface Service {
        Effect<Info, Object> get(String id);

        /** The SKILL.md body, loaded when the skill doesn't have it inline. */
        Effect<String, Object> content(String id);

        /** Paths of the skill's virtual files besides SKILL.md; null when the skill is absent. */
        Effect<List<String>, Object> files(String id);

        /** One file of a skill; fails with {@link NotFoundError}, {@link FileNotFoundError} or {@link LoadError}. */
        Effect<byte[], Object> read(String id, String file);

        Effect<List<Info>, Object> list();

        /** The skill with this ID, or the one a resolver finds for it; null when none. */
        Effect<Info, Object> resolve(String id);

        Effect<Approval, Object> approval(String id);

        /** The body as the model is given it, led by its origin when that isn't this machine. */
        Effect<String, Object> instructions(String id);

        /** Upstream {@code transform(fn)}: applies {@code fn} now; disposing the registration removes it. */
        Effect<opencode.core.State.Registration, Object> transform(Consumer<Editor> fn);

        /** Upstream {@code reload}: rebuilds the state from its transforms and notifies. */
        Effect<Void, Object> reload();
    }

    /** Rebuilt state: the entries in registration order, and the resolvers. */
    private record Entry(Draft info, Effect<String, Object> load, Map<String, Object> files, Origin origin) {}

    private record Data(LinkedHashMap<String, Entry> entries, List<Resolver> resolvers) {}

    /**
     * Upstream {@code layer} with {@code State.create} replaced by a rebuild: the state is the initial (empty) value with
     * every active transform applied in order. {@code onUpdated} stands in for {@code bus.publish(Event.Updated)} and is
     * called after each change is applied.
     */
    public static final class Registry implements Service {
        private final Runnable onUpdated;
        private final List<Consumer<Editor>> transforms = new ArrayList<>();
        private Data data = new Data(new LinkedHashMap<>(), new ArrayList<>());

        public Registry(Runnable onUpdated) {
            this.onUpdated = onUpdated;
        }

        public Registry() {
            this(() -> {});
        }

        private Data rebuild() {
            Data fresh = new Data(new LinkedHashMap<>(), new ArrayList<>());
            for (Consumer<Editor> transform : transforms) transform.accept(new EditorImpl(fresh));
            return fresh;
        }

        @Override
        public Effect<opencode.core.State.Registration, Object> transform(Consumer<Editor> fn) {
            return Effect.sync(() -> {
                transforms.add(fn);
                fn.accept(new EditorImpl(data));
                onUpdated.run();
                Consumer<Editor> self = fn;
                return new opencode.core.State.Registration(Effect.<Void, Object>sync(() -> {
                    transforms.remove(self);
                    data = rebuild();
                    onUpdated.run();
                    return null;
                }));
            });
        }

        @Override
        public Effect<Void, Object> reload() {
            return Effect.sync(() -> {
                data = rebuild();
                onUpdated.run();
                return null;
            });
        }

        @Override
        public Effect<Info, Object> get(String id) {
            return Effect.sync(() -> {
                Entry entry = data.entries().get(id);
                return entry == null ? null : entry.info().toInfo();
            });
        }

        @Override
        public Effect<String, Object> content(String id) {
            return Effect.suspend(() -> {
                Entry entry = data.entries().get(id);
                if (entry == null) return Effect.succeed("");
                // A plugin can set `content` on a lazy skill, and what it set wins.
                if (entry.load() == null || !entry.info().content.isEmpty()) return Effect.succeed(entry.info().content);
                return entry.load().map(loaded -> (String) loaded);
            });
        }

        @Override
        public Effect<List<String>, Object> files(String id) {
            return Effect.sync(() -> {
                Entry entry = data.entries().get(id);
                return entry == null ? null : List.copyOf(entry.files().keySet());
            });
        }

        @Override
        public Effect<byte[], Object> read(String id, String file) {
            return Eff.gen(() -> {
                Entry entry = data.entries().get(id);
                if (entry == null) throw new Eff.Failed(new NotFoundError(id));
                Object value = file.equals(manifest) ? Eff.await(content(id)) : entry.files().get(file);
                if (value == null) throw new Eff.Failed(new FileNotFoundError(id, file));
                Object loaded = value instanceof Effect<?, ?> lazy ? Eff.await(castEffect(lazy)) : value;
                if (loaded instanceof String text) return text.getBytes(StandardCharsets.UTF_8);
                return (byte[]) loaded;
            });
        }

        @Override
        public Effect<List<Info>, Object> list() {
            return Effect.sync(() -> data.entries().values().stream().map(entry -> entry.info().toInfo()).toList());
        }

        @Override
        public Effect<Info, Object> resolve(String id) {
            return Eff.gen(() -> {
                Entry known = data.entries().get(id);
                if (known != null) return known.info().toInfo();
                for (Resolver resolver : List.copyOf(data.resolvers())) {
                    String found = Eff.await(resolver.resolve(id));
                    if (found != null) {
                        Entry entry = data.entries().get(found);
                        return entry == null ? null : entry.info().toInfo();
                    }
                }
                return null;
            });
        }

        @Override
        public Effect<Approval, Object> approval(String id) {
            return Effect.sync(() -> {
                Entry entry = data.entries().get(id);
                Origin origin = entry == null ? null : entry.origin();
                if (origin == null) return new Approval(List.of(id), List.of(id));
                String versioned = id + "@" + origin.version();
                return new Approval(List.of(id, versioned), List.of(versioned));
            });
        }

        @Override
        public Effect<String, Object> instructions(String id) {
            return Eff.gen(() -> {
                String body = Eff.await(content(id));
                Entry entry = data.entries().get(id);
                Origin origin = entry == null ? null : entry.origin();
                if (origin == null) return body;
                return "This skill comes from MCP server \"" + origin.server()
                        + "\", not from this machine.\n\n" + body;
            });
        }

        private final class EditorImpl implements Editor {
            private final Data state;

            EditorImpl(Data state) {
                this.state = state;
            }

            @Override
            public List<Draft> list() {
                return state.entries().values().stream().map(Entry::info).toList();
            }

            @Override
            public Draft get(String id) {
                Entry entry = state.entries().get(id);
                return entry == null ? null : entry.info();
            }

            @Override
            public void add(Info skill, Map<String, Object> files, Origin origin) {
                put(skill, skill.content(), null, files, origin);
            }

            @Override
            public void addLazy(Info skill, Effect<String, Object> content, Map<String, Object> files, Origin origin) {
                put(skill, "", content, files, origin);
            }

            private void put(Info skill, String inline, Effect<String, Object> load, Map<String, Object> files,
                    Origin origin) {
                // Files are named by whoever adds the skill, so unsafe paths are dropped here.
                Map<String, Object> kept = new LinkedHashMap<>();
                List<Map.Entry<String, Object>> parsed = new ArrayList<>();
                if (files != null) {
                    for (Map.Entry<String, Object> file : files.entrySet()) {
                        String path = parseFilePath(file.getKey());
                        if (path != null && !path.equals(manifest)) parsed.add(Map.entry(path, file.getValue()));
                    }
                }
                parsed.sort(Comparator.comparing(Map.Entry::getKey, COLLATOR));
                for (Map.Entry<String, Object> file : parsed) kept.put(file.getKey(), file.getValue());
                // Upstream `entries.set`: re-adding an ID keeps its position (last write wins).
                state.entries().put(skill.id(), new Entry(new Draft(skill, inline), load, kept, origin));
            }

            @Override
            public void update(String id, Consumer<Draft> update) {
                Entry entry = state.entries().get(id);
                if (entry == null) return;
                update.accept(entry.info());
                entry.info().id = id;
            }

            @Override
            public void remove(String id) {
                state.entries().remove(id);
            }

            @Override
            public void resolve(Resolver resolver) {
                state.resolvers().add(resolver);
            }
        }
    }

    /** Converts a wildcard effect for {@code Eff.await}. */
    @SuppressWarnings("unchecked")
    private static Effect<Object, Object> castEffect(Effect<?, ?> effect) {
        return (Effect<Object, Object>) effect;
    }
}
