package effect4j.stream;

import effect4j.Eff;
import java.util.Iterator;
import java.util.NoSuchElementException;

/// Blocking Iterator over a Pull (the Java spelling of toAsyncIterable). Typed failure is thrown as
/// Eff.Failed, defects are rethrown. close() releases the stream.
public final class PullIterator<A, E> implements Iterator<A>, AutoCloseable {
    private final Pull<A, E> pull;
    private Step<A, E> next;
    private boolean done;

    public PullIterator(Pull<A, E> pull) {
        this.pull = pull;
    }

    @Override
    public boolean hasNext() {
        if (next == null && !done) next = pull.pull();
        if (next instanceof Step.Emit) return true;
        done = true;
        if (next instanceof Step.Fail<A, E> f) {
            next = Step.end();
            throw new Eff.Failed(f.error());
        }
        if (next instanceof Step.Die<A, E> d) {
            next = Step.end();
            Throwable t = d.defect();
            throw t instanceof RuntimeException r ? r : new RuntimeException(t);
        }
        return false;
    }

    @Override
    public A next() {
        if (!hasNext()) throw new NoSuchElementException();
        A v = ((Step.Emit<A, E>) next).value();
        next = null;
        return v;
    }

    @Override
    public void close() {
        done = true;
        pull.close();
    }
}
