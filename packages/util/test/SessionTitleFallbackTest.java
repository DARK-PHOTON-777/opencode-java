package opencode.util;

import static effect4j.test.Expect.*;

import opencode.util.SessionTitleFallback.Info;
import opencode.util.SessionTitleFallback.Time;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Port of util/test/session-title-fallback.test.ts (describe "SessionTitleFallback"). */
class SessionTitleFallbackTest {
  static final Info root = new Info(null, null, new Time(0));
  static final Info child = new Info(null, "ses_parent", new Time(0));

  static Info title(Info base, String t) {
    return new Info(t, base.parentID(), base.time());
  }

  @Test
  @DisplayName("supplies timestamped compatibility titles")
  void timestamped() {
    expect(SessionTitleFallback.withTimestampedFallback(root)).toBe("New session - 1970-01-01T00:00:00.000Z");
    expect(SessionTitleFallback.withTimestampedFallback(child)).toBe("Child session - 1970-01-01T00:00:00.000Z");
    expect(SessionTitleFallback.withTimestampedFallback(title(root, "Generated title"))).toBe("Generated title");
    expect(SessionTitleFallback.withTimestampedFallback(title(root, ""))).toBe("");
  }

  @Test
  @DisplayName("supplies compact display labels")
  void labels() {
    expect(SessionTitleFallback.displayLabel(root)).toBe("New session");
    expect(SessionTitleFallback.displayLabel(child)).toBe("Child session");
    expect(SessionTitleFallback.displayLabel("", "ses_parent")).toBe("Child session");
    expect(SessionTitleFallback.displayLabel("New session - 2026-07-30T18:45:03.662Z", null)).toBe("New session");
    expect(SessionTitleFallback.displayLabel("Child session - 2026-07-30T18:45:03.662Z", null)).toBe("Child session");
    expect(SessionTitleFallback.displayLabel("Generated title", null)).toBe("Generated title");
  }

  @Test
  @DisplayName("recognizes historical fallback titles")
  void historical() {
    expect(SessionTitleFallback.isFallbackTitle(null)).toBeTrue();
    expect(SessionTitleFallback.isFallbackTitle("New session - 2026-07-30T18:45:03.662Z")).toBeTrue();
    expect(SessionTitleFallback.isFallbackTitle("Child session - 2026-07-30T18:45:03.662Z")).toBeTrue();
    expect(SessionTitleFallback.isFallbackTitle("")).toBeFalse();
    expect(SessionTitleFallback.isFallbackTitle("New session - custom")).toBeFalse();
  }

  @Test
  @DisplayName("recognizes only the fallback associated with a session")
  void exactRoot() {
    expect(SessionTitleFallback.isExactRootFallback(root)).toBeTrue();
    expect(SessionTitleFallback.isExactRootFallback(title(root, "New session - 1970-01-01T00:00:00.000Z"))).toBeTrue();
    expect(SessionTitleFallback.isExactRootFallback(title(root, "New session - 2099-01-01T00:00:00.000Z"))).toBeFalse();
    expect(SessionTitleFallback.isExactRootFallback(title(child, "Child session - 1970-01-01T00:00:00.000Z")))
        .toBeFalse();
  }
}
