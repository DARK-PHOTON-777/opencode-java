package opencode.util;

import java.util.Map;

/** Port of util/src/record.ts. Plain-record narrowing: excludes arrays/lists so JSON object checks don't accept tuples. */
public final class Record {
  private Record() {}

  public static boolean isRecord(Object value) {
    return value instanceof Map<?, ?>;
  }
}
