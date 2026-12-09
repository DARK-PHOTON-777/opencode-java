package effect4j.test;

import static effect4j.test.Expect.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import effect4j.Clock;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Exit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExpectTest {
    record P(String name, int age, Optional<String> nick) {}

    record Q(String name, int age) {}

    private static final ObjectMapper JSON = new ObjectMapper();

    private static String fails(Runnable r) {
        try {
            r.run();
        } catch (AssertionError e) {
            return e.getMessage();
        }
        throw new IllegalStateException("expected assertion to fail");
    }

    @Test
    @DisplayName("toBe compares numbers numerically, strings by value, objects by identity")
    void toBeBasics() {
        expect(1).toBe(1L);
        expect(1.0).toBe(1);
        expect("a" + "b").toBe("ab");
        Object o = new Object();
        expect(o).toBe(o);
        expect(o).not.toBe(new Object());
        String msg = fails(() -> expect(1).toBe(2));
        expect(msg).toContain("Expected: 2");
        expect(msg).toContain("Received: 1");
    }

    @Test
    @DisplayName("toEqual deep-compares maps, lists, records and ignores null entries")
    void toEqualDeep() {
        expect(Map.of("a", List.of(1, 2), "b", Map.of("c", "d"))).toEqual(Map.of("a", List.of(1L, 2L), "b", Map.of("c", "d")));
        expect(new P("x", 1, Optional.empty())).toEqual(Map.of("name", "x", "age", 1));
        expect(new P("x", 1, Optional.empty())).toEqual(new P("x", 1, Optional.empty()));
        expect(List.of(1, 2)).not.toEqual(List.of(2, 1));
        expect(Map.of("a", 1)).not.toEqual(Map.of("a", 2));
    }

    @Test
    @DisplayName("toStrictEqual checks record type and null entries")
    void toStrictEqual() {
        expect(new Q("x", 1)).toStrictEqual(new Q("x", 1));
        expect(new Q("x", 1)).not.toStrictEqual(Map.of("name", "x", "age", 1));
        expect(new P("x", 1, Optional.empty())).not.toStrictEqual(new P("x", 1, Optional.of("n")));
    }

    @Test
    @DisplayName("toEqual failure message contains a diff")
    void diffMessage() {
        String m = fails(() -> expect(Map.of("a", 1, "b", 2)).toEqual(Map.of("a", 1, "b", 3)));
        expect(m).toContain("- Expected");
        expect(m).toContain("+ Received");
        expect(m).toContain("-   \"b\": 3");
        expect(m).toContain("+   \"b\": 2");
        expect(m).toStartWith("expect(received).toEqual(expected)");
    }

    @Test
    @DisplayName("toMatchObject matches subsets recursively, lists elementwise")
    void toMatchObject() {
        var v = Map.of("a", 1, "b", Map.of("c", 2, "d", 3), "l", List.of(Map.of("x", 1, "y", 2)));
        expect(v).toMatchObject(Map.of("b", Map.of("c", 2)));
        expect(v).toMatchObject(Map.of("l", List.of(Map.of("x", 1))));
        expect(v).not.toMatchObject(Map.of("b", Map.of("c", 9)));
        expect(v).not.toMatchObject(Map.of("zz", 1));
        expect(new P("n", 3, Optional.empty())).toMatchObject(Map.of("age", 3));
    }

    @Test
    @DisplayName("asymmetric matchers: any, anything, objectContaining, arrayContaining, stringContaining, stringMatching, closeTo")
    void asymmetric() {
        expect(Map.of("id", "x1", "n", 5, "t", List.of(1, 2, 3), "s", "hello world")).toEqual(Map.of(
                "id", any(String.class), "n", any(Number.class), "t", arrayContaining(2, 3),
                "s", stringMatching("^hello")));
        expect(Map.of("a", 1, "b", 2)).toEqual(objectContaining(Map.of("a", 1)));
        expect(List.of(Map.of("a", 1, "b", 2))).toEqual(List.of(objectContaining(Map.of("b", 2))));
        expect("abc").toEqual(stringContaining("bc"));
        expect("abc").toEqual(Expect.not.stringContaining("zz"));
        expect(0.30000000000000004).toEqual(closeTo(0.3, 5));
        expect(new Q("a", 1)).toEqual(any(Q.class));
        expect(null).not.toEqual(anything());
    }

    @Test
    @DisplayName("nullish and boolean matchers")
    void nullish() {
        expect(null).toBeUndefined();
        expect(Optional.empty()).toBeUndefined();
        expect(null).toBeNull();
        expect("x").toBeDefined();
        expect("x").toBeTruthy();
        expect(0).toBeFalsy();
        expect("").toBeFalsy();
        expect(true).toBeTrue();
        expect(false).toBeFalse();
        expect(Double.NaN).toBeNaN();
        expect("x").not.toBeUndefined();
    }

    @Test
    @DisplayName("numeric comparisons and toBeCloseTo")
    void numeric() {
        expect(5).toBeGreaterThan(4);
        expect(5).toBeGreaterThanOrEqual(5);
        expect(5L).toBeLessThan(5.5);
        expect(5).toBeLessThanOrEqual(5);
        expect(0.1 + 0.2).toBeCloseTo(0.3);
        expect(0.1 + 0.2).toBeCloseTo(0.3, 10 - 1);
        expect(1.0).not.toBeCloseTo(1.1, 3);
        fails(() -> expect(1).toBeGreaterThan(1));
    }

    @Test
    @DisplayName("string matchers: toMatch, toStartWith, toEndWith, toContain")
    void strings() {
        expect("hello world").toMatch("wor.d");
        expect("hello world").toMatch(Pattern.compile("^hello"));
        expect("hello").not.toMatch("xyz");
        expect("hello").toStartWith("he");
        expect("hello").toEndWith("llo");
        expect("hello").toContain("ell");
        expect("hello").not.toContain("z");
    }

    @Test
    @DisplayName("collection matchers: toHaveLength, toContain, toContainEqual")
    void collections() {
        expect(List.of(1, 2, 3)).toHaveLength(3);
        expect("abcd").toHaveLength(4);
        expect(new int[] {1, 2}).toHaveLength(2);
        expect(Map.of("a", 1)).toHaveLength(1);
        expect(List.of(1, 2, 3)).toContain(2);
        expect(List.of("a", "b")).not.toContain("c");
        expect(List.of(Map.of("a", 1), Map.of("a", 2))).toContainEqual(Map.of("a", 2));
        expect(List.of()).toBeEmpty();
        fails(() -> expect(List.of(1)).toHaveLength(2));
    }

    @Test
    @DisplayName("toHaveProperty resolves dotted paths over maps, records, lists and JSON")
    void hasProperty() throws Exception {
        var v = Map.of("a", Map.of("b", List.of(10, 20)), "n", "x");
        expect(v).toHaveProperty("a.b.1", 20);
        expect(v).toHaveProperty("n");
        expect(v).not.toHaveProperty("zzz");
        expect(v).not.toHaveProperty("a.q");
        expect(new Q("a", 1)).toHaveProperty("age", 1);
        expect(JSON.readTree("{\"x\":{\"y\":[1,{\"z\":true}]}}")).toHaveProperty("x.y.1.z", true);
        expect(new P("x", 1, Optional.empty())).not.toHaveProperty("nick");
    }

    @Test
    @DisplayName("JsonNode participates in deep equality")
    void jsonNodes() throws Exception {
        expect(JSON.readTree("{\"a\":[1,2],\"b\":{\"c\":\"d\"}}")).toEqual(Map.of("a", List.of(1, 2), "b", Map.of("c", "d")));
        expect(JSON.readTree("[1,2]")).toHaveLength(2);
        expect(JSON.readTree("{\"a\":1,\"b\":null}")).toEqual(JSON.readTree("{\"a\":1}"));
        expect(JSON.readTree("{\"a\":1,\"b\":2}")).toMatchObject(Map.of("b", 2));
    }

    @Test
    @DisplayName("toBeInstanceOf and toBeFunction")
    void instances() {
        expect("s").toBeInstanceOf(String.class);
        expect(1).toBeInstanceOf(Number.class);
        expect(new Q("a", 1)).toBeInstanceOf(Q.class);
        expect("s").not.toBeInstanceOf(Number.class);
        expect((Runnable) () -> {}).toBeFunction();
        expect(Mock.fn()).toBeFunction();
    }

    @Test
    @DisplayName("toThrow variants")
    void throwing() {
        expect(() -> {
            throw new IllegalStateException("boom happened");
        }).toThrow();
        expect(() -> {
            throw new IllegalStateException("boom happened");
        }).toThrow("boom");
        expect(() -> {
            throw new IllegalStateException("boom happened");
        }).toThrow(Pattern.compile("^boom"));
        expect(() -> {
            throw new IllegalStateException("boom happened");
        }).toThrow(IllegalStateException.class);
        expect(() -> {}).not.toThrow();
        expect(() -> {
            throw new RuntimeException("a");
        }).not.toThrow("zzz");
        fails(() -> expect(() -> {}).toThrow());
    }

    @Test
    @DisplayName("resolves and rejects over effects and futures")
    void resolvesRejects() {
        expect(Effect.succeed(5)).resolves().toBe(5);
        expect(Effect.<Integer, String>fail("bad")).rejects().toBe("bad");
        expect(Effect.<Integer, Map<String, Object>>fail(Map.of("_tag", "NotFound", "id", 1))).rejects().toMatchObject(Map.of("_tag", "NotFound"));
        expect(java.util.concurrent.CompletableFuture.failedFuture(new RuntimeException("x"))).rejects().toThrow("x");
        expect(fails(() -> expect(Effect.succeed(1)).rejects())).toContain("Expected promise to reject");
        expect(fails(() -> expect(Effect.fail("E1")).resolves())).toContain("rejected with: \"E1\"");
    }

    @Test
    @DisplayName("T.run returns value, throws typed failure, rethrows defects")
    void tRun() {
        expect(T.run(Effect.succeed("v"))).toBe("v");
        T.EffectFailure f = null;
        try {
            T.run(Effect.fail("typed"));
        } catch (T.EffectFailure e) {
            f = e;
        }
        expect(f).toBeDefined();
        expect(f.error()).toBe("typed");
        expect(() -> T.run(Effect.die(new IllegalArgumentException("defect")))).toThrow(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("T.exit captures failures without throwing")
    void tExit() {
        Exit<Integer, String> ex = T.exit(Effect.fail("e"));
        expect(ex).toBeInstanceOf(Exit.Failure.class);
        expect(T.<Integer, String>exit(Effect.succeed(1)).isSuccess()).toBeTrue();
        expect(T.fail(Effect.<Integer, String>fail("only"))).toBe("only");
    }

    @Test
    @DisplayName("T.live runs a direct-style body with Eff.await")
    void tLive() {
        int r = T.live(() -> {
            int a = Eff.await(Effect.<Integer, String>succeed(2));
            int b = Eff.await(Effect.<Integer, String>succeed(3));
            return a * b;
        });
        expect(r).toBe(6);
        expect(() -> T.live(() -> Eff.await(Effect.<Integer, String>fail("nope")))).toThrow();
    }

    @Test
    @DisplayName("Tmp.dir is created and removed at the end of T.scoped")
    void tmpDir() {
        Path[] seen = new Path[1];
        T.scoped(() -> {
            Tmp.Dir d = Tmp.dir();
            seen[0] = d.path;
            d.write("a/b.txt", "hi");
            expect(Files.exists(d.path.resolve("a/b.txt"))).toBeTrue();
            expect(d.read("a/b.txt")).toBe("hi");
            return null;
        });
        expect(Files.exists(seen[0])).toBeFalse();
        try (Tmp.Dir d = Tmp.dir()) {
            seen[0] = d.path();
        }
        expect(Files.exists(seen[0])).toBeFalse();
    }

    @Test
    @DisplayName("Mock.fn records calls and supports return values and implementations")
    void mocks() {
        Mock m = Mock.fn();
        expect(m.call("a", 1)).toBeUndefined();
        m.mockReturnValue(7);
        expect(m.call("b")).toBe(7);
        m.mockReturnValueOnce(1).mockReturnValueOnce(2);
        expect(m.call()).toBe(1);
        expect(m.call()).toBe(2);
        expect(m.call()).toBe(7);
        m.mockImplementation(args -> args.length);
        expect(m.call("x", "y")).toBe(2);
        expect(m).toHaveBeenCalled();
        expect(m).toHaveBeenCalledTimes(6);
        expect(m).toHaveBeenCalledWith("a", 1);
        expect(m).toHaveBeenCalledWith("b");
        expect(m).not.toHaveBeenCalledWith("zzz");
        expect(m).toHaveBeenLastCalledWith("x", "y");
        expect(m).toHaveBeenNthCalledWith(1, "a", 1);
        m.mockClear();
        expect(m).not.toHaveBeenCalled();
        expect(fails(() -> expect(m).toHaveBeenCalledTimes(1))).toContain("Received number of calls: 0");
    }

    @Test
    @DisplayName("FakeClock drives effect4j.Clock")
    void fakeClock() {
        try (FakeClock c = FakeClock.install(1000)) {
            expect(Clock.nowMillis()).toBe(1000);
            c.adjust(Duration.ofSeconds(2));
            expect(Clock.nowMillis()).toBe(3000);
            expect(T.run(Clock.<String>currentTimeMillis())).toBe(3000L);
        }
        expect(Clock.nowMillis()).toBeGreaterThan(1_000_000_000L);
    }

    @Test
    @DisplayName("Optional and Option unwrap for equality")
    void optionals() {
        expect(Optional.of(3)).toEqual(3);
        expect(effect4j.Option.some("a")).toEqual("a");
        expect(effect4j.Option.none()).toBeUndefined();
        expect(Map.of("a", Optional.of(1))).toEqual(Map.of("a", 1));
    }

    @Test
    @DisplayName("not.toBe failure message says Expected: not")
    void negatedMessage() {
        String m = fails(() -> expect(1).not.toBe(1));
        expect(m).toStartWith("expect(received).not.toBe(1)");
        expect(m).toContain("Expected: not 1");
    }

    @Test
    @DisplayName("nested failure message prints record class names and undefined for nulls")
    void prettyRecords() {
        String m = fails(() -> expect(new Q("a", 1)).toStrictEqual(new Q("a", 2)));
        expect(m).toContain("Q {");
        expect(m).toContain("-   \"age\": 2");
        expect(m).toContain("+   \"age\": 1");
    }
}
