package opencode.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TokenUsageTest {
    @Test
    @DisplayName("totals every token category")
    void totalsEveryTokenCategory() {
        assertEquals(31.0, TokenUsage.total(new TokenUsage.Info(1, 2, 4, new TokenUsage.Cache(8, 16))));
    }

    @Test
    @DisplayName("supports zero and large usage totals without rounding")
    void supportsZeroAndLarge() {
        assertEquals(0.0, TokenUsage.total(new TokenUsage.Info(0, 0, 0, new TokenUsage.Cache(0, 0))));
        assertEquals(
            7_000_000_008.0,
            TokenUsage.total(new TokenUsage.Info(1_000_000_000, 2_000_000_000, 3, new TokenUsage.Cache(4_000_000_000.0, 5))));
    }
}
