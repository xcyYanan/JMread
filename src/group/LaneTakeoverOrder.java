package com.local.litereader.perf;

import java.util.Arrays;

/** Session/network-local temporary rank adjustment, independent of the cross-screen slot budget. */
final class LaneTakeoverOrder {
    private final long[] deferredUntil, lastSuccess;
    LaneTakeoverOrder(int count) {
        deferredUntil = new long[count];
        lastSuccess = new long[count];
        Arrays.fill(lastSuccess, -1);
    }
    boolean deferred(int lane, long now) { return now < deferredUntil[lane]; }
    void defer(int lane, long now) { deferredUntil[lane] = now + 7_000; }
    void success(int lane, long now) { lastSuccess[lane] = now; }
    boolean proven(int lane, long now) { return lastSuccess[lane] >= 0 && now - lastSuccess[lane] < 12_000; }

    int[] last(int[] ranked, long now) {
        int count = 0;
        for (int lane : ranked) if (deferred(lane, now)) ++count;
        if (count == 0 || count == ranked.length) return ranked;
        int[] result = new int[ranked.length];
        int good = 0, slow = ranked.length - count;
        for (int lane : ranked) result[deferred(lane, now) ? slow++ : good++] = lane;
        return result;
    }
}
