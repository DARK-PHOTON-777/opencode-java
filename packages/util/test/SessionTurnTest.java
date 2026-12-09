package opencode.util;

import static effect4j.test.Expect.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import opencode.util.SessionTurn.Message;
import opencode.util.SessionTurn.Options;
import opencode.util.SessionTurn.Time;
import opencode.util.SessionTurn.Tokens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Port of util/src/session-turn.test.ts. Upstream `undefined` is null; numbers are doubles. */
class SessionTurnTest {
  static Message input(String id, double created) {
    return new Message(id, "user", new Time(created, null, null, null), null);
  }

  static Time time(Double created, Double firstToken, Double streamed, Double completed) {
    return new Time(created, firstToken, streamed, completed);
  }

  static Message step(String id, Time time, Double output, double reasoning) {
    return new Message(id, "assistant", time, output == null ? null : new Tokens(output, reasoning));
  }

  static Message step(String id, Time time, Double output) {
    return step(id, time, output, 0);
  }

  static Message step(String id, Time time) {
    return step(id, time, null, 0);
  }

  static Message other(String type, String id, double created) {
    return new Message(id, type, new Time(created, null, null, null), null);
  }

  @Test
  @DisplayName("measures turn duration from the user prompt across assistant steps")
  void duration() {
    Message fin = step("assistant-2", time(27_000.0, null, null, 30_000.0));
    List<Message> messages = List.of(input("user-1", 1_000), step("assistant-1", time(8_000.0, null, null, 11_000.0)), fin);
    expect(SessionTurn.duration(messages, fin)).toBe(29_000.0);
  }

  @Test
  @DisplayName("measures decode throughput from the first streamed token")
  void decode() {
    Message first = step("assistant-1", time(6_000.0, 8_000.0, 10_000.0, 20_000.0), 20.0, 5);
    Message fin = step("assistant-2", time(24_000.0, 25_000.0, 28_000.0, 31_000.0), 30.0, 10);
    List<Message> messages = List.of(input("user-1", 1_000), first, fin);
    // 65 tokens over the 5s the provider spent streaming them, not the 10s that include waiting for the first.
    expect(SessionTurn.tokensPerSecond(messages, fin)).toBe(13.0);
  }

  @Test
  @DisplayName("falls back to the request window for steps recorded without a first token")
  void fallbackWindow() {
    Message first = step("assistant-1", time(6_000.0, null, 10_000.0, 20_000.0), 20.0, 5);
    Message fin = step("assistant-2", time(24_000.0, 25_000.0, 28_000.0, 31_000.0), 30.0, 10);
    List<Message> messages = List.of(input("user-1", 1_000), first, fin);
    // The old step counts its 4s request window, the new one its 3s decode window.
    expect(SessionTurn.tokensPerSecond(messages, fin)).toBe(65.0 / 7);
  }

  @Test
  @DisplayName("measures request throughput including reasoning without tool time")
  void requestThroughput() {
    Message first = step("assistant-1", time(6_000.0, null, 10_000.0, 20_000.0), 20.0, 5);
    Message fin = step("assistant-2", time(24_000.0, null, 30_000.0, 31_000.0), 30.0, 10);
    expect(SessionTurn.tokensPerSecond(List.of(input("user-1", 1_000), first, fin), fin)).toBe(6.5);
    Message cleared = new Message(first.id(), first.type(), time(6_000.0, null, null, 20_000.0), first.tokens());
    expect(SessionTurn.tokensPerSecond(List.of(input("user-1", 1_000), cleared, fin), fin)).toBeUndefined();
  }

  @Test
  @DisplayName("omits turn throughput when a stream boundary is unavailable")
  void omits() {
    Message fin = step("assistant-1", time(1.0, null, null, null), 20.0);
    expect(SessionTurn.tokensPerSecond(List.of(fin), fin)).toBeUndefined();
  }

  static Message timed(String id, double created, double streamed, double completed, double output) {
    return step(id, time(created, null, streamed, completed), output, 2);
  }

  @ParameterizedTest(name = "measures historical footers without later inputs or incomplete steps (indexed: {0})")
  @ValueSource(booleans = {false, true})
  void historical(boolean indexed) {
    List<Message> messages =
        List.of(
            timed("before-input", 0, 1_000, 2_000, 5),
            input("input", 3_000),
            timed("first-step", 4_000, 5_000, 6_000, 10),
            other("system", "system", 6_500),
            timed("second-step", 7_000, 8_000, 9_000, 20),
            other("synthetic", "synthetic", 10_000),
            timed("after-synthetic", 11_000, 13_000, 14_000, 12),
            input("later-input", 15_000),
            step("incomplete", time(1.0, null, null, null)));
    List<List<Double>> out = new ArrayList<>();
    for (int index = 0; index < messages.size(); index++) {
      Message message = messages.get(index);
      if (!message.type().equals("assistant")) continue;
      Options options = new Options(indexed ? Integer.valueOf(index) : null, null);
      out.add(
          Arrays.asList(
              SessionTurn.duration(messages, message, options), SessionTurn.tokensPerSecond(messages, message, options)));
    }
    expect(out)
        .toEqual(
            List.of(
                Arrays.asList(2_000.0, 7.0),
                Arrays.asList(3_000.0, 12.0),
                Arrays.asList(6_000.0, 17.0),
                Arrays.asList(4_000.0, 7.0),
                Arrays.asList(0.0, null)));
  }

  @Test
  @DisplayName("preserves missing-anchor fallbacks without including the absent assistant's tokens")
  void missingAnchor() {
    Message absent = step("absent", time(8_000.0, null, 9_000.0, 10_000.0), 900.0);
    Message stored = step("stored", time(6_000.0, null, 8_000.0, 9_000.0), 20.0);
    Message prompt = input("input", 5_000);
    expect(SessionTurn.duration(List.of(prompt, stored), absent)).toBe(5_000.0);
    expect(SessionTurn.tokensPerSecond(List.of(prompt, stored), absent)).toBe(10.0);
    expect(SessionTurn.duration(List.of(stored), absent)).toBe(2_000.0);
    expect(SessionTurn.tokensPerSecond(List.of(stored), absent)).toBe(10.0);
    expect(SessionTurn.duration(List.of(), absent)).toBe(2_000.0);
    expect(SessionTurn.tokensPerSecond(List.of(), absent)).toBeUndefined();
  }

  @Test
  @DisplayName("measures a marker-era turn from its first prompt across steers")
  void markerEra() {
    Message fin = step("second-step", time(8_000.0, null, 9_000.0, 10_000.0), 20.0);
    List<Message> messages =
        List.of(
            input("old-input", 0),
            step("old-step", time(1_000.0, null, 2_000.0, 3_000.0), 5.0),
            other("idle", "idle-1", 3_500),
            input("input", 4_000),
            step("first-step", time(5_000.0, null, 6_000.0, 7_000.0), 10.0),
            input("steer", 7_500),
            fin);
    expect(SessionTurn.legacy(messages)).toBe(false);
    expect(SessionTurn.duration(messages, fin)).toBe(6_000.0);
    expect(SessionTurn.tokensPerSecond(messages, fin)).toBe(15.0);
    expect(SessionTurn.duration(messages, fin, new Options(6, true))).toBe(2_500.0);
    expect(SessionTurn.tokensPerSecond(messages, fin, new Options(6, true))).toBe(20.0);
  }
}
