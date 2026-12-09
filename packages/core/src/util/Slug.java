package opencode.core.util;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Port of util/slug.ts (namespace {@code Slug}). */
public final class Slug {
    private Slug() {}

    private static final List<String> ADJECTIVES = List.of(
            "brave", "calm", "clever", "cosmic", "crisp", "curious", "eager", "gentle", "glowing", "happy", "hidden",
            "jolly", "kind", "lucky", "mighty", "misty", "neon", "nimble", "playful", "proud", "quick", "quiet",
            "shiny", "silent", "stellar", "sunny", "swift", "tidy", "witty");

    private static final List<String> NOUNS = List.of(
            "cabin", "cactus", "canyon", "circuit", "comet", "eagle", "engine", "falcon", "forest", "garden", "harbor",
            "island", "knight", "lagoon", "meadow", "moon", "mountain", "nebula", "orchid", "otter", "panda", "pixel",
            "planet", "river", "rocket", "sailor", "squid", "star", "tiger", "wizard", "wolf");

    public static List<String> adjectives() {
        return ADJECTIVES;
    }

    public static List<String> nouns() {
        return NOUNS;
    }

    public static String create() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return ADJECTIVES.get(r.nextInt(ADJECTIVES.size())) + "-" + NOUNS.get(r.nextInt(NOUNS.size()));
    }
}
