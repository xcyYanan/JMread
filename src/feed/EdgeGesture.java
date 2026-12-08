package com.local.litereader.perf;

/** Distinguish a real vertical edge gesture from taps, horizontal gestures, and drags from mid-list. */
final class EdgeGesture {
    enum Action { NONE, REFRESH, MORE }
    static Action action(float dx, float dy, float threshold, boolean startedAtTop,
                         boolean stillAtTop, boolean atBottom) {
        if (Math.abs(dy) < threshold || Math.abs(dy) <= Math.abs(dx) * 1.25f) return Action.NONE;
        if (dy > 0 && startedAtTop && stillAtTop) return Action.REFRESH;
        if (dy < 0 && atBottom) return Action.MORE;
        return Action.NONE;
    }

    static boolean nearTail(int offset, int range, int tolerance) {
        return (long) range - Math.max(0, offset) <= tolerance;
    }

    /** Start the refresh distance at the actual edge, not at the beginning of an ordinary scroll. */
    static final class Sequence {
        private final float downX, downY;
        private float lastX, lastY, topX, topY;
        private boolean topAnchor, nativeMoved;

        Sequence(float x, float y, boolean alreadyAtTop) {
            downX = lastX = topX = x;
            downY = lastY = topY = y;
            topAnchor = alreadyAtTop;
        }

        void afterMove(float x, float y, int offsetBefore, int offsetAfter, int touchSlop) {
            if (offsetAfter > 0) {
                topAnchor = false;
            } else if (!topAnchor) {
                // A coarse MOVE can scroll to zero and pull beyond it in one event. Credit only
                // the residual distance after the native position (and initial slop) is spent.
                float dy = Math.max(0, y - lastY);
                int used = Math.max(0, offsetBefore) + (!nativeMoved && offsetBefore > 0 ? touchSlop : 0);
                float residual = Math.max(0, dy - used);
                topY = y - residual;
                topX = dy > 0 ? x - (x - lastX) * residual / dy : x;
                topAnchor = true;
            } else if (y < topY) {
                topX = x;
                topY = y;
            }
            nativeMoved |= offsetBefore != offsetAfter;
            lastX = x;
            lastY = y;
        }

        boolean pullReady(float x, float y, float threshold, boolean atTop) {
            return topAnchor && action(x - topX, y - topY, threshold, true, atTop, false) == Action.REFRESH;
        }

        boolean upward(float x, float y, float threshold) {
            return action(x - downX, y - downY, threshold, false, false, true) == Action.MORE;
        }
    }
}
