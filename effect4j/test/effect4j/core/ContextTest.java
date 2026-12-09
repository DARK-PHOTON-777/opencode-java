package effect4j.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import effect4j.Context;
import effect4j.Effect;
import effect4j.Option;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ContextTest {
    static final Context.Service<String> NAME = Context.Service.of("test/Name", String.class);
    static final Context.Service<Integer> AGE = Context.Service.of("test/Age", Integer.class);
    static final Context.Service<Boolean> FLAG = Context.Service.of("test/Flag", Boolean.class);

    @Test
    void addAndGet() {
        Context c = Context.empty().add(NAME, "ada").add(AGE, 36);
        assertThat(c.get(NAME)).isEqualTo("ada");
        assertThat(c.get(AGE)).isEqualTo(36);
        assertThat(c.has(NAME)).isTrue();
    }

    @Test
    void makeBuildsSingleton() {
        assertThat(Context.make(NAME, "x").get(NAME)).isEqualTo("x");
    }

    @Test
    void getMissingThrows() {
        assertThatThrownBy(() -> Context.empty().get(NAME)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void getOptionAbsentIsNullAndOptionalIsNone() {
        Context c = Context.make(NAME, "x");
        assertThat(c.getOption(AGE)).isNull();
        assertThat(c.getOption(NAME)).isEqualTo("x");
        assertThat(c.getOptional(AGE).isNone()).isTrue();
        assertThat(c.getOptional(NAME)).isEqualTo(Option.some("x"));
    }

    @Test
    void addIsImmutable() {
        Context a = Context.make(NAME, "a");
        Context b = a.add(NAME, "b");
        assertThat(a.get(NAME)).isEqualTo("a");
        assertThat(b.get(NAME)).isEqualTo("b");
    }

    @Test
    void mergeRightWins() {
        Context l = Context.make(NAME, "left").add(AGE, 1);
        Context r = Context.make(NAME, "right").add(FLAG, true);
        Context m = l.merge(r);
        assertThat(m.get(NAME)).isEqualTo("right");
        assertThat(m.get(AGE)).isEqualTo(1);
        assertThat(m.get(FLAG)).isTrue();
        assertThat(Context.merge(l, r).get(NAME)).isEqualTo("right");
    }

    @Test
    void pickAndOmit() {
        Context c = Context.make(NAME, "n").add(AGE, 2).add(FLAG, false);
        Context p = c.pick(NAME, AGE);
        assertThat(p.has(NAME)).isTrue();
        assertThat(p.has(FLAG)).isFalse();
        Context o = c.omit(NAME);
        assertThat(o.has(NAME)).isFalse();
        assertThat(o.has(AGE)).isTrue();
        assertThat(o.size()).isEqualTo(2);
    }

    @Test
    void referenceFallsBackToDefaultLazilyOnce() {
        AtomicInteger calls = new AtomicInteger();
        Context.Reference<Integer> ref = Context.Reference.of("test/Ref", Integer.class, () -> {
            calls.incrementAndGet();
            return 42;
        });
        assertThat(calls.get()).isZero();
        assertThat(Context.empty().get(ref)).isEqualTo(42);
        assertThat(Context.empty().getOption(ref)).isEqualTo(42);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(Context.make(ref, 7).get(ref)).isEqualTo(7);
    }

    @Test
    void serviceLookupThroughEffect() {
        Effect<String, String> eff = Effect.<String, String>service(NAME).map(String::toUpperCase);
        assertThat(Effect.runSync(Effect.provideService(eff, NAME, "bob"))).isEqualTo("BOB");
    }

    @Test
    void missingServiceDiesInEffect() {
        var ex = Effect.runExit(Effect.<String, String>service(NAME));
        assertThat(ex.cause().hasDies()).isTrue();
    }

    @Test
    void serviceOptionReflectsPresence() {
        Effect<Option<String>, String> eff = Effect.serviceOption(NAME);
        assertThat(Effect.runSync(eff).isNone()).isTrue();
        assertThat(Effect.runSync(Effect.provideService(eff, NAME, "z"))).isEqualTo(Option.some("z"));
    }

    @Test
    void serviceIdentityIsById() {
        Context.Service<String> same = Context.Service.of("test/Name", String.class);
        assertThat(Context.make(NAME, "v").getOption(same)).isEqualTo("v");
    }
}
