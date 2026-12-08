package com.local.litereader.perf;

import java.util.Arrays;

/** Stable default assignments for a rolling group window; transfers remain in PageGroupPlan. */
final class RollingGroupReservations {
    private final int lanes, perLane, totalGroups;
    private final int[] owner, later;
    private int lower = 0, upper = 0, base = 0;

    RollingGroupReservations(int lanes, int perLane, int totalGroups) {
        this.lanes = lanes; this.perLane = perLane; this.totalGroups = totalGroups;
        owner = new int[lanes * perLane];
        later = new int[lanes];
        Arrays.fill(owner, -1);
        Arrays.fill(later, -1);
    }

    int size() { return owner.length; }
    int end() { return upper; }
    int owner(int group) { return group < lower || group >= upper ? -1 : owner[group % owner.length]; }
    int later(int lane) { return later[lane]; }
    void clearLater(int lane) { later[lane] = -1; }

    void focus(int first) {
        int end = Math.min(totalGroups, first + owner.length);
        if (first >= upper || end <= lower) base = first;
        var next = new int[owner.length];
        var count = new int[lanes];
        Arrays.fill(next, -1);
        for (int g = first; g < end; ++g) {
            int old = owner(g);
            if (old >= 0) {
                next[g % owner.length] = old;
                ++count[old];
            }
        }
        for (int g = first; g < end; ++g) {
            int slot = g % owner.length;
            if (next[slot] >= 0) continue;
            int lane = Math.floorMod(g - base, lanes);
            while (count[lane] >= perLane) lane = (lane + 1) % lanes;
            next[slot] = lane;
            ++count[lane];
        }
        lower = first; upper = end;
        System.arraycopy(next, 0, owner, 0, owner.length);
        for (int lane = 0; lane < lanes; ++lane) if (owner(later[lane]) != lane) later[lane] = -1;
    }

    void trade(int near, int far, int fast, int slow) {
        if (owner(near) != slow || owner(far) != fast) return;
        owner[near % owner.length] = fast;
        owner[far % owner.length] = slow;
        if (later[fast] == far) later[fast] = -1;
        later[slow] = far;
    }
}
