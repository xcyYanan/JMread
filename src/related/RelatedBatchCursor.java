package com.local.litereader.perf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** One deduplicated, ordered source snapshot. The caller serializes access across its workers. */
final class RelatedBatchCursor<T> {
    private final List<T> source;
    private final ArrayDeque<T> ready = new ArrayDeque<>();
    private int at;

    RelatedBatchCursor(List<T> source) { this.source = new ArrayList<>(source); }
    int position() { return at; }
    boolean hasMore() { return !ready.isEmpty() || at < source.size(); }

    List<T> tryKnown(int limit, Function<List<T>, List<T>> display) {
        int end = at + Math.min(source.size() - at, Math.max(0, limit - ready.size()));
        if (end > at) {
            List<T> candidate = source.subList(at, end);
            List<T> known = display.apply(candidate);
            if (known.size() != candidate.size()) return null;
            at = end;
            ready.addAll(known);
        }
        var batch = new ArrayList<T>(limit);
        drain(batch, limit);
        return batch;
    }

    List<T> next(int limit, Function<List<T>, List<T>> verify, BooleanSupplier withinBudget) {
        var batch = new ArrayList<T>(limit);
        drain(batch, limit);
        while (at < source.size() && batch.size() < limit) {
            int end = at + Math.min(source.size() - at, Math.max(24, limit - batch.size()));
            ready.addAll(verify.apply(source.subList(at, end)));
            at = end;
            drain(batch, limit);
            if (!withinBudget.getAsBoolean()) break;
        }
        return batch;
    }

    private void drain(List<T> batch, int limit) {
        while (!ready.isEmpty() && batch.size() < limit) batch.add(ready.removeFirst());
    }
}
