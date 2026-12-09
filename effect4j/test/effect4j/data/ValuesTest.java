package effect4j.data;

import static org.assertj.core.api.Assertions.*;

import effect4j.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ValuesTest {

    // ---- Duration
    @Test
    void durationConstructorsAndConversions() {
        assertThat(Duration.toMillis(Duration.seconds(2))).isEqualTo(2000);
        assertThat(Duration.toMillis(Duration.minutes(1))).isEqualTo(60_000);
        assertThat(Duration.toMillis(Duration.hours(1))).isEqualTo(3_600_000);
        assertThat(Duration.toMillis(Duration.days(1))).isEqualTo(86_400_000);
        assertThat(Duration.toSeconds(Duration.millis(1500))).isEqualTo(1.5);
        assertThat(Duration.toMinutes(Duration.seconds(90))).isEqualTo(1.5);
    }

    @Test
    void durationInfinityAndZero() {
        assertThat(Duration.isFinite(Duration.infinity)).isFalse();
        assertThat(Duration.isFinite(Duration.zero)).isTrue();
        assertThat(Duration.toMillis(Duration.zero)).isZero();
        assertThat(Duration.isLessThan(Duration.days(9999), Duration.infinity)).isTrue();
    }

    @Test
    void durationArithmetic() {
        assertThat(Duration.min(Duration.seconds(1), Duration.seconds(2))).isEqualTo(Duration.seconds(1));
        assertThat(Duration.max(Duration.seconds(1), Duration.seconds(2))).isEqualTo(Duration.seconds(2));
        assertThat(Duration.sum(Duration.seconds(1), Duration.millis(500))).isEqualTo(Duration.millis(1500));
        assertThat(Duration.times(Duration.seconds(2), 3)).isEqualTo(Duration.seconds(6));
        assertThat(Duration.isGreaterThanOrEqualTo(Duration.seconds(1), Duration.millis(1000))).isTrue();
    }

    @Test
    void durationFromInputUnsafe() {
        assertThat(Duration.fromInputUnsafe(250)).isEqualTo(Duration.millis(250));
        assertThat(Duration.fromInputUnsafe("5 seconds")).isEqualTo(Duration.seconds(5));
        assertThat(Duration.fromInputUnsafe("10 millis")).isEqualTo(Duration.millis(10));
        assertThat(Duration.fromInputUnsafe(Duration.hours(2))).isEqualTo(Duration.hours(2));
        assertThat(Duration.fromInputUnsafe(java.time.Duration.ofSeconds(3))).isEqualTo(Duration.seconds(3));
        assertThatThrownBy(() -> Duration.fromInputUnsafe("soon")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void durationFormat() {
        assertThat(Duration.format(Duration.zero)).isEqualTo("0");
        assertThat(Duration.format(Duration.infinity)).isEqualTo("Infinity");
        assertThat(Duration.format(Duration.millis(90_061_005L))).isEqualTo("1d 1h 1m 1s 5ms");
    }

    // ---- DateTime
    @Test
    void dateTimeMakeUnsafeVariants() {
        assertThat(DateTime.toEpochMillis(DateTime.makeUnsafe(1000L))).isEqualTo(1000);
        assertThat(DateTime.toEpochMillis(DateTime.makeUnsafe("1970-01-01T00:00:01.500Z"))).isEqualTo(1500);
        assertThat(DateTime.toEpochMillis(DateTime.makeUnsafe(new Date(42)))).isEqualTo(42);
        assertThat(DateTime.make("garbage")).isEqualTo(Option.none());
    }

    @Test
    void dateTimeFormatIso() {
        assertThat(DateTime.formatIso(DateTime.makeUnsafe(0L))).isEqualTo("1970-01-01T00:00:00.000Z");
    }

    @Test
    void dateTimeZones() {
        DateTime.TimeZone tz = DateTime.zoneMakeNamed("Europe/Paris").getOrNull();
        assertThat(DateTime.zoneToString(tz)).isEqualTo("Europe/Paris");
        assertThat(DateTime.zoneMakeNamed("Not/AZone")).isEqualTo(Option.none());
        DateTime z = DateTime.makeZoned(0L, DateTime.zoneMakeOffset(2 * 3600_000L));
        assertThat(DateTime.formatIsoOffset(z)).isEqualTo("1970-01-01T02:00:00.000+02:00");
        assertThat(DateTime.formatIsoOffset(DateTime.makeUnsafe(0L))).isEqualTo("1970-01-01T00:00:00.000Z");
    }

    @Test
    void dateTimeNowFollowsClockOverride() {
        Clock.set(() -> 12345L);
        try {
            assertThat(DateTime.toEpochMillis(Effect.runSync(DateTime.<Object>now()))).isEqualTo(12345);
            assertThat(Effect.runSync(DateTime.<Object>nowAsDate()).getTime()).isEqualTo(12345);
            assertThat(Effect.runSync(Clock.<Object>currentTimeMillis())).isEqualTo(12345L);
        } finally {
            Clock.reset();
        }
        assertThat(Clock.nowMillis()).isGreaterThan(12345L);
    }

    @Test
    void dateTimeComparison() {
        assertThat(DateTime.isGreaterThan(DateTime.makeUnsafe(2L), DateTime.makeUnsafe(1L))).isTrue();
    }

    // ---- Redacted
    @Test
    void redactedHidesValueInToString() {
        Redacted<String> r = Redacted.make("hunter2");
        assertThat(r.toString()).doesNotContain("hunter2").isEqualTo("<redacted>");
        assertThat(Redacted.value(r)).isEqualTo("hunter2");
        assertThat(Redacted.isRedacted(r)).isTrue();
        assertThat(Redacted.isRedacted("hunter2")).isFalse();
        assertThat(Redacted.make("k", "api-key").toString()).isEqualTo("<redacted:api-key>");
    }

    @Test
    void redactedEqualsByValue() {
        assertThat(Redacted.make("a")).isEqualTo(Redacted.make("a")).isNotEqualTo(Redacted.make("b"));
    }

    // ---- Data
    sealed interface Shape extends Data.TaggedEnum {}
    record Circle(double r) implements Shape { public String _tag() { return "Circle"; } }
    record Square(double s) implements Shape { public String _tag() { return "Square"; } }

    @Test
    void taggedEnumIsAndMatch() {
        Data.TaggedEnumOps<Shape> ops = Data.taggedEnum();
        Shape c = new Circle(2);
        assertThat(ops.$is("Circle").test(c)).isTrue();
        assertThat(ops.$is("Square").test(c)).isFalse();
        String s = ops.<String>$match(c, Map.of("Circle", x -> "c", "Square", x -> "s"));
        assertThat(s).isEqualTo("c");
        assertThatThrownBy(() -> ops.$match(c, Map.<String, java.util.function.Function<Shape, String>>of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static final class NotFound extends Data.TaggedError {
        NotFound(String m) { super("NotFound", m); }
    }

    @Test
    void taggedErrorWorksWithCatchTag() {
        Effect<String, Tagged> e = Effect.<String, Tagged>fail(new NotFound("nope"))
                .catchTag("NotFound", err -> Effect.succeed("recovered"));
        assertThat(Effect.runSync(e)).isEqualTo("recovered");
        assertThat(new NotFound("x")._tag()).isEqualTo("NotFound");
        assertThat(new NotFound("x").getMessage()).isEqualTo("x");
    }

    // ---- Equal / Hash
    @Test
    void equalStructural() {
        assertThat(Equal.equals(List.of(1, List.of(2)), new ArrayList<>(List.of(1, List.of(2))))).isTrue();
        assertThat(Equal.equals(new int[] {1, 2}, new int[] {1, 2})).isTrue();
        assertThat(Equal.equals(Map.of("a", new int[] {1}), Map.of("a", new int[] {1}))).isTrue();
        assertThat(Equal.equals(1, 1.0)).isTrue();
        assertThat(Equal.equals(null, null)).isTrue();
        assertThat(Equal.equals("a", null)).isFalse();
        assertThat(Equal.equals(List.of(1), List.of(2))).isFalse();
    }

    @Test
    void hashConsistentWithEqual() {
        assertThat(Hash.hash(List.of(1, 2, 3))).isEqualTo(Hash.hash(new ArrayList<>(List.of(1, 2, 3))));
        assertThat(Hash.hash(Map.of("a", 1, "b", 2))).isEqualTo(Hash.hash(new LinkedHashMap<>(Map.of("b", 2, "a", 1))));
        assertThat(Hash.string("abc")).isEqualTo(Hash.string("abc")).isNotEqualTo(Hash.string("abd"));
        assertThat(Hash.hash(new int[] {1, 2})).isEqualTo(Hash.hash(new int[] {1, 2}));
        assertThat(Hash.hash(null)).isZero();
    }

    // ---- Predicate
    record Tg(String _tag, int x) implements Tagged {}

    @Test
    void predicates() {
        assertThat(Predicate.isUndefined(null)).isTrue();
        assertThat(Predicate.isNotNullish("a")).isTrue();
        assertThat(Predicate.isObject("s")).isFalse();
        assertThat(Predicate.isObject(Map.of())).isTrue();
        assertThat(Predicate.hasProperty(Map.of("k", 1), "k")).isTrue();
        assertThat(Predicate.hasProperty(new Tg("T", 1), "x")).isTrue();
        assertThat(Predicate.hasProperty(new Tg("T", 1), "y")).isFalse();
        assertThat(Predicate.isTagged(new Tg("T", 1), "T")).isTrue();
        assertThat(Predicate.isTagged(Map.of("_tag", "U"), "T")).isFalse();
    }

    // ---- EArray / ERecord
    @Test
    void arrayHelpers() {
        assertThat(EArray.dedupe(List.of(1, 2, 1, 3, 2))).containsExactly(1, 2, 3);
        assertThat(EArray.dedupeWith(List.of("a", "A", "b"), String::equalsIgnoreCase)).containsExactly("a", "b");
        assertThat(EArray.takeWhile(List.of(1, 2, 5, 1), x -> x < 3)).containsExactly(1, 2);
        assertThat(EArray.filterMap(List.of(1, 2, 3), x -> x % 2 == 1 ? Option.some(x * 10) : Option.none())).containsExactly(10, 30);
        assertThat(EArray.isReadonlyArrayNonEmpty(List.of())).isFalse();
        assertThat(EArray.fromIterable(new LinkedHashSet<>(List.of(1, 2)))).containsExactly(1, 2);
    }

    @Test
    void recordHelpers() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", 2);
        assertThat(ERecord.map(m, (Integer v) -> v * 2)).containsExactly(Map.entry("a", 2), Map.entry("b", 4));
        assertThat(ERecord.map(m, (Integer v, String k) -> k + v)).containsEntry("b", "b2");
        assertThat(ERecord.keys(m)).containsExactly("a", "b");
    }

    // ---- Option gaps
    @Test
    void optionModuleFunctions() {
        assertThat(Option.getOrUndefined(Option.some(1))).isEqualTo(1);
        assertThat(Option.<Integer>getOrUndefined(Option.none())).isNull();
        assertThat(Option.fromNullishOr(null)).isEqualTo(Option.none());
        assertThat(Option.fromNullishOr(3)).isEqualTo(Option.some(3));
        assertThat(Option.getOrThrow(Option.some("v"))).isEqualTo("v");
        assertThatThrownBy(() -> Option.getOrThrow(Option.none())).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> Option.getOrThrowWith(Option.none(), () -> new IllegalStateException("x")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(Option.exists(Option.some(2), x -> x > 1)).isTrue();
        assertThat(Option.filter(Option.some(2), x -> x > 5)).isEqualTo(Option.none());
        assertThat(Option.match(Option.<Integer>none(), () -> "n", x -> "s" + x)).isEqualTo("n");
        assertThat(Option.toArray(Option.some(1))).containsExactly(1);
    }

    @Test
    void optionLiftThrowableAndAll() {
        var parse = Option.<String, Integer>liftThrowable(Integer::parseInt);
        assertThat(parse.apply("12")).isEqualTo(Option.some(12));
        assertThat(parse.apply("zz")).isEqualTo(Option.none());
        assertThat(Option.all(List.of(Option.some(1), Option.some(2)))).isEqualTo(Option.some(List.of(1, 2)));
        assertThat(Option.all(List.of(Option.some(1), Option.<Integer>none()))).isEqualTo(Option.none());
    }
}
