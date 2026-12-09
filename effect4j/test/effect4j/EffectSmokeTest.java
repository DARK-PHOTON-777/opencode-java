package effect4j;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class EffectSmokeTest {

    record Boom(String msg) implements Tagged {
        public String _tag() {
            return "Boom";
        }
    }

    @Test
    void genAwaitComposes() {
        Effect<Integer, Tagged> e = Eff.<Integer, Tagged>gen(() -> {
            int a = Eff.await(Effect.<Integer, Tagged>succeed(2));
            int b = Eff.await(Effect.<Integer, Tagged>succeed(3));
            return a + b;
        });
        assertThat(Effect.runSync(e)).isEqualTo(5);
    }

    @Test
    void mapAndFlatMap() {
        // Pin the result type to a typed local so AssertJ's assertThat overloads
        // aren't ambiguous over an unconstrained inference variable.
        Effect<Integer, Tagged> mapped = Effect.<Integer, Tagged>succeed(2).map(x -> x + 1);
        assertThat(Effect.runSync(mapped)).isEqualTo(3);

        Effect<Integer, Tagged> chained =
                Effect.<Integer, Tagged>succeed(3).flatMap(x -> Effect.<Integer, Tagged>succeed(x * 10));
        assertThat(Effect.runSync(chained)).isEqualTo(30);
    }

    @Test
    void failIsCaughtByTag() {
        Effect<Integer, Tagged> caught =
                Effect.<Integer, Tagged>fail(new Boom("bad"))
                        .catchTag("Boom", err -> Effect.<Integer, Tagged>succeed(42));
        assertThat(Effect.runSync(caught)).isEqualTo(42);

        Effect<Integer, Tagged> notCaught =
                Effect.<Integer, Tagged>fail(new Boom("bad"))
                        .catchTag("Other", err -> Effect.<Integer, Tagged>succeed(1));
        Exit<Integer, Tagged> exit = Effect.runExit(notCaught);
        if (exit instanceof Exit.Failure<Integer, Tagged> f) {
            assertThat(f.error()).isInstanceOf(Boom.class);
        } else {
            fail("expected Failure but got " + exit);
        }
    }

    @Test
    void forEachParPreservesOrder() {
        Effect<List<Integer>, Tagged> e =
                Effect.<Integer, Integer, Tagged>forEachPar(
                        List.of(1, 2, 3, 4, 5), i -> Effect.<Integer, Tagged>succeed(i * i));
        assertThat(Effect.runSync(e)).isEqualTo(List.of(1, 4, 9, 16, 25));
    }

    @Test
    void contextAddAndGet() {
        var tag = Context.Tag.of("greeting", String.class);
        var ctx = Context.empty().add(tag, "hi");
        assertThat(ctx.get(tag)).isEqualTo("hi");
    }
}
