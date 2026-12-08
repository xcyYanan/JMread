package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;

public final class DailyOrderTest {
    private static final String TODAY = "2026-342", TOMORROW = "2026-343";
    private static List<String> range(int first, int last) {
        var result = new ArrayList<String>();
        for (int i = first; i <= last; i++) result.add(Integer.toString(i));
        return result;
    }
    private static void require(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
    private static DailyOrder.Presentation<String> arrange(String day, DailyOrder.State before, List<String> ranked, boolean manual) {
        return DailyOrder.arrange(day, before, ranked, Function.identity(), manual);
    }
    private static List<String> firstBatch(List<String> raw, DailyOrder.Presentation<String> ordered) {
        var rows = new FeedBatches<String>(raw.size(), raw.size(), raw, ordered.rows, Function.identity());
        var first = rows.take(FeedBatches.INITIAL, batch -> batch);
        var second = rows.take(FeedBatches.APPEND, batch -> batch);
        require(first.size() == 50 && second.size() == 30 && rows.buffered() == 0 && rows.nextPage() == 2,
                "rotation preserves 50/30 batches and the original network cursor");
        rows.receive(2, raw.size(), List.of(), List.of(), false);
        require(!rows.more(), "empty network page terminates as before");
        var distinct = new HashSet<>(first);
        distinct.addAll(second);
        require(distinct.size() == 80 && distinct.equals(new HashSet<>(raw)), "all 80 Daily IDs rendered once, no invented IDs");
        return first;
    }
    public static void main(String[] args) {
        var feed = range(1, 12);
        var first = arrange(TODAY, null, feed, false);
        require(first.rows.equals(feed), "first impression keeps ranked order");
        var second = arrange(TODAY, first.state, feed, true);
        require(second.change == DailyOrder.Change.ROTATED && !second.rows.equals(first.rows),
                "same 12 genuine Daily cards from fresh request must visibly change order");
        require(new HashSet<>(second.rows).equals(new HashSet<>(feed)), "same-day rotation cannot introduce any ID");
        var auto = arrange(TODAY, second.state, feed, false);
        require(auto.rows.equals(second.rows), "repaint using same-day cache doesn't advance rotation");
        var seen = new HashSet<String>();
        var presentation = first;
        for (int i = 0; i < feed.size(); i++) {
            require(seen.add(presentation.rows.get(0)), "every Daily card should reach the front before wrapping, step " + i);
            presentation = arrange(TODAY, presentation.state, feed, true);
        }
        require(presentation.rows.equals(first.rows), "cycle wraps to original order");

        var full = range(1, 80);
        var unrotated = arrange(TODAY, null, full, false);
        var rotated = arrange(TODAY, unrotated.state, full, true);
        var firstSet = new HashSet<>(firstBatch(full, unrotated));
        require(firstBatch(full, rotated).stream().filter(id -> !firstSet.contains(id)).count() >= 20,
                "an unchanged larger Daily page shows previously hidden real works in its first batch");
        var updated = range(21, 100);
        var networkChange = arrange(TODAY, rotated.state, updated, true);
        require(networkChange.rows.equals(updated), "new upstream ranking takes priority over an existing rotation");
        require(arrange(TOMORROW, rotated.state, full, true).rows.equals(full), "rollover does not carry rotation to next day");

        var single = arrange(TODAY, null, List.of("solo"), false);
        var sameSingle = arrange(TODAY, single.state, List.of("solo"), true);
        require(sameSingle.change == DailyOrder.Change.UNCHANGED && sameSingle.rows.equals(single.rows),
                "one genuine card must remain unchanged, no simulated diversity");
        System.out.println("PASS authentic rotation, no change correctly flagged, 50/30 caps and new day/feed reset");
    }
}
