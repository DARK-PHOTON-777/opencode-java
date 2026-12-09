package opencode.util;

import java.util.List;
import java.util.function.Function;

/** Upstream `export namespace Binary` in binary.ts. */
public final class Binary {
    private Binary() {}

    public record SearchResult(boolean found, int index) {}

    public static <T> SearchResult search(List<T> array, String id, Function<T, String> compare) {
        int left = 0;
        int right = array.size() - 1;
        while (left <= right) {
            int middle = (left + right) >>> 1;
            String value = compare.apply(array.get(middle));
            if (value.equals(id)) return new SearchResult(true, middle);
            if (value.compareTo(id) < 0) left = middle + 1;
            else right = middle - 1;
        }
        return new SearchResult(false, left);
    }

    public static <T> List<T> insert(List<T> array, T item, Function<T, String> compare) {
        String id = compare.apply(item);
        int left = 0;
        int right = array.size();
        while (left < right) {
            int middle = (left + right) >>> 1;
            if (compare.apply(array.get(middle)).compareTo(id) < 0) left = middle + 1;
            else right = middle;
        }
        array.add(left, item);
        return array;
    }
}
