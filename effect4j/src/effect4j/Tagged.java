package effect4j;

/// Typed errors implement this so catchTag can match on the discriminator.
public interface Tagged {
    String _tag();
}
