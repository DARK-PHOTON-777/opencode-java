package effect4j;

/// Typed errors implement this so catchTag can match on the discriminator.
public interface Tagged {
    String _tag();

    static boolean isTagged(Object o, String tag) {
        return o instanceof Tagged t && tag.equals(t._tag());
    }
}
