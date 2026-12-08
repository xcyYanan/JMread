package com.local.litereader.perf;

import java.io.IOException;
import java.util.List;

public final class DailyPolicyTest {
    private static final String TODAY = "2026-342", YESTERDAY = "2026-341";
    private static final class Fixture implements DailyPolicy.Source<String> {
        String day = "", savedDay = "";
        List<String> previous = List.of(), daily = List.of(), saved = List.of(), lastChecked = List.of();
        int fresh, monthlyCalls, memoReads, writes, clears;
        boolean failed;
        public DailyPolicy.Snapshot<String> previous() {
            return new DailyPolicy.Snapshot<>(day, previous);
        }
        public List<String> fresh() throws IOException {
            fresh++;
            if (failed) throw new IOException("fixture network error");
            return daily;
        }
        // Intentionally available extras: if an old policy calls these, a test must fail.
        public List<String> monthly() { monthlyCalls++; return List.of("must not show live month"); }
        public List<String> previousMonthly() { memoReads++; return List.of("must not show cached month"); }
        public List<String> visible(List<String> rows) {
            lastChecked = List.copyOf(rows);
            return rows.stream().filter(s -> !s.startsWith("blocked")).collect(java.util.stream.Collectors.toList());
        }
        public void save(String freshDay, List<String> rows) {
            writes++;
            savedDay = freshDay;
            saved = List.copyOf(rows);
        }
        public void clear(String requestDay) {
            if (!requestDay.equals(TODAY)) throw new AssertionError("must not touch other date");
            clears++;
            if (requestDay.equals(day)) previous = List.of();
        }
    }
    private static void check(boolean expression, String test) {
        if (!expression) throw new AssertionError(test);
    }
    public static void main(String[] args) {
        var f = new Fixture();
        f.day = TODAY;
        f.previous = List.of("older today");
        f.daily = List.of("fresh", "blocked this");
        var r = DailyPolicy.load(true, TODAY, f);
        check(f.fresh == 1 && r.raw == 2 && r.visible == 1
                && r.outcome == DailyPolicy.Outcome.READY && r.display == DailyPolicy.Display.DAILY
                && f.writes == 1 && f.saved.equals(List.of("fresh")) && f.savedDay.equals(TODAY),
                "manual ignores populated same-day cache, only saves filtered real Daily");
        f = new Fixture();
        r = DailyPolicy.load(false, TODAY, f);
        check(f.fresh == 1 && f.monthlyCalls == 0 && f.memoReads == 0 && f.writes == 0
                && r.outcome == DailyPolicy.Outcome.EMPTY && r.display == DailyPolicy.Display.NONE && r.cards.isEmpty(),
                "empty Daily never fetches or reads Monthly, even when both are available");
        f = new Fixture();
        f.day = TODAY;
        f.previous = List.of("still good", "blocked cached");
        r = DailyPolicy.load(false, TODAY, f);
        check(f.fresh == 0 && f.writes == 0 && r.outcome == DailyPolicy.Outcome.CACHED
                && r.display == DailyPolicy.Display.CACHED && r.cards.equals(List.of("still good")), "auto uses verified same-day Daily");
        f = new Fixture();
        f.day = YESTERDAY;
        f.previous = List.of("yesterday real Daily");
        r = DailyPolicy.load(false, TODAY, f);
        check(f.fresh == 1 && f.lastChecked.isEmpty() && r.outcome == DailyPolicy.Outcome.EMPTY
                && r.cards.isEmpty(), "an empty Daily never reaches for yesterday");
        f = new Fixture();
        f.day = TODAY;
        f.previous = List.of("same day earlier");
        r = DailyPolicy.load(true, TODAY, f);
        check(r.outcome == DailyPolicy.Outcome.EMPTY && r.cards.isEmpty() && f.clears == 1 && f.writes == 0
                && f.previous.isEmpty(), "successful empty supersedes and invalidates same-day cache");
        r = DailyPolicy.load(false, TODAY, f);
        check(r.outcome == DailyPolicy.Outcome.EMPTY && f.fresh == 2 && r.cards.isEmpty(),
                "reopening does not resurrect superseded same-day cache");
        f = new Fixture();
        f.day = TODAY;
        f.previous = List.of("same day earlier");
        f.daily = List.of("blocked new");
        r = DailyPolicy.load(true, TODAY, f);
        check(r.outcome == DailyPolicy.Outcome.FILTERED && r.cards.isEmpty() && r.raw == 1 && r.visible == 0
                && f.writes == 0 && f.clears == 1 && f.monthlyCalls == 0, "screened-out Daily is not an empty server response");
        f = new Fixture();
        f.failed = true;
        f.day = TODAY;
        f.previous = List.of("today good", "blocked cached");
        r = DailyPolicy.load(true, TODAY, f);
        check(r.outcome == DailyPolicy.Outcome.NETWORK_ERROR && r.raw == -1 && r.visible == 0
                && r.display == DailyPolicy.Display.SAME_DAY && r.cards.equals(List.of("today good")) && f.writes == 0 && f.clears == 0 && f.monthlyCalls == 0,
                "failed refresh may preserve verified true same-day Daily only");
        f = new Fixture();
        f.failed = true;
        f.day = YESTERDAY;
        f.previous = List.of("yesterday good");
        r = DailyPolicy.load(true, TODAY, f);
        check(r.outcome == DailyPolicy.Outcome.NETWORK_ERROR && r.cards.isEmpty() && f.lastChecked.isEmpty()
                && f.monthlyCalls == 0 && f.memoReads == 0, "failure never falls back to a different day or Monthly");
        f = new Fixture();
        f.failed = true;
        f.day = TODAY;
        f.previous = List.of("blocked cached");
        r = DailyPolicy.load(true, TODAY, f);
        check(r.outcome == DailyPolicy.Outcome.NETWORK_ERROR && r.cards.isEmpty()
                && f.lastChecked.equals(f.previous), "same-day Daily still obeys current filters");
        f = new Fixture();
        f.daily = null;
        r = DailyPolicy.load(true, TODAY, f);
        check(r.outcome == DailyPolicy.Outcome.NETWORK_ERROR && r.cards.isEmpty() && f.clears == 0,
                "missing payload is failure, not a confirmed empty list");
        String stamp = DailyPolicy.dayStamp(TODAY, 25L);
        check(DailyPolicy.hasSameDayStamp(stamp, TODAY) && !DailyPolicy.hasSameDayStamp(stamp, YESTERDAY)
                && !DailyPolicy.hasSameDayStamp(DailyPolicy.dayStamp(YESTERDAY, 26L), TODAY)
                && !DailyPolicy.hasSameDayStamp("today-1000000", TODAY)
                && !DailyPolicy.hasSameDayStamp("month-1200000", TODAY)
                && !DailyPolicy.hasSameDayStamp(null, TODAY),
                "UI provenance grants same-day only, not Monthly, previous Daily or legacy stamps");
        System.out.println("PASS 12 strict Daily response/cache/provenance scenarios");
    }
}
