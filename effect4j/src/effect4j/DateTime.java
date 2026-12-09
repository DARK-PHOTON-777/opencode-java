package effect4j;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;

/// Effect `DateTime`: Utc (instant) or Zoned (instant + zone).
public sealed interface DateTime permits DateTime.Utc, DateTime.Zoned {

    long epochMillis();

    /// A time zone: fixed offset or named region.
    record TimeZone(ZoneId zone) {
        @Override
        public String toString() {
            return zone.getId();
        }
    }

    record Utc(long epochMillis) implements DateTime {}

    record Zoned(long epochMillis, TimeZone zone) implements DateTime {}

    /// Accepts DateTime, Number (epoch millis), String (ISO-8601), Date, Instant.
    static DateTime makeUnsafe(Object in) {
        if (in instanceof DateTime d) return d;
        if (in instanceof Number n) return new Utc(n.longValue());
        if (in instanceof Date d) return new Utc(d.getTime());
        if (in instanceof Instant i) return new Utc(i.toEpochMilli());
        if (in instanceof String s) return parse(s);
        throw new IllegalArgumentException("Invalid DateTime input: " + in);
    }

    private static DateTime parse(String s) {
        try {
            return new Utc(Instant.parse(s).toEpochMilli());
        } catch (RuntimeException e) {
            // fallthrough
        }
        try {
            return new Utc(java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli());
        } catch (RuntimeException e) {
            // fallthrough
        }
        try {
            return new Utc(java.time.LocalDateTime.parse(s).toInstant(ZoneOffset.UTC).toEpochMilli());
        } catch (RuntimeException e) {
            // fallthrough
        }
        try {
            return new Utc(java.time.LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid DateTime input: " + s);
        }
    }

    static Option<DateTime> make(Object in) {
        try {
            return Option.some(makeUnsafe(in));
        } catch (RuntimeException e) {
            return Option.none();
        }
    }

    static <E> Effect<Utc, E> now() {
        return ctx -> Exit.succeed(new Utc(Clock.nowMillis()));
    }

    static <E> Effect<Date, E> nowAsDate() {
        return ctx -> Exit.succeed(new Date(Clock.nowMillis()));
    }

    static long toEpochMillis(DateTime d) {
        return d.epochMillis();
    }

    static Date toDate(DateTime d) {
        return new Date(d.epochMillis());
    }

    static boolean isGreaterThan(DateTime a, DateTime b) {
        return a.epochMillis() > b.epochMillis();
    }

    static boolean isLessThan(DateTime a, DateTime b) {
        return a.epochMillis() < b.epochMillis();
    }

    /// UTC ISO-8601 with millis, e.g. 2020-01-02T03:04:05.006Z.
    static String formatIso(DateTime d) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
                .format(Instant.ofEpochMilli(d.epochMillis()).atZone(ZoneOffset.UTC));
    }

    /// ISO-8601 in the value's zone (UTC for Utc) with offset, e.g. 2020-01-02T05:04:05.006+02:00.
    static String formatIsoOffset(DateTime d) {
        ZoneId z = d instanceof Zoned zd ? zd.zone().zone() : ZoneOffset.UTC;
        ZonedDateTime zdt = Instant.ofEpochMilli(d.epochMillis()).atZone(z);
        String s = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSxxx").format(zdt);
        return s.endsWith("+00:00") ? s.substring(0, s.length() - 6) + "Z" : s;
    }

    // ---- zones
    static Option<TimeZone> zoneMakeNamed(String id) {
        try {
            return Option.some(new TimeZone(ZoneId.of(id)));
        } catch (RuntimeException e) {
            return Option.none();
        }
    }

    static TimeZone zoneMakeNamedUnsafe(String id) {
        return new TimeZone(ZoneId.of(id));
    }

    static TimeZone zoneMakeOffset(long offsetMillis) {
        return new TimeZone(ZoneOffset.ofTotalSeconds((int) (offsetMillis / 1000)));
    }

    static TimeZone zoneMakeLocal() {
        return new TimeZone(ZoneId.systemDefault());
    }

    static String zoneToString(TimeZone z) {
        return z.zone().getId();
    }

    static Zoned setZone(DateTime d, TimeZone zone) {
        return new Zoned(d.epochMillis(), zone);
    }

    static Zoned makeZoned(Object in, TimeZone zone) {
        return setZone(makeUnsafe(in), zone);
    }
}
