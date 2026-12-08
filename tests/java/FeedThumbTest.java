package com.local.litereader.perf;

public final class FeedThumbTest {
    public static void main(String[] args) {
        var thumb = FeedThumb.measure(1100, 9000, 20, 40);
        equal(0, thumb.scrollForCenter(-20), "drag before top cannot overscroll");
        equal(9000, thumb.scrollForCenter(1200), "drag below bottom reaches end");
        equal(4500, thumb.scrollForCenter(550), "middle thumb centers content");
        equal(4500, thumb.scrollForThumbStart(thumb.startForScroll(4500)), "grabbed thumb uses delta, does not jump");
        var dense = FeedThumb.measure(1000, 9_000_000, 20, 42);
        equal(42, (int) dense.length, "large lists keep a grabbable thumb");
        if (FeedThumb.measure(900, 0, 20, 40).visible()) throw new AssertionError("no thumb for content that fits");
        equal(346, FeedThumb.gutterStart(360, 0, 14), "only the last 14px are reserved on a mdpi phone");
        equal(353, (int) FeedThumb.gutterCenter(360, 0, 14), "thumb centered in reserved gap");
        if (FeedThumb.hitsGutter(360, 0, 14, 345.9f)) throw new AssertionError("touch on the card stolen");
        if (!FeedThumb.hitsGutter(360, 0, 14, 353)) throw new AssertionError("center of gutter not draggable");
        if (FeedThumb.hitsGutter(360, 5, 14, 359)) throw new AssertionError("original right padding stolen");
        if (FeedThumb.hitsGutter(360, 0, 0, 359)) throw new AssertionError("non-home gesture intercepted");
        System.out.println("PASS homepage thumb: real range, dragging, clamping, minimum size and isolated gutter");
    }

    private static void equal(int expected, int actual, String why) {
        if (Math.abs((long)expected - actual) > 1)
            throw new AssertionError(why + " expected=" + expected + " actual=" + actual);
    }
}
