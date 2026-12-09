package opencode.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import sun.misc.Signal;

/** Port of util/src/process-signal.test.ts. In-process (no Bun.spawn) and SIGUSR1, since HotSpot reserves SIGUSR2. */
class ProcessSignalTest {
  // Windows does not deliver POSIX user signals.
  @Test
  @DisabledOnOs(OS.WINDOWS)
  @DisplayName("an installed signal survives absent and removed subscribers")
  void survives() throws Exception {
    List<String> out = new CopyOnWriteArrayList<>();
    CountDownLatch done = new CountDownLatch(1);
    int[] ignored = {0};
    Runnable[] remove = new Runnable[1];
    ProcessSignal.install("SIGUSR1", () -> {
      out.add("ignored");
      if (++ignored[0] == 2) {
        done.countDown();
        return;
      }
      remove[0] = ProcessSignal.subscribe("SIGUSR1", () -> {
        out.add("captured");
        remove[0].run();
        Signal.raise(new Signal("USR1"));
      });
      Signal.raise(new Signal("USR1"));
    });
    Signal.raise(new Signal("USR1"));
    assertTrue(done.await(10, TimeUnit.SECONDS));
    assertEquals(List.of("ignored", "captured", "ignored"), out);
  }
}
