package com.local.litereader.perf;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

public final class DailyTransientEmptyTest {
    private static final String TODAY = "2026-342", YESTERDAY = "2026-341";

    private static final class Source implements DailyPolicy.Source<String> {
        String savedDay = TODAY;
        List<String> saved = List.of("daily-14", "blocked-old"), response = List.of();
        int calls, clears, writes;
        boolean fail;

        public DailyPolicy.Snapshot<String> previous() { return new DailyPolicy.Snapshot<>(savedDay, saved); }
        public List<String> fresh() throws IOException {
            calls++;
            if (fail) throw new IOException("fixture offline");
            return response;
        }
        public List<String> visible(List<String> rows) {
            return rows.stream().filter(s -> !s.startsWith("blocked")).collect(Collectors.toList());
        }
        public void save(String day, List<String> rows) { writes++; savedDay = day; saved = List.copyOf(rows); }
        public void clear(String day) { clears++; if (day.equals(savedDay)) saved = List.of(); }
    }

    private static void eq(Object actual, Object expected) {
        if (!expected.equals(actual)) throw new AssertionError("wanted " + expected + " but got " + actual);
    }

    private static DailyPolicy.Result<String> feed(Source source) {
        return DailyPolicy.load(true, TODAY, source, true);
    }

    public static void main(String[] args) {
        var source = new Source();
        var first = feed(source);
        eq(first.outcome, DailyPolicy.Outcome.EMPTY);
        eq(first.raw, 0);
        eq(first.visible, 0);
        eq(first.display, DailyPolicy.Display.SAME_DAY);
        eq(first.cards, List.of("daily-14"));
        eq(source.calls, 1);
        eq(source.clears, 0);
        eq(source.writes, 0);
        eq(DailyPolicy.load(false, TODAY, source).cards, List.of("daily-14"));
        source.response = List.of("daily-99", "blocked-new");
        eq(feed(source).cards, List.of("daily-99"));
        eq(source.saved, List.of("daily-99"));
        eq(source.calls, 2);

        source = new Source();
        source.savedDay = YESTERDAY;
        eq(feed(source).display, DailyPolicy.Display.NONE);
        eq(source.saved, List.of("daily-14", "blocked-old"));
        source.savedDay = TODAY;
        source.saved = List.of("blocked-old");
        eq(feed(source).display, DailyPolicy.Display.NONE);

        source = new Source();
        source.response = List.of("blocked-new");
        var filtered = feed(source);
        eq(filtered.outcome, DailyPolicy.Outcome.FILTERED);
        eq(filtered.cards, List.of());
        eq(source.clears, 1);
        source = new Source();
        source.fail = true;
        var offline = feed(source);
        eq(offline.outcome, DailyPolicy.Outcome.NETWORK_ERROR);
        eq(offline.cards, List.of("daily-14"));
        eq(source.clears, 0);
        System.out.println("PASS transient empty retains verified same-day rows; recovery, day/filter and network isolation");
    }
}
