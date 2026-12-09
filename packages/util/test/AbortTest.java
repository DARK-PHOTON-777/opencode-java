package opencode.util;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AbortTest {
    @Test
    @DisplayName("aborts with an AbortError that does not record the caller's stack")
    void abortsWithAbortError() {
        var controller = new Abort.AbortController();
        disposeComponent(controller);

        assertTrue(controller.signal().aborted());
        assertInstanceOf(Abort.DOMException.class, controller.signal().reason());
        var reason = (Abort.DOMException) controller.signal().reason();
        assertEquals("AbortError", reason.name());
        var stack = java.util.Arrays.toString(reason.getStackTrace());
        assertFalse(stack.contains("disposeComponent"));
    }

    private static void disposeComponent(Abort.AbortController controller) {
        Abort.abort(controller);
    }
}
