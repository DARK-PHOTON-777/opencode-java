package opencode.core.util;

import effect4j.Tagged;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Port of util/error-summary.ts (namespace {@code ErrorSummary}).
 *
 * <p>Accepts Throwables (type = {@code _tag} if Tagged, else the simple class name; {@code code}/{@code errno} come
 * from public {@code code()}/{@code getCode()}/{@code errno()}/{@code getErrno()} accessors when present; cause =
 * {@code getCause()}) or Maps with the optional keys name/_tag/message/code/errno/cause.
 */
public final class ErrorSummary {
    private ErrorSummary() {}

    /** One entry; {@code message}, {@code code} (String or Number) and {@code errno} are null when absent. */
    public record Entry(String type, String message, Object code, Number errno) {}

    private static final int MAX = 8;

    public static List<Entry> from(Object error) {
        List<Entry> errors = new ArrayList<>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        while (truthy(error) && !seen.contains(error) && errors.size() < MAX) {
            seen.add(error);
            Decoded d = decode(error);
            if (d == null) break;
            String type;
            if (d.tag != null) type = d.tag;
            else if (error instanceof Throwable t) type = t.getClass().getSimpleName();
            else type = d.name != null ? d.name : "unknown";
            errors.add(new Entry(type, d.message == null || d.message.isEmpty() ? null : d.message, d.code, d.errno));
            error = error instanceof Throwable t ? t.getCause() : d.cause;
        }
        return errors;
    }

    private static boolean truthy(Object o) {
        if (o == null) return false;
        if (o instanceof String s) return !s.isEmpty();
        if (o instanceof Boolean b) return b;
        if (o instanceof Number n) return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        return true;
    }

    private record Decoded(String name, String tag, String message, Object code, Number errno, Object cause) {}

    private static Decoded decode(Object error) {
        Object name;
        Object tag;
        Object message;
        Object code;
        Object errno;
        Object cause;
        if (error instanceof Map<?, ?> m) {
            name = m.get("name");
            tag = m.get("_tag");
            message = m.get("message");
            code = m.get("code");
            errno = m.get("errno");
            cause = m.get("cause");
        } else if (error instanceof Throwable t) {
            name = t.getClass().getSimpleName();
            tag = error instanceof Tagged tg ? tg._tag() : null;
            message = t.getMessage();
            code = accessor(t, "code", "getCode");
            errno = accessor(t, "errno", "getErrno");
            cause = t.getCause();
        } else {
            return null;
        }
        if (!(name == null || name instanceof String)) return null;
        if (!(tag == null || tag instanceof String)) return null;
        if (!(message == null || message instanceof String)) return null;
        if (!(code == null || code instanceof String || code instanceof Number)) return null;
        if (!(errno == null || errno instanceof Number)) return null;
        return new Decoded((String) name, (String) tag, (String) message, code, (Number) errno, cause);
    }

    private static Object accessor(Object target, String... names) {
        for (String n : names) {
            try {
                Method m = target.getClass().getMethod(n);
                if (m.getParameterCount() == 0) return m.invoke(target);
            } catch (ReflectiveOperationException e) {
                // try next accessor
            }
        }
        return null;
    }
}
