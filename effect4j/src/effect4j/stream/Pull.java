package effect4j.stream;

/// An opened, single-consumer stream cursor. `pull()` blocks (virtual-thread friendly) until the
/// next step. After a non-Emit step callers must stop pulling. `close()` releases resources and is
/// idempotent; consumers must always call it (Stream.run* do so in a finally).
public interface Pull<A, E> {
    Step<A, E> pull();

    default void close() {}
}
