package com.local.litereader.perf;

import java.util.HashSet;

public final class HeadFirstLanesTest {
    public static void main(String[] args) {
        var plan = new PageGroupPlan(1000, 6);
        plan.focus(0, 1);
        plan.seek(599, 1); // a stale deep-seek signal must not change head mode
        var pages = new HashSet<Integer>();
        for (int lane = 0; lane < 6; lane++) {
            var claim = plan.next(lane);
            if (claim == null || claim.page != lane * 5)
                throw new AssertionError("lane=" + lane + " expected p" + (lane * 5 + 1)
                        + " without waiting for any earlier network response; got "
                        + (claim == null ? "none" : claim.page + 1));
            pages.add(claim.page);
        }
        if (pages.size() != 6) throw new AssertionError("Six distinct opening groups required");
        System.out.println("PASS six independent opening groups from p1, p6, p11, p16, p21, p26; no seek-response gate");
    }
}
