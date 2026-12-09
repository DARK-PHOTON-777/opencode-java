package opencode.util;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import sun.misc.Signal;

/**
 * Port of util/src/process-signal.ts ({@code ProcessSignal}). Signals are named like Node's ("SIGUSR1").
 * Note: HotSpot reserves SIGUSR2 on Linux, so use another signal on the JVM.
 */
public final class ProcessSignal {
  private ProcessSignal() {}

  private static final Map<String, Set<Runnable>> handlers = new ConcurrentHashMap<>();

  /** Install once at process startup. Removing subscribers never restores the signal's default action. */
  public static void install(String signal, Runnable unavailable) {
    if (handlers.containsKey(signal)) return;
    Set<Runnable> listeners = ConcurrentHashMap.newKeySet();
    handlers.put(signal, listeners);
    Signal.handle(new Signal(signal.startsWith("SIG") ? signal.substring(3) : signal), s -> {
      if (listeners.isEmpty()) {
        unavailable.run();
        return;
      }
      for (Runnable listener : listeners.toArray(new Runnable[0])) listener.run();
    });
  }

  /** Subscribe only to an installed signal. The returned cleanup removes this subscriber, not the process handler. */
  public static Runnable subscribe(String signal, Runnable listener) {
    Set<Runnable> listeners = handlers.get(signal);
    if (listeners != null) listeners.add(listener);
    return () -> {
      if (listeners != null) listeners.remove(listener);
    };
  }
}
