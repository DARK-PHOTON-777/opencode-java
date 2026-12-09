package opencode.util;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Port of util/src/teardown.ts (namespace Teardown). */
public final class Teardown {
  private Teardown() {}

  private static final class Entry {
    final String label;
    final long since;

    Entry(String label, long since) {
      this.label = label;
      this.since = since;
    }
  }

  public record Pending(String label, long ms) {}

  // Work that shutdown may be waiting on: layers releasing their resources and child processes that have not
  // closed. Read when a shutdown deadline expires, to name what kept the process alive.
  private static final Set<Entry> entries = new LinkedHashSet<>();

  /** Record pending work; call the returned function once it settles. */
  public static Runnable track(String label) {
    Entry entry = new Entry(label, System.currentTimeMillis());
    synchronized (entries) {
      entries.add(entry);
    }
    return () -> {
      synchronized (entries) {
        entries.remove(entry);
      }
    };
  }

  /** Pending work, oldest first, with how long each has been pending. */
  public static List<Pending> pending() {
    return pending(System.currentTimeMillis());
  }

  public static List<Pending> pending(long now) {
    List<Pending> out = new ArrayList<>();
    synchronized (entries) {
      for (Entry e : entries) out.add(new Pending(e.label, now - e.since));
    }
    return out;
  }
}
