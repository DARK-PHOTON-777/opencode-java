package opencode.util;

import java.util.ArrayList;
import java.util.List;

/** Port of util/src/session-turn.ts (namespace SessionTurn). Optional (undefined) values are null. */
public final class SessionTurn {
  private SessionTurn() {}

  public record Time(
      double created,
      /** When the provider streamed the first output token; steps recorded before this existed leave it unset. */
      Double firstToken,
      Double streamed,
      Double completed) {}

  public record Tokens(double output, double reasoning) {}

  /** The fields of a session message that turn measurements read. */
  public record Message(String id, String type, Time time, Tokens tokens) {}

  /**
   * @param index the position of `message` in `messages` (null = look it up)
   * @param legacy whether the session has no idle markers, so a turn ends at the next prompt (null = scan)
   */
  public record Options(Integer index, Boolean legacy) {
    public Options() {
      this(null, null);
    }
  }

  /** Milliseconds from the prompt that started the turn until `message` completed, or 0 while it runs. */
  public static double duration(List<Message> messages, Message message) {
    return duration(messages, message, new Options());
  }

  public static double duration(List<Message> messages, Message message, Options options) {
    if (message.time().completed() == null) return 0;
    int index = options.index() != null ? options.index() : findIndex(messages, message);
    int at = inputIndex(messages, index == -1 ? messages.size() : index,
        options.legacy() != null ? options.legacy() : legacy(messages));
    Message input = at >= 0 && at < messages.size() ? messages.get(at) : null;
    return Math.max(0, message.time().completed() - (input != null ? input.time().created() : message.time().created()));
  }

  /**
   * Output and reasoning tokens per second while the provider streamed them, or null (undefined) until every step has
   * streamed.
   */
  public static Double tokensPerSecond(List<Message> messages, Message message) {
    return tokensPerSecond(messages, message, new Options());
  }

  public static Double tokensPerSecond(List<Message> messages, Message message, Options options) {
    List<Message> steps = turnSteps(messages, message, options);
    List<Double> durations = new ArrayList<>();
    for (Message step : steps) {
      if (step.time().streamed() == null) continue;
      double from = step.time().firstToken() != null ? step.time().firstToken() : step.time().created();
      durations.add(Math.max(0, step.time().streamed() - from));
    }
    if (steps.isEmpty() || durations.size() != steps.size()) return null;
    double output = 0;
    for (Message step : steps)
      output += (step.tokens() != null ? step.tokens().output() : 0) + (step.tokens() != null ? step.tokens().reasoning() : 0);
    double total = 0;
    for (double d : durations) total += d;
    if (output <= 0 || total <= 0) return null;
    // Aggregate before dividing so each step is weighted by its provider-active duration.
    return output / (total / 1_000);
  }

  public static boolean legacy(List<Message> messages) {
    for (Message m : messages) if (m.type().equals("idle")) return false;
    return true;
  }

  private static int findIndex(List<Message> messages, Message message) {
    for (int i = 0; i < messages.size(); i++) if (messages.get(i).id().equals(message.id())) return i;
    return -1;
  }

  private static List<Message> turnSteps(List<Message> messages, Message message, Options options) {
    int index = options.index() != null ? options.index() : findIndex(messages, message);
    int end = index == -1 ? messages.size() : index + 1;
    int start = inputIndex(messages, end, options.legacy() != null ? options.legacy() : legacy(messages));
    List<Message> out = new ArrayList<>();
    int from = Math.max(start + 1, 0);
    for (int i = from; i < Math.min(end, messages.size()); i++)
      if (messages.get(i).type().equals("assistant")) out.add(messages.get(i));
    return out;
  }

  private static int inputIndex(List<Message> messages, int end, boolean legacy) {
    // Walk back only as far as the turn boundary: the nearest input in legacy sessions, otherwise the
    // first input after the previous idle marker.
    int input = -1;
    for (int index = end - 1; index >= 0; index--) {
      Message message = messages.get(index);
      if (message.type().equals("idle")) return input;
      if (!message.type().equals("user") && !message.type().equals("synthetic")) continue;
      if (legacy) return index;
      input = index;
    }
    return input;
  }
}
