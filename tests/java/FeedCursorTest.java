package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.List;

public final class FeedCursorTest {
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        var counted = new FeedCursor(80, 225);
        eq(2, counted.nextPage());
        if (!counted.receive(2, 80, 225)) throw new AssertionError("second page rejected");
        eq(3, counted.nextPage());
        if (counted.receive(2, 80, 225)) throw new AssertionError("stale page consumed twice");
        eq(3, counted.nextPage());
        counted.receive(3, 65, -1); // Missing later total does not discard a known total.
        eq(4, counted.nextPage()); // The count may be estimated or stale; only a real empty/replayed page closes this feed.
        counted.receive(4, 0, 225);
        eq(0, counted.nextPage());

        var unknown = new FeedCursor(80, -1);
        int count = 80;
        for (int page = 2; page <= 25; page++) {
            eq(page, unknown.nextPage());
            unknown.receive(page, 80, -1);
            count += 80;
        }
        eq(2000, count);
        unknown.receive(26, 0, -1);
        eq(0, unknown.nextPage());
        eq(2, new FeedCursor(80, 80).nextPage());
        eq(0, new FeedCursor(0, 150).nextPage());
        eq(2, new FeedCursor(80, 0).nextPage()); // Contradictory total with a nonempty first page.
        eq(2, new FeedCursor(5, -1).nextPage()); // Legacy snapshots only supply a lower bound.

        var rows = new FeedCursor(5, 100);
        rows.credit(List.of("17", "99"), value -> value);
        eq(new ArrayList<>(List.of("18", "19")), rows.unique(List.of("99", "18", "", "18", "19", "17"), value -> value));
        eq(new ArrayList<>(List.of("18")), rows.unique(List.of("18"), value -> value)); // Candidate not yet rendered.
        rows.credit(List.of("18"), value -> value);
        eq(new ArrayList<>(), rows.unique(List.of("18"), value -> value));

        var replay = new FeedCursor(2, -1);
        replay.observe(List.of("17", "99"), value -> value);
        eq(false, replay.observe(List.of("99", "18"), value -> value));
        eq(false, replay.observe(List.of("17", "18"), value -> value)); // novel page composed of overlapping records
        replay.receive(2, 2, -1, false); // No requirement for any checked rows to have rendered.
        eq(3, replay.nextPage());
        eq(true, replay.observe(List.of("99", "17"), value -> value));
        replay.receive(3, 2, -1, true);
        eq(0, replay.nextPage());
        eq(false, replay.observe(List.of(""), value -> value));
        eq(225, FeedCursor.upstreamTotal("225"));
        eq(225, FeedCursor.upstreamTotal(225));
        eq(225, FeedCursor.upstreamTotal("225.0"));
        eq(-1, FeedCursor.upstreamTotal(null));
        eq(-1, FeedCursor.upstreamTotal(""));
        eq(-1, FeedCursor.upstreamTotal("NaN"));
        eq(-1, FeedCursor.upstreamTotal("Infinity"));
        eq(-1, FeedCursor.upstreamTotal("1.5"));
        eq(-1, FeedCursor.upstreamTotal("-3"));
        eq(-1, FeedCursor.upstreamTotal("2147483648"));
        eq(1, new FeedCursor().nextPage());
        System.out.println("PASS feed cursor: misleading/missing totals, real empty pages, stale responses, 2,000 rows, exact replay and ID dedup");
    }
}

