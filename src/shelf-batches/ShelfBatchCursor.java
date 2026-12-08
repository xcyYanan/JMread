package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Ordered in-memory snapshot; consuming it never mutates the persisted source. */
final class ShelfBatchCursor<T> {
    private final List<T> rows;
    private int index;
    private boolean appending;

    ShelfBatchCursor(List<? extends T> rows) { this.rows = new ArrayList<>(rows); }

    boolean hasMore() { return index < rows.size(); }
    int shown() { return index; }
    int size() { return rows.size(); }

    int append(Consumer<T> render) {
        if (appending || !hasMore()) return 0;
        appending = true;
        int first = index;
        int end = first + Math.min(first == 0 ? 50 : 30, rows.size() - first);
        try {
            while (index < end) {
                render.accept(rows.get(index));
                index++;
            }
            return index - first;
        } finally {
            appending = false;
        }
    }
}
