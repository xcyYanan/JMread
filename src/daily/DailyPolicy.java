package com.local.litereader.perf;

import java.util.Collections;
import java.util.List;

/** A Daily request can yield only results sourced from the observed local day. */
final class DailyPolicy {
    static final String CACHE_KEY = "daily_recommendation_verified_v2";

    private DailyPolicy() { }

    enum Outcome { READY, CACHED, EMPTY, FILTERED, NETWORK_ERROR }
    enum Display { DAILY, CACHED, SAME_DAY, NONE }

    interface Source<T> {
        Snapshot<T> previous();
        List<T> fresh() throws Exception;
        List<T> visible(List<T> rows);
        void save(String day, List<T> checkedRows);
        void clear(String day);
    }

    static final class Snapshot<T> {
        final String day;
        final List<T> rows;
        Snapshot(String day, List<T> rows) { this.day = day; this.rows = rows; }
    }

    static final class Result<T> {
        final Outcome outcome;
        final Display display;
        final List<T> cards;
        final int raw, visible;
        Result(Outcome outcome, Display display, List<T> cards, int raw, int visible) {
            this.outcome = outcome;
            this.display = display;
            this.cards = cards;
            this.raw = raw;
            this.visible = visible;
        }
    }

    static String dayStamp(String day, long nonce) { return "today-" + day + "@" + nonce; }

    static boolean hasSameDayStamp(Object value, String day) {
        return value instanceof String && ((String) value).startsWith("today-" + day + "@");
    }

    private static <T> List<T> safeSameDay(String day, Source<T> source) {
        var saved = source.previous();
        return day.equals(saved.day) && !saved.rows.isEmpty()
                ? source.visible(saved.rows) : Collections.emptyList();
    }

    static <T> Result<T> load(boolean forced, String day, Source<T> source) {
        return load(forced, day, source, false);
    }

    static <T> Result<T> load(boolean forced, String day, Source<T> source, boolean preserveEmpty) {
        if (!forced) {
            var cached = safeSameDay(day, source);
            if (!cached.isEmpty()) return new Result<>(Outcome.CACHED, Display.CACHED, cached, cached.size(), cached.size());
        }
        List<T> rows;
        try {
            rows = source.fresh();
            if (rows == null) throw new IllegalStateException("Missing Daily payload");
        } catch (Exception unavailable) {
            // Failure is not evidence of an empty feed. Preserve only genuine results already captured today.
            var cached = safeSameDay(day, source);
            return new Result<>(Outcome.NETWORK_ERROR, cached.isEmpty() ? Display.NONE : Display.SAME_DAY, cached, -1, 0);
        }
        var safe = rows.isEmpty() ? Collections.<T>emptyList() : source.visible(rows);
        if (safe.isEmpty()) {
            if (rows.isEmpty() && preserveEmpty) {
                var cached = safeSameDay(day, source);
                return new Result<>(Outcome.EMPTY, cached.isEmpty() ? Display.NONE : Display.SAME_DAY, cached, 0, 0);
            }
            // The server replied; don't revive earlier cards if the pane is opened again today.
            source.clear(day);
            return new Result<>(rows.isEmpty() ? Outcome.EMPTY : Outcome.FILTERED,
                    Display.NONE, Collections.emptyList(), rows.size(), 0);
        }
        source.save(day, safe);
        return new Result<>(Outcome.READY, Display.DAILY, safe, rows.size(), safe.size());
    }
}
