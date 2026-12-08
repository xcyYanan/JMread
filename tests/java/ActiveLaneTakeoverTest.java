package com.local.litereader.perf;

import java.util.concurrent.atomic.AtomicLong;

public final class ActiveLaneTakeoverTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    public static void main(String[] args) throws Exception {
        var clock = new AtomicLong(1000);
        var probe = new AdaptiveRoute.Probe(clock::get);
        probe.markWaiting();
        clock.addAndGet(1800);
        check(!probe.handoffSlowTransfer(), "shared-budget queue delay is not a slow download");
        probe.enterSlot();
        clock.addAndGet(400);
        check(!probe.handoffSlowTransfer(), "initial connection gets a reasonable grace period");
        clock.addAndGet(500);
        var aborted = new java.util.concurrent.CountDownLatch(1);
        probe.attach(aborted::countDown);
        check(probe.handoffSlowTransfer() && probe.cancelled(), "stalled active request cancelled before old deadline");
        check(aborted.await(1, java.util.concurrent.TimeUnit.SECONDS), "active transport must actually be disconnected");
        check(!probe.handoffSlowTransfer(), "do not cancel an already stopped leg");

        var finishing = new AdaptiveRoute.Probe(clock::get);
        finishing.enterSlot(); finishing.expected = 100_000;
        finishing.read(90_000); clock.addAndGet(2200);
        check(!finishing.handoffSlowTransfer(), "do not restart an almost-complete image");
        finishing.bodyComplete();
        check(!finishing.handoffSlowTransfer(), "a finished body is never restarted");

        var plan = new PageGroupPlan(182, 6);
        plan.focus(0, 1);
        plan.finish(plan.next(0), true, true);
        var held = plan.next(1);
        check(held.page == 5 && plan.canTakeOver(held, 0), "fast lane eligible for p6");
        plan.requestTakeover(held);
        check(plan.inFlight(5) == held && plan.next(0).page != 5, "no second writer while old transfer has not exited");
        plan.finish(held, false, true);
        var fast = plan.next(2);
        check(fast.page == 5 && fast.replacementFor == 1, "same unfinished page gets priority on another lane");
        check(!plan.canTakeOver(fast, 3), "one proactive takeover per page prevents a retry loop");
        var last = plan.nextDeferred(1);
        check(last != null && last.page >= 25, "demoted route takes a later image");
        plan.finish(fast, true, true);
        check(plan.done(0) && plan.done(5), "completed pages stay ready");

        var routes = new LaneTakeoverOrder(6);
        routes.defer(1, 1000);
        routes.success(0, 1100);
        check(routes.proven(0, 1250) && !routes.proven(1, 1250), "requires a recent healthy transfer for takeover");
        int[] ranked = {1,3,0,5,4,2};
        check(java.util.Arrays.equals(routes.last(ranked, 1250), new int[]{3,0,5,4,2,1}), "slow line moved to end");
        check(java.util.Arrays.equals(routes.last(ranked, 10_000), ranked), "demotion expires and line can recover");
        System.out.println("PASS active slow transport disconnect, one fast handoff, no duplicate writer, slow lane to last, recovery");
    }
}
