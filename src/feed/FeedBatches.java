package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** One ordered list's raw page position and verified but unpainted cards. UI-thread only. */
final class FeedBatches<T> {
    static final int INITIAL = 50;
    static final int APPEND = 30;

    private final FeedCursor cursor;
    private final Function<T, String> key;
    private final ArrayList<T> buffer = new ArrayList<>();
    private boolean replayed;

    FeedBatches(Function<T, String> key) { this.key = key; this.cursor = new FeedCursor(); }

    FeedBatches(int firstRaw, int total, List<T> raw, List<T> approved, Function<T, String> key) {
        this.key = key;
        this.cursor = new FeedCursor(firstRaw, total);
        cursor.observe(raw, key);
        offer(approved);
    }

    boolean receive(int page, int total, List<T> raw, List<T> approved, boolean terminal) {
        if (page <= 0 || page != nextPage()) return false;
        replayed = cursor.observe(raw, key);
        cursor.receive(page, raw.size(), total, replayed || terminal);
        if (!replayed) offer(approved);
        return true;
    }

    private void offer(List<T> approved) {
        var distinct = cursor.unique(approved, key);
        cursor.credit(distinct, key); // Dedup against both painted and still buffered rows.
        buffer.addAll(distinct);
    }

    List<T> take(int slots, UnaryOperator<List<T>> allowed) {
        if (slots <= 0 || buffer.isEmpty()) return java.util.Collections.emptyList();
        var safe = allowed.apply(new ArrayList<>(buffer));
        int count = Math.min(slots, safe.size());
        var selected = new ArrayList<>(safe.subList(0, count));
        buffer.clear();
        buffer.addAll(safe.subList(count, safe.size()));
        return selected;
    }

    int nextPage() { return cursor.nextPage(); }
    int buffered() { return buffer.size(); }
    boolean replayed() { return replayed; }
    boolean more() { return nextPage() != 0 || !buffer.isEmpty(); }
}
