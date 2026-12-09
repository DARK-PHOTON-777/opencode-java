package opencode.core.database;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Port of core/src/database/batch.ts (namespace DatabaseBatch). */
public final class Batch {
    private Batch() {}

    /** Durable Object SQLite rejects a statement that binds more than 100 parameters, so every runtime stays under it. */
    public static final int MaxBoundParameters = 100;

    /** Stand-in for a drizzle `Table`: only its column names matter here (stub:drizzle-orm). */
    public interface Table {
        Collection<String> columns();
    }

    /** Splits items into batches whose statement binds at most MaxBoundParameters. */
    public static <T> List<List<T>> batches(List<T> items, int perItem, int fixed) {
        int size = Math.max(1, (int) Math.floor((double) (MaxBoundParameters - fixed) / perItem));
        int count = (int) Math.ceil((double) items.size() / size);
        List<List<T>> out = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            out.add(new ArrayList<>(items.subList(index * size, Math.min(items.size(), (index + 1) * size))));
        }
        return out;
    }

    public static <T> List<List<T>> batches(List<T> items, int perItem) {
        return batches(items, perItem, 0);
    }

    /** batches for a multi-row insert into table, which binds one parameter per column of each row. */
    public static <T> List<List<T>> insertBatches(Table table, List<T> rows, int fixed) {
        return batches(rows, table.columns().size(), fixed);
    }

    public static <T> List<List<T>> insertBatches(Table table, List<T> rows) {
        return insertBatches(table, rows, 0);
    }
}
