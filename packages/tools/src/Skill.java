package opencode.tools;

import effect4j.Tagged;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;

/** Reduced port of skill.ts / schema skill.ts: skill info, skill:// addresses and an in-memory registry. */
public final class Skill {
    public static final String MANIFEST = "SKILL.md";
    /** Upstream name: {@code manifest}. */
    public static final String manifest = MANIFEST;
    private static final String SCHEME = "skill://";
    private static final Pattern URL_SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:.*");

    private Skill() {}

    public record Info(String id, String name, String description, String path, String content) {}

    /** A parsed skill:// address. {@code file} is null for the skill's folder; {@code uri} is canonical. */
    public record Address(String id, String file, String uri) {}

    public record NotFoundError(String skill) implements Tagged {
        @Override
        public String _tag() {
            return "Skill.NotFoundError";
        }
    }

    public record FileNotFoundError(String skill, String file) implements Tagged {
        @Override
        public String _tag() {
            return "Skill.FileNotFoundError";
        }
    }

    public static String uri(String id, String file) {
        return file == null || file.isEmpty() ? SCHEME + id : SCHEME + id + "/" + file;
    }

    public static String uri(String id) {
        return uri(id, null);
    }

    public static boolean isUri(String value) {
        return value.startsWith(SCHEME);
    }

    static boolean isSafeSegment(String v) {
        return !v.isEmpty() && !v.equals(".") && !v.equals("..") && v.indexOf('/') < 0 && v.indexOf('\\') < 0
                && v.indexOf('\0') < 0;
    }

    static boolean isSafeRelativePath(String v) {
        if (v.isEmpty() || v.indexOf('\\') >= 0 || v.indexOf('\0') >= 0 || v.indexOf('?') >= 0 || v.indexOf('#') >= 0)
            return false;
        if (URL_SCHEME.matcher(v).matches() || v.startsWith("/")) return false;
        for (String seg : v.split("/", -1)) {
            String decoded;
            try {
                decoded = URLDecoder.decode(seg.replace("+", "%2B"), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return false;
            }
            if (!isSafeSegment(decoded)) return false;
        }
        return true;
    }

    /** A safe relative path inside a skill's folder, or empty. */
    public static Optional<String> parseFilePath(String value) {
        return isSafeRelativePath(value) ? Optional.of(value) : Optional.empty();
    }

    public static Optional<Address> parseAddress(String value) {
        if (!isUri(value)) return Optional.empty();
        String trimmed = value.substring(SCHEME.length()).replaceAll("/+$", "");
        int slash = trimmed.indexOf('/');
        String id = slash == -1 ? trimmed : trimmed.substring(0, slash);
        if (!isSafeSegment(id)) return Optional.empty();
        if (slash == -1) return Optional.of(new Address(id, null, uri(id)));
        String file = trimmed.substring(slash + 1);
        if (!isSafeRelativePath(file)) return Optional.empty();
        return Optional.of(new Address(id, file, uri(id, file)));
    }

    /** Thread-safe in-memory registry, insertion ordered by registration. */
    public static final class Registry {
        private final ConcurrentMap<String, Info> skills = new ConcurrentHashMap<>();
        private final List<String> order = new ArrayList<>();

        public synchronized void register(Info info) {
            if (skills.put(info.id(), info) == null) order.add(info.id());
        }

        public Optional<Info> get(String id) {
            return Optional.ofNullable(skills.get(id));
        }

        public synchronized List<Info> list() {
            return order.stream().map(skills::get).toList();
        }
    }
}
