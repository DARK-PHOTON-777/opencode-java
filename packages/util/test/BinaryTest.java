package opencode.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BinaryTest {
    record Item(String id) {}

    @Test
    @DisplayName("finds sorted values and their insertion points")
    void search() {
        var values = List.of(new Item("a"), new Item("c"), new Item("e"));
        assertEquals(new Binary.SearchResult(true, 1), Binary.search(values, "c", Item::id));
        assertEquals(new Binary.SearchResult(false, 2), Binary.search(values, "d", Item::id));
        assertEquals(new Binary.SearchResult(false, 0), Binary.search(values, "0", Item::id));
    }

    @Test
    @DisplayName("inserts before the first matching sorted value")
    void insert() {
        var values = new ArrayList<>(List.of(new Item("a"), new Item("c"), new Item("c"), new Item("e")));
        var item = new Item("c");

        assertSame(values, Binary.insert(values, item, Item::id));
        assertEquals(List.of(new Item("a"), item, new Item("c"), new Item("c"), new Item("e")), values);
        assertSame(item, values.get(1));
    }
}
