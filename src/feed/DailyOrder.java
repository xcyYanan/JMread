package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/** Presentation state for genuine, filter-approved cards from one local day's ranking. */
final class DailyOrder {
    enum Change { RANKED, ROTATED, UNCHANGED }

    static final class State {
        final String day;
        final List<String> ids;
        final int offset;
        State(String day, List<String> ids, int offset) {
            this.day = day; this.ids = ids; this.offset = offset;
        }
    }

    static final class Presentation<T> {
        final List<T> rows;
        final State state;
        final Change change;
        Presentation(List<T> rows, State state, Change change) {
            this.rows = rows; this.state = state; this.change = change;
        }
    }

    private DailyOrder() { }

    static <T> Presentation<T> arrange(String day, State previous, List<T> ranked,
                                       Function<T, String> key, boolean manual) {
        var ids = new ArrayList<String>(ranked.size());
        for (T card : ranked) ids.add(key.apply(card));
        boolean same = previous != null && day.equals(previous.day) && previous.ids.equals(ids);
        int offset = same ? previous.offset : 0;
        Change change = Change.RANKED;
        if (manual && same) {
            if (ids.size() < 2) {
                change = Change.UNCHANGED;
            } else {
                offset = (offset + step(ids.size())) % ids.size();
                change = Change.ROTATED;
            }
        }
        List<T> rows = ranked;
        if (offset != 0) {
            rows = new ArrayList<>(ranked);
            Collections.rotate(rows, -offset);
        }
        return new Presentation<>(rows, new State(day, ids, offset), change);
    }

    private static int step(int size) {
        // Advance multiple positions where possible, letting every item lead before the cycle wraps.
        int stride = Math.min(FeedBatches.APPEND, Math.min(size - 1, size / 2 + 1));
        while (gcd(stride, size) != 1) stride--;
        return stride;
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int remainder = a % b;
            a = b;
            b = remainder;
        }
        return a;
    }
}
