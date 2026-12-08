package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Cursor for one ranked feed. Neither upstream estimates nor visible counts close a page. */
public final class FeedCursor {
    private int page = 2;
    private final Set<String> painted = new HashSet<>();
    private final Set<Set<String>> rawPages = new HashSet<>();

    FeedCursor() { page = 1; }
    FeedCursor(int firstRaw, int upstreamTotal) {
        if (firstRaw == 0) page = 0;
    }

    int nextPage() { return page; }

    boolean receive(int expectedPage, int raw, int upstreamTotal) {
        return receive(expectedPage, raw, upstreamTotal, false);
    }

    boolean receive(int expectedPage, int raw, int upstreamTotal, boolean repeated) {
        if (expectedPage <= 0 || expectedPage != nextPage()) return false;
        page = raw == 0 || repeated || page == Integer.MAX_VALUE ? 0 : page + 1;
        return true;
    }

    <T> boolean observe(List<T> rows, Function<T, String> key) {
        var ids = new HashSet<String>();
        for (T row : rows) {
            if (row == null) continue;
            String id = key.apply(row);
            if (!id.isEmpty()) ids.add(id);
        }
        return !ids.isEmpty() && !rawPages.add(ids);
    }

    <T> ArrayList<T> unique(List<T> rows, Function<T, String> key) {
        var unique = new HashSet<String>();
        var result = new ArrayList<T>();
        for (T row : rows) {
            if (row == null) continue;
            String id = key.apply(row);
            if (!id.isEmpty() && !painted.contains(id) && unique.add(id)) result.add(row);
        }
        return result;
    }

    <T> void credit(List<T> rows, Function<T, String> key) {
        for (T row : rows) if (row != null) painted.add(key.apply(row));
    }

    /** Raw total can be absent; the legacy search fallback to the current page size is not a total. */
    public static int upstreamTotal(Object value) {
        if (!(value instanceof Number) && !(value instanceof String)) return -1;
        try {
            double number = Double.parseDouble(value.toString());
            return number >= 0 && number <= Integer.MAX_VALUE && number == (int) number ? (int) number : -1;
        } catch (NumberFormatException invalid) { return -1; }
    }
}

