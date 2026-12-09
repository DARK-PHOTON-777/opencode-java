package opencode.util;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Upstream abort.ts. The DOM `AbortController`/`AbortSignal`/`DOMException` have no JDK equivalent, so minimal
 * versions live here. The shared reason is created once and carries no stack (stackless), like upstream's
 * single module-load stack.
 */
public final class Abort {
    private Abort() {}

    /** Minimal DOMException: only `name` and `message`. Stack is not recorded. */
    public static final class DOMException extends RuntimeException {
        private final String name;

        public DOMException(String message, String name) {
            super(message, null, false, false);
            this.name = name;
        }

        public String name() {
            return name;
        }
    }

    public static final class AbortSignal {
        private volatile boolean aborted;
        private volatile Object reason;
        private final List<Consumer<Object>> listeners = new CopyOnWriteArrayList<>();

        public boolean aborted() {
            return aborted;
        }

        public Object reason() {
            return reason;
        }

        public void onAbort(Consumer<Object> l) {
            listeners.add(l);
        }

        synchronized void fire(Object r) {
            if (aborted) return;
            aborted = true;
            reason = r;
            for (var l : listeners) l.accept(r);
        }
    }

    public static final class AbortController {
        private final AbortSignal signal = new AbortSignal();

        public AbortSignal signal() {
            return signal;
        }

        public void abort(Object reason) {
            signal.fire(reason);
        }

        public void abort() {
            signal.fire(new DOMException("signal is aborted without reason", "AbortError"));
        }
    }

    private static final DOMException reason = new DOMException("signal is aborted without reason", "AbortError");

    public static void abort(AbortController controller) {
        if (controller != null) controller.abort(reason);
    }
}
