package com.local.litereader.perf;

public final class FeedTouchTest {
    private static void want(EdgeGesture.Action expected, float dx, float dy, boolean beganTop, boolean top, boolean bottom) {
        var actual = EdgeGesture.action(dx, dy, 62, beganTop, top, bottom);
        if (expected != actual) throw new AssertionError("expected " + expected + ", got " + actual);
    }
    public static void main(String[] args) {
        want(EdgeGesture.Action.REFRESH, 7, 125, true, true, false);
        want(EdgeGesture.Action.REFRESH, 7, 125, true, true, true);
        want(EdgeGesture.Action.MORE, 6, -100, false, false, true);
        want(EdgeGesture.Action.NONE, 6, -100, false, false, false);
        want(EdgeGesture.Action.NONE, 6, 100, false, true, false);
        want(EdgeGesture.Action.NONE, 6, 100, true, false, false);
        want(EdgeGesture.Action.NONE, 6, 29, true, true, true);
        want(EdgeGesture.Action.NONE, 200, 125, true, true, false);
        var crossing = new EdgeGesture.Sequence(100, 140, false);
        crossing.afterMove(101, 171, 48, 25, 8); // Native scroll has moved, but hasn't reached the top.
        crossing.afterMove(102, 205, 25, 0, 8);  // Only 9px remains after crossing the edge.
        if (crossing.pullReady(103, 240, 62, true)) throw new AssertionError("pre-top movement counted as a pull");
        if (!crossing.pullReady(104, 264, 62, true)) throw new AssertionError("continued pull from the top was lost");
        if (crossing.pullReady(104, 264, 62, false)) throw new AssertionError("pull fired while not at the top");
        var oneMove = new EdgeGesture.Sequence(100, 100, false);
        oneMove.afterMove(100, 180, 24, 0, 8); // Offset and first native touch slop both consume distance.
        if (oneMove.pullReady(100, 192, 62, true)) throw new AssertionError("native touch slop was counted as overscroll");
        if (!oneMove.pullReady(100, 196, 62, true)) throw new AssertionError("coarse single move cannot refresh");
        var shortList = new EdgeGesture.Sequence(100, 140, true);
        if (!shortList.upward(102, 128, 8) || !EdgeGesture.nearTail(0, 0, 8))
            throw new AssertionError("an upward swipe on non-scrollable content must reach the tail");
        if (shortList.upward(140, 128, 8)) throw new AssertionError("horizontal swipe paged a short list");
        if (!EdgeGesture.nearTail(992, 1000, 8) || EdgeGesture.nearTail(980, 1000, 8))
            throw new AssertionError("near-edge footer detection is too early or too strict");
        var epoch = new RequestEpoch();
        long page = epoch.begin(), refresh = epoch.begin();
        if (epoch.current(page) || !epoch.current(refresh)) throw new AssertionError("old page accepted after refresh");
        epoch.invalidate();
        if (epoch.current(refresh)) throw new AssertionError("invalidated request accepted");
        System.out.println("PASS recommendation/search edges and stale request tokens");
    }
}
