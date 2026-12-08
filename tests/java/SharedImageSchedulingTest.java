package com.local.litereader.perf;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class SharedImageSchedulingTest {
    static void eq(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) throws Exception {
        budgetAndOrder();
        rankedCover();
        sharedHealth();
        System.out.println("PASS mixed image cap and ordering, dynamic cover ranking, shared timeout cooldown and recovery");
    }

    static void budgetAndOrder() throws Exception {
        var budget = new PriorityImageSlots(6);
        final var got = new LinkedBlockingQueue<String>();
        final var stop = new Semaphore(0);
        var active = new PriorityImageSlots.Lease[6];
        for (int i = 0; i < 6; i++) {
            final int rank = i % 3;
            active[i] = budget.take("active" + i, () -> rank, () -> false);
        }
        String[] jobs = {"prefetch", "cover", "reader"};
        int[] priorities = {ImageScheduling.PREFETCH, ImageScheduling.cover(true), ImageScheduling.CURRENT_PAGE};
        for (int i = 0; i < jobs.length; ++i) {
            final String label = jobs[i];
            final int priority = priorities[i];
            Thread t = new Thread(() -> {
                try (var lease = budget.take(label, () -> priority, () -> false)) {
                    got.add(label);
                    stop.tryAcquire(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {}
            });
            t.setDaemon(true);
            t.start();
        }
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (budget.queued() < 3 && System.nanoTime() < until) Thread.sleep(3);
        eq(budget.active() == 6 && budget.queued() == 3, "read and cover cannot exceed six total");
        eq(got.isEmpty(), "does not preempt or start a seventh");
        active[0].close();
        eq("reader".equals(got.poll(2, TimeUnit.SECONDS)), "current page goes first");
        active[1].close();
        eq("cover".equals(got.poll(2, TimeUnit.SECONDS)), "visible cover goes before prefetch");
        active[2].close();
        eq("prefetch".equals(got.poll(2, TimeUnit.SECONDS)), "speculative page runs in remaining space");
        for (var lease : active) lease.close();
        stop.release(3);
        eq(ImageScheduling.cover(false) > ImageScheduling.PREFETCH, "invisible covers are not foreground");
    }

    static void rankedCover() throws Exception {
        var lanes = new CoverLanes(List.of("old", "fast", "reserve"));
        try {
            var first = lanes.take(Set.of(), 1, () -> List.of("fast", "old", "reserve"));
            eq("fast".equals(first.host), "new measured fastest line goes first");
            var second = lanes.take(Set.of(), 1, () -> List.of("fast", "reserve", "old"));
            eq("reserve".equals(second.host), "available healthy alternative is chosen without touching an active lease");
            lanes.release(first);
            lanes.release(second);
        } finally { /* no network transfers involved */ }
    }

    static void sharedHealth() throws Exception {
        var clock = new AtomicLong(1);
        var score = new AdaptiveRoute(clock::get, 2);
        String[] ranked = {"primary", "backup"};
        var log = new AdaptiveRoute.Observer() {
            @Override public void leg(String host, int slot, boolean quick, AdaptiveRoute.Probe probe, String result) {}
            @Override public void race(String winner, int discarded) {}
        };
        try {
            score.fixed("primary", 1, new AdaptiveRoute.Probe(clock::get),
                    (host, quick, probe) -> { throw new SocketTimeoutException("cover timeout"); }, log);
            throw new AssertionError("timeout not thrown");
        } catch (SocketTimeoutException expected) {}
        eq("primary".equals(score.ordered(ranked, 96 * 1024).get(0)), "one timeout does not cool the route");
        var stopped = new AdaptiveRoute.Probe(clock::get);
        stopped.cancel();
        try { score.fixed("primary", 1, stopped, (h, q, p) -> new byte[]{1}, log); }
        catch (java.io.InterruptedIOException expected) {}
        eq("primary".equals(score.ordered(ranked, 96 * 1024).get(0)), "viewport/close cancellation is not a timeout");
        try {
            score.fixed("primary", 1, new AdaptiveRoute.Probe(clock::get), (host, quick, probe) -> {
                probe.expireTransfer();
                probe.check();
                return new byte[]{1};
            }, log);
            throw new AssertionError("deadline not thrown");
        } catch (SocketTimeoutException expected) {}
        eq("backup".equals(score.ordered(ranked, 512 * 1024).get(0)), "cover timeout and page deadline share cooldown");
        eq("backup".equals(score.ordered(ranked, 96 * 1024).get(0)), "cover also avoids cooled route");
        clock.addAndGet(ImageRoutePolicy.COOLDOWN_MS + 1);
        eq("primary".equals(score.ordered(ranked, 512 * 1024).get(0)), "cooled host can return after cooldown");
    }
}
