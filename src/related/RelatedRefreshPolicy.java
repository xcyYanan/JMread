package com.local.litereader.perf;

final class RelatedRefreshPolicy {
    static boolean retain(boolean refresh, int freshReplies, boolean partialFailure, boolean noRows) {
        return refresh && (freshReplies == 0 || (noRows && partialFailure));
    }

    static boolean pull(float dx, float dy, float threshold, boolean inRefreshStrip) {
        return EdgeGesture.action(dx, dy, threshold, inRefreshStrip, inRefreshStrip, false)
                == EdgeGesture.Action.REFRESH;
    }
}
