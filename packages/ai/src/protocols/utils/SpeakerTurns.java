package opencode.ai.protocols.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Upstream namespace {@code SpeakerTurns}. */
public final class SpeakerTurns {
    private SpeakerTurns() {}

    /** JS {@code ===}: value equality for primitives (numbers compared numerically), identity otherwise. */
    private static boolean strictEquals(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number x && b instanceof Number y) return x.doubleValue() == y.doubleValue();
        if (a instanceof String || a instanceof Boolean || a instanceof Character) return a.equals(b);
        return false;
    }

    /** Split an ordered token list into runs of consecutive tokens with the same speaker. */
    public static <Item> List<List<Item>> group(List<Item> items, Function<Item, Object> speaker) {
        List<List<Item>> turns = new ArrayList<>();
        for (Item item : items) {
            List<Item> last = turns.isEmpty() ? null : turns.get(turns.size() - 1);
            if (last == null || !strictEquals(speaker.apply(last.get(0)), speaker.apply(item))) {
                List<Item> turn = new ArrayList<>();
                turn.add(item);
                turns.add(turn);
            } else {
                last.add(item);
            }
        }
        return turns;
    }
}
