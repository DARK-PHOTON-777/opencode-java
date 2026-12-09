package effect4j.core;

import static org.assertj.core.api.Assertions.assertThat;

import effect4j.Cause;
import effect4j.Effect;
import effect4j.Exit;
import effect4j.Option;
import java.util.List;
import org.junit.jupiter.api.Test;

class CauseExitTest {

    @Test
    void failDieInterruptReasons() {
        assertThat(Cause.<String>fail("x").reasons()).containsExactly(new Cause.Fail<>("x"));
        RuntimeException boom = new RuntimeException("boom");
        assertThat(Cause.<String>die(boom).reasons()).containsExactly(new Cause.Die<>(boom));
        assertThat(Cause.<String>interrupt(7L).reasons()).containsExactly(new Cause.Interrupt<>(7L));
        assertThat(Cause.<String>empty().isEmpty()).isTrue();
    }

    @Test
    void predicates() {
        Cause<String> c = Cause.combine(Cause.fail("x"), Cause.interrupt());
        assertThat(c.hasFails()).isTrue();
        assertThat(c.hasInterrupts()).isTrue();
        assertThat(c.hasDies()).isFalse();
        assertThat(c.hasInterruptsOnly()).isFalse();
        assertThat(Cause.<String>interrupt().hasInterruptsOnly()).isTrue();
        assertThat(Cause.hasInterrupts(c)).isTrue();
    }

    @Test
    void combineKeepsOrderAndSkipsEmpty() {
        Cause<String> a = Cause.fail("a");
        Cause<String> b = Cause.fail("b");
        assertThat(Cause.combine(a, b).reasons()).containsExactly(new Cause.Fail<>("a"), new Cause.Fail<>("b"));
        assertThat(Cause.combine(Cause.<String>empty(), a)).isEqualTo(a);
        assertThat(Cause.combine(a, Cause.<String>empty())).isEqualTo(a);
    }

    @Test
    void squashPrefersFailThenDieThenInterrupt() {
        RuntimeException boom = new RuntimeException("boom");
        Cause<Throwable> both = Cause.combine(Cause.die(boom), Cause.fail(new IllegalStateException("typed")));
        assertThat(both.squash()).isInstanceOf(IllegalStateException.class).hasMessage("typed");
        assertThat(Cause.<String>die(boom).squash()).isSameAs(boom);
        assertThat(Cause.<String>interrupt().squash()).isInstanceOf(effect4j.Fiber.Interrupted.class);
        assertThat(Cause.<String>fail("plain").squash()).hasMessageContaining("plain");
    }

    @Test
    void prettyDescribesEachReason() {
        String s = Cause.combine(Cause.<String>fail("bad"), Cause.<String>interrupt()).pretty();
        assertThat(s).contains("bad").contains("Interrupt");
        assertThat(Cause.<String>empty().pretty()).isEmpty();
        assertThat(Cause.<String>die(new RuntimeException("kaboom")).pretty()).contains("kaboom");
    }

    @Test
    void findErrorOptionAndMap() {
        assertThat(Cause.<String>fail("x").findErrorOption()).isEqualTo(Option.some("x"));
        assertThat(Cause.<String>die(new RuntimeException()).findErrorOption().isNone()).isTrue();
        assertThat(Cause.<Integer>fail(2).map(i -> i * 10).findErrorOption()).isEqualTo(Option.some(20));
    }

    @Test
    void exitFailureCauseRoundTrip() {
        Exit<Integer, String> f = Exit.fail("e");
        assertThat(f.cause().reasons()).containsExactly(new Cause.Fail<>("e"));
        assertThat(f.isFailure()).isTrue();
        assertThat(Exit.<Integer, String>succeed(1).isSuccess()).isTrue();
        assertThat(Exit.<Integer, String>succeed(1).cause().isEmpty()).isTrue();
        Exit<Integer, String> back = Exit.failCause(Cause.fail("e"));
        assertThat(back).isEqualTo(f);
    }

    @Test
    void exitInterruptIsInterruptedOnly() {
        Exit<Integer, String> x = Exit.interrupt();
        assertThat(x.hasInterrupts()).isTrue();
        assertThat(x.isInterrupted()).isTrue();
        assertThat(Exit.<Integer, String>fail("e").hasInterrupts()).isFalse();
    }

    @Test
    void exitMultiReasonCausePreserved() {
        Cause<String> c = Cause.combine(Cause.fail("a"), Cause.die(new RuntimeException("d")));
        Exit<Integer, String> x = Exit.failCause(c);
        assertThat(x.cause().reasons()).hasSize(2);
        assertThat(x.cause().hasFails()).isTrue();
        assertThat(x.cause().hasDies()).isTrue();
    }

    @Test
    void exitOfRunningEffects() {
        assertThat(Effect.runExit(Effect.<Integer, String>succeed(3))).isEqualTo(Exit.succeed(3));
        assertThat(Effect.runExit(Effect.<Integer, String>fail("no"))).isEqualTo(Exit.fail("no"));
        assertThat(Effect.runExit(Effect.<Integer, String>failCause(Cause.fail("no")))).isEqualTo(Exit.fail("no"));
        Exit<Integer, String> d = Effect.runExit(Effect.<Integer, String>die(new RuntimeException("x")));
        assertThat(d.cause().hasDies()).isTrue();
        assertThat(List.of(Effect.runExit(Effect.<Integer, String>interrupt()).isInterrupted())).containsExactly(true);
    }
}
