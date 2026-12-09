package opencode.core.util;

import static effect4j.test.Expect.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Port of core/test/util/error-summary.test.ts. */
class ErrorSummaryTest {
    /** JS `Error`: ErrorSummary derives the type from the simple class name, so the class is called Error. */
    public static class Error extends Exception {
        private final String code;
        private final Integer errno;

        public Error(String message) {
            this(message, null, null, null);
        }

        public Error(String message, Throwable cause) {
            this(message, cause, null, null);
        }

        public Error(String message, Throwable cause, String code, Integer errno) {
            super(message, cause);
            this.code = code;
            this.errno = errno;
        }

        public String code() {
            return code;
        }

        public Integer errno() {
            return errno;
        }
    }

    @Nested
    class ErrorSummarySuite {
        @Test
        @DisplayName("keeps the message and classification of each error in the cause chain")
        void keepsChain() {
            Error root = new Error("connect ECONNREFUSED 127.0.0.1:443", null, "ECONNREFUSED", -61);
            Error error = new Error("Incompatible auth server: does not support dynamic client registration", root);
            expect(ErrorSummary.from(error))
                    .toEqual(List.of(
                            new ErrorSummary.Entry(
                                    "Error",
                                    "Incompatible auth server: does not support dynamic client registration",
                                    null,
                                    null),
                            new ErrorSummary.Entry("Error", "connect ECONNREFUSED 127.0.0.1:443", "ECONNREFUSED", -61)));
        }

        @Test
        @DisplayName("omits the stack and empty messages")
        void omitsStack() throws Exception {
            var summary = ErrorSummary.from(new Error(""));
            expect(summary).toEqual(List.of(new ErrorSummary.Entry("Error", null, null, null)));
            expect(new ObjectMapper().writeValueAsString(summary)).not.toContain("stack");
        }
    }
}
