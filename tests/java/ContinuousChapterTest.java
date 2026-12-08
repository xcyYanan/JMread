package com.local.litereader.perf;

import java.util.BitSet;

public final class ContinuousChapterTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public static void main(String[] args) {
        int total = 1003;
        var stationary = new PageGroupPlan(total, 6);
        stationary.focus(0, 1); // the only viewport signal
        var seen = drain(stationary, 6, total, -1);
        check(seen.cardinality() == total, "without scrolling expected " + total + " pages; loaded " + seen.cardinality());
        check(stationary.done(total - 1), "last partial group was loaded");

        var jump = new PageGroupPlan(402, 6);
        jump.focus(0, 1);
        var first = jump.next(0);
        jump.finish(first, true, true);
        var held = jump.next(1);
        jump.focus(334, 1);
        var visible = jump.next(0);
        check(visible.page == 334 && jump.inFlight(held.page) == held, "visible far page first without resetting active work");
        jump.finish(visible, true, true);
        jump.finish(held, true, true);
        var afterJump = drain(jump, 6, 402, -1);
        check(afterJump.cardinality() == 399 && jump.done(1), "far viewport did not skip work earlier in the chapter");

        var failed = new PageGroupPlan(352, 6);
        failed.focus(0, 1);
        var good = drain(failed, 6, 352, 3);
        check(good.cardinality() == 351 && failed.exhausted(3) && failed.done(351), "bad image cannot stall later groups");
        var single = new PageGroupPlan(161, 1);
        single.focus(0, 1);
        check(drain(single, 1, 161, -1).cardinality() == 161, "single-route fallback still advances");
        System.out.println("PASS stationary 1003 pages, visible priority, in-flight preservation, exhausted page and single route");
    }

    private static BitSet drain(PageGroupPlan plan, int lanes, int total, int failed) {
        var seen = new BitSet();
        for (int turns = 0; turns <= total + lanes; ++turns) {
            boolean work = false;
            for (int lane = 0; lane < lanes; ++lane) {
                var job = plan.next(lane);
                if (job == null) continue;
                check(job.page >= 0 && job.page < total && !seen.get(job.page), "invalid or repeated claim " + job.page);
                work = true;
                boolean success = job.page != failed;
                if (success) seen.set(job.page);
                plan.finish(job, success, true);
            }
            if (!work) return seen;
        }
        throw new AssertionError("work never stopped");
    }
}
