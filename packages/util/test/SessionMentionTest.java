package opencode.util;

import static effect4j.test.Expect.*;
import static opencode.util.SessionMention.*;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Port of util/src/session-mention.test.ts. */
class SessionMentionTest {
  static final String id = "ses_0123456789abcdefghijklmnop";

  @Test
  @DisplayName("session tokens round-trip independently of the title")
  void roundTrip() {
    expect(serializeSessionMention(new Mention(id))).toBe("@session:" + id);
    expect(parseSessionMention("@session:" + id)).toEqual(new Mention(id));
    expect(parseSessionMention(id)).toEqual(new Mention(id));
    expect(sessionMentions("See @session:" + id + ", then " + id + ".").stream().map(Match::id).toList())
        .toEqual(List.of(id, id));
  }

  @ParameterizedTest(name = "does not parse malformed or embedded IDs: {0}")
  @ValueSource(
      strings = {
        "ses_123",
        "@session:ses_0123456789abcdefghijklmnopextra",
        "xses_0123456789abcdefghijklmnop",
        "ses_0123456789abcdefghijklmnop/path",
        "https://host/ses_0123456789abcdefghijklmnop",
        "@other:ses_0123456789abcdefghijklmnop",
        "ses_0123456789abcdefghijklmnop_x"
      })
  void malformed(String text) {
    expect(parseSessionMention(text)).toBeUndefined();
    expect(sessionMentions(text)).toEqual(List.of());
  }

  @Test
  @DisplayName("parseSessionID accepts raw IDs, mentions, whitespace-padded IDs, and rejects non-IDs")
  void parseId() {
    expect(parseSessionID(id)).toBe(id);
    expect(parseSessionID("  " + id + "  ")).toBe(id);
    expect(parseSessionID("@session:" + id)).toBe(id);
    expect(parseSessionID("ses_12345678901234567")).toBe("ses_12345678901234567");
    expect(parseSessionID("ses_short")).toBeUndefined();
    expect(parseSessionID("ses_with spaces in the middle")).toBeUndefined();
    expect(parseSessionID("hello")).toBeUndefined();
  }
}
