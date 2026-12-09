package opencode.util;

import effect4j.Clock;
import effect4j.Eff;
import effect4j.Effect;
import effect4j.Semaphore;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;

/**
 * Port of util/src/heap-snapshot.ts ({@code HeapSnapshot}). JVM mapping: the V8 snapshot becomes an HPROF heap
 * dump via HotSpotDiagnosticMXBean (file extension {@code .hprof}; the JDK refuses to dump into an existing file,
 * so the file is restricted to owner-only right after the dump instead of before it).
 */
public final class HeapSnapshot {
  private HeapSnapshot() {}

  // One process-wide permit: concurrent requests queue instead of serializing two heaps at once.
  private static final Semaphore lock = Semaphore.makeUnsafe(1);

  public record Memory(long rss, long heapTotal, long heapUsed, long external, long arrayBuffers) {}

  public record Result(String path, long pid, Memory memory) {}

  public static Effect<Result, Throwable> write(String directory) {
    return Semaphore.withPermit(lock, Eff.fn("HeapSnapshot.write", () -> {
      String time = Instant.ofEpochMilli(Eff.await(Clock.<Throwable>currentTimeMillis())).toString().replaceAll("[:.]", "");
      long pid = ProcessHandle.current().pid();
      Path file = Path.of(directory, "heap-" + pid + "-" + time + ".hprof");
      Files.createDirectories(file.getParent());
      Runtime rt = Runtime.getRuntime();
      long heapUsed = rt.totalMemory() - rt.freeMemory();
      long nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getUsed();
      // JVM has no portable RSS; committed heap + non-heap is the closest stand-in.
      Memory memory = new Memory(rt.totalMemory() + nonHeap, rt.totalMemory(), heapUsed, nonHeap, 0);
      Eff.await(Effect.<Throwable>logInfo("writing heap snapshot " + file));
      var bean = ManagementFactory.newPlatformMXBeanProxy(
          ManagementFactory.getPlatformMBeanServer(),
          "com.sun.management:type=HotSpotDiagnostic",
          com.sun.management.HotSpotDiagnosticMXBean.class);
      bean.dumpHeap(file.toString(), true);
      try {
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
      } catch (UnsupportedOperationException ignored) {
      }
      Eff.await(Effect.<Throwable>logInfo("heap snapshot written " + file));
      return new Result(file.toString(), pid, memory);
    }));
  }
}
