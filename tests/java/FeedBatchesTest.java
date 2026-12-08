package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.List;

public final class FeedBatchesTest {
    private static List<String> range(int lo, int hi) {
        var rows = new ArrayList<String>();
        for (int i = lo; i <= hi; i++) rows.add(String.valueOf(i));
        return rows;
    }
    private static void eq(Object want, Object seen) {
        if (!want.equals(seen)) throw new AssertionError("wanted=" + want + ", actual=" + seen);
    }
    private static List<String> blockedTail(List<String> rows) {
        var accepted = new ArrayList<>(rows);
        accepted.removeAll(range(66, 80));
        return accepted;
    }
    public static void main(String[] args) {
        var feed = new FeedBatches<String>(id -> id);
        eq(1, feed.nextPage());
        eq(true, feed.receive(1, 80, range(1, 80), range(1, 80), false));
        eq(range(1, 50), feed.take(FeedBatches.INITIAL, rows -> rows));
        eq(30, feed.buffered());
        eq(range(51, 80), feed.take(FeedBatches.APPEND, rows -> rows));
        eq(2, feed.nextPage()); // No network call was needed for the first tail gesture.
        eq(true, feed.receive(2, 80, range(81, 160), range(81, 160), false));
        eq(range(81, 110), feed.take(FeedBatches.APPEND, rows -> rows));
        eq(50, feed.buffered());

        var filtered = new FeedBatches<String>(id -> id);
        filtered.receive(1, 80, range(1, 80), range(1, 80), false);
        eq(50, filtered.take(FeedBatches.INITIAL, rows -> rows).size());
        var first = filtered.take(FeedBatches.APPEND, FeedBatchesTest::blockedTail);
        eq(range(51, 65), first);
        filtered.receive(2, 160, range(60, 139), range(66, 139), false);
        eq(range(81, 95), filtered.take(FeedBatches.APPEND - first.size(), FeedBatchesTest::blockedTail));
        eq(44, filtered.buffered());
        filtered.receive(3, -1, range(60, 139), range(60, 139), false);
        eq(0, filtered.nextPage());
        eq(true, filtered.more()); // A real/replayed end does not remove already buffered cards.
        eq(range(96, 125), filtered.take(FeedBatches.APPEND, rows -> rows));
        eq(range(126, 139), filtered.take(FeedBatches.APPEND, rows -> rows));
        eq(false, filtered.more());

        var failed = new FeedBatches<String>(id -> id);
        failed.receive(1, -1, range(1, 55), range(1, 55), false);
        failed.take(FeedBatches.INITIAL, rows -> rows);
        eq(range(51, 55), failed.take(FeedBatches.APPEND, rows -> rows));
        eq(2, failed.nextPage()); // Transport failure does not advance the cursor or discard painted rows.
        failed.receive(2, -1, List.of(), List.of(), false);
        eq(false, failed.more());
        System.out.println("PASS 50/80/110 batch edges, cache-first drain, cross-page top-up, dedup/filter/retry and terminal buffer");
    }
}
