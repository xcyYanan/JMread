package com.local.litereader.perf;

import a.I;
import a.k0;
import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import b.c;
import java.io.InterruptedIOException;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Session-scoped byte warming. Adapter still owns image decoding, ordering and display. */
public final class ReaderGroups {
    private static final String TAG = "JMreadPerf";
    private static final WeakHashMap<Activity, ReaderGroups> READERS = new WeakHashMap<>();
    private static final ThreadPoolExecutor LANES = new ThreadPoolExecutor(PageGroupLimits.LANES,
            PageGroupLimits.LANES, 15, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
            job -> daemon(job, "jmread-page-group"));
    static { LANES.allowCoreThreadTimeOut(true); }

    private static Thread daemon(Runnable job, String name) {
        var t = new Thread(job, name); t.setDaemon(true); return t;
    }
    private static synchronized ReaderGroups reader(Activity owner) { return READERS.get(owner); }

    public static void resume(Activity owner) {
        ReaderGroups reader;
        synchronized (ReaderGroups.class) { reader = READERS.computeIfAbsent(owner, a -> new ReaderGroups()); }
        reader.running(true);
    }
    public static void pause(Activity owner) {
        if (PageGroupLimits.CONTINUOUS && owner.isFinishing()) { close(owner); return; }
        var reader = reader(owner);
        if (reader != null) reader.running(false);
    }
    public static void close(Activity owner) {
        ReaderGroups reader;
        synchronized (ReaderGroups.class) { reader = READERS.remove(owner); }
        if (reader != null) reader.stop();
    }
    public static void scroll(Context context, int first, int visible) {
        if (!(context instanceof Activity) || visible == 0) return;
        var reader = reader((Activity) context);
        if (reader != null) reader.viewport(first, visible);
    }
    public static void bound(Activity owner, int index) {
        var reader = reader(owner);
        if (reader != null) reader.displayed(index);
    }
    /** Called once the online chapter's metadata is ready, before the adapter needs an image. */
    public static void open(Activity owner, c chapter) {
        if (!PageGroupLimits.CONTINUOUS || chapter.c.isEmpty() || owner.isFinishing() || owner.isDestroyed()) return;
        var reader = reader(owner);
        if (reader == null) return;
        var session = reader.forChapter(I.a, chapter);
        if (session != null) session.bound(0, 1);
    }
    public static void seek(Activity owner, int first) {
        if (PageGroupLimits.FROM_HEAD) return;
        ReaderGroups reader;
        synchronized (ReaderGroups.class) { reader = READERS.computeIfAbsent(owner, a -> new ReaderGroups()); }
        reader.jump(first);
    }

    public static byte[] page(k0 api, c chapter, int index, Activity owner) throws Exception {
        if (PageGroupLimits.CONTINUOUS && (owner.isFinishing() || owner.isDestroyed()))
            throw new InterruptedIOException("Reader closed");
        var reader = reader(owner);
        if (reader == null || index < 0 || index >= chapter.c.size()
                || (!PageGroupLimits.CONTINUOUS && chapter.c.size() <= PageGroupPlan.SIZE)) {
            return EarlyChapter.page(api, chapter, index);
        }
        Session session = reader.forChapter(api, chapter);
        return session == null ? EarlyChapter.page(api, chapter, index) : session.read(index);
    }

    private c currentChapter;
    private Session session;
    private boolean running, closed;
    private int first = -1, visible = 1;
    private int seekFloor = -1;

    private synchronized Session forChapter(k0 api, c chapter) {
        if (closed) return null;
        if (chapter != currentChapter) {
            if (session != null) session.stop();
            session = null;
            currentChapter = chapter;
            AdaptiveImageBridge.GroupRoutes routes = AdaptiveImageBridge.groupRoutes(api, PageGroupLimits.LANES,
                    PageGroupLimits.CONTINUOUS, null);
            if (routes != null) {
                session = new Session(api, chapter, routes, running);
                if (seekFloor >= 0) session.jump(seekFloor);
                if (first >= 0) session.viewport(first, visible);
            }
        }
        return session;
    }
    private synchronized void viewport(int first, int visible) {
        if (this.first == first && this.visible == visible) return;
        this.first = first; this.visible = visible;
        if (session != null) session.viewport(first, visible);
    }
    private synchronized void jump(int first) {
        this.first = first; this.visible = 1; seekFloor = first;
        if (session != null) session.jump(first);
    }
    private synchronized void displayed(int index) {
        if (session != null) session.bound(first < 0 ? index : first, visible);
    }
    private synchronized void running(boolean value) {
        if (running != value) AdaptiveImageBridge.readerForeground(value);
        running = value;
        if (session != null) session.running(value);
    }
    private synchronized void stop() {
        closed = true;
        if (running) { AdaptiveImageBridge.readerForeground(false); running = false; }
        if (session != null) session.stop();
    }

    private static final class Session {
        final k0 api;
        final c chapter;
        AdaptiveImageBridge.GroupRoutes routes;
        final PageGroupPlan plan;
        final Lane[] lanes;
        LaneTakeoverOrder takeoverOrder;
        // Only outstanding reader requests retain byte arrays, never the entire speculative window.
        final HashMap<Integer, CompletableFuture<byte[]>> readers = new HashMap<>();
        final BitSet visibleDemand = new BitSet();
        private static final Handler RETRY = new Handler(Looper.getMainLooper());
        private final Runnable waitForNetwork = this::networkTick;
        private boolean retryScheduled;
        boolean running, foreground, bound, closed, disabled, reportedEnd;
        boolean hasJump;

        Session(k0 api, c chapter, AdaptiveImageBridge.GroupRoutes routes, boolean running) {
            this.api = api; this.chapter = chapter; this.routes = routes;
            this.foreground = running; this.running = running || PageGroupLimits.CONTINUOUS;
            lanes = new Lane[routes.size()]; plan = new PageGroupPlan(chapter.c.size(), lanes.length);
            takeoverOrder = new LaneTakeoverOrder(lanes.length);
        }

        synchronized void viewport(int first, int count) {
            plan.focus(first, count);
            if (AdaptiveImageBridge.sharedImageScheduling()) {
                for (int page = visibleDemand.nextSetBit(0); page >= 0; page = visibleDemand.nextSetBit(page + 1))
                    if (!plan.visible(page)) visibleDemand.clear(page);
            }
            if (PageGroupLimits.GROUPS_PER_LANE > 1 && !PageGroupLimits.CONTINUOUS) discardUnstartedOutsideWindow();
            dispatch();
        }
        private void discardUnstartedOutsideWindow() {
            for (int i = 0; i < lanes.length; ++i) {
                Lane lane = lanes[i];
                if (lane == null || !stalePrefetch(lane.claim.page)) continue;
                if (LANES.remove(lane)) {
                    lane.abandoned = true;
                    lanes[i] = null;
                    plan.finish(lane.claim, false, false);
                } else lane.probe.dropQueued();
            }
        }
        private boolean stalePrefetch(int page) {
            return plan.hasViewport() && !plan.inWindow(page) && !isVisible(page) && !readers.containsKey(page);
        }
        synchronized void jump(int first) {
            hasJump = true;
            plan.seek(first, 1);
            var it = readers.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (plan.nearSeek(entry.getKey())) continue;
                entry.getValue().completeExceptionally(new ReaderDemand.Skipped());
                visibleDemand.clear(entry.getKey());
                plan.releaseDemand(entry.getKey());
                it.remove();
            }
            for (int i = 0; i < lanes.length; ++i) {
                Lane lane = lanes[i];
                if (lane == null || plan.nearSeek(lane.claim.page)) continue;
                if (LANES.remove(lane)) {
                    lane.abandoned = true;
                    plan.finish(lane.claim, false, false);
                    lanes[i] = null;
                } else lane.probe.dropQueued();
            }
            dispatch();
        }
        synchronized void bound(int first, int count) {
            if (bound) return;
            plan.focus(first, count); bound = true;
            Log.i(TAG, "page_groups enabled lanes=" + lanes.length + " size=" + PageGroupPlan.SIZE
                    + " window=" + plan.windowGroups() + " pages=" + chapter.c.size()
                    + " groups_per_lane=" + PageGroupLimits.GROUPS_PER_LANE + " open_groups=" + plan.openGroups()
                    + " continuous=" + PageGroupLimits.CONTINUOUS);
            dispatch();
        }
        synchronized void running(boolean value) {
            foreground = value;
            if (PageGroupLimits.CONTINUOUS) { dispatch(); return; }
            running = value;
            if (value) dispatch(); else cancelPending();
        }
        synchronized void stop() {
            closed = true; running = false;
            RETRY.removeCallbacks(waitForNetwork);
            retryScheduled = false;
            cancelPending();
            if (PageGroupLimits.CONTINUOUS && bound)
                Log.i(TAG, "page_groups closed loaded=" + plan.loadedPages() + " pages=" + chapter.c.size());
        }

        private boolean enabled() { return bound && running && !closed && !disabled; }
        private synchronized void networkTick() { retryScheduled = false; dispatch(); }
        private void dispatch() {
            if (!enabled()) return;
            if (PageGroupLimits.CONTINUOUS) {
                if (plan.prefetchFinished()) {
                    if (!reportedEnd) {
                        reportedEnd = true;
                        Log.i(TAG, "page_groups finished loaded=" + plan.loadedPages() + " pages=" + chapter.c.size());
                    }
                    return;
                }
                if (!routes.current()) {
                    routes = AdaptiveImageBridge.groupRoutes(api, lanes.length, true, routes);
                    takeoverOrder = new LaneTakeoverOrder(lanes.length);
                    for (Lane old : lanes) if (old != null && old.route != routes) {
                        old.abandoned = true;
                        old.probe.cancel();
                    }
                }
                if (!routes.online()) {
                    if (!retryScheduled) retryScheduled = RETRY.postDelayed(waitForNetwork, 1500);
                    return;
                }
            }
            for (Lane active : lanes) if (active != null) active.visible = isVisible(active.claim.page);
            int[] order = routes.dispatchOrder();
            if (plan.waitingVisible(visibleDemand) > 0) order = routes.preferIdle(order);
            long now = SystemClock.elapsedRealtime();
            boolean takeover = canTakeOver();
            if (takeover) order = takeoverOrder.last(order, now);
            int fastest = order[0];
            int capacity = PageGroupLimits.CONTINUOUS ? routes.parallelism() : lanes.length;
            for (Lane lane : lanes) if (lane != null) --capacity;
            for (int i : order) {
                if (capacity <= 0) break;
                if (lanes[i] != null) continue;
                var claim = takeover && takeoverOrder.deferred(i, now)
                        ? plan.nextDeferred(i) : plan.next(i, routes.assignFarther(i, fastest), visibleDemand);
                if (claim == null) continue;
                var job = new Lane(claim);
                lanes[i] = job;
                LANES.execute(job);
                --capacity;
            }
            int need = plan.waitingVisible(visibleDemand);
            if (need > 0) {
                for (Lane lane : lanes) if (lane != null && lane.probe.displaced) --need;
                for (int i : order) {
                    if (need <= 0) break;
                    Lane lane = lanes[i];
                    if (lane != null && !lane.visible && plan.laneCanServeVisible(i, visibleDemand) && lane.probe.dropQueued()) {
                        --need;
                        Log.i(TAG, "page_group_yield page=" + (lane.claim.page + 1) + " reason=visible_pending");
                    }
                }
            }
        }
        private synchronized void onBudgetWait(Lane lane) {
            int page = lane.claim.page;
            if (PageGroupLimits.GROUPS_PER_LANE > 1 && !PageGroupLimits.CONTINUOUS && stalePrefetch(page)) lane.probe.dropQueued();
            if (hasJump && !plan.nearSeek(page) && !isVisible(page) && lane.probe.dropQueued()) {
                var reader = readers.remove(page);
                plan.releaseDemand(page);
                if (reader != null) reader.completeExceptionally(new ReaderDemand.Skipped());
            }
            dispatch();
        }
        private synchronized void onResponse(Lane lane) {
            plan.enterTransfer(lane.claim);
            dispatch();
        }
        private boolean canTakeOver() { return PageGroupLimits.ACTIVE_TAKEOVER && routes.parallelism() > 1; }

        private synchronized void onSlow(Lane source) {
            if (!enabled() || !canTakeOver() || source.route != routes || !routes.current()) return;
            long now = SystemClock.elapsedRealtime();
            int from = source.claim.lane;
            if (takeoverOrder.deferred(from, now)) return;
            for (int peer : takeoverOrder.last(routes.dispatchOrder(), now)) {
                if (takeoverOrder.deferred(peer, now) || !plan.canTakeOver(source.claim, peer)) continue;
                Lane current = lanes[peer];
                boolean flowing = current != null && !current.probe.cancelled() && current.probe.bytes() > 0 && !current.probe.slow();
                if (!flowing && !takeoverOrder.proven(peer, now)) continue;
                if (source.probe.handoffSlowTransfer()) {
                    plan.requestTakeover(source.claim);
                    takeoverOrder.defer(from, now);
                    Log.i(TAG, "page_group_handoff page=" + (source.claim.page + 1)
                            + " slow=" + (from + 1) + " alternate=" + (peer + 1)
                            + " active_ms=" + source.probe.elapsed() + " body_bytes=" + source.probe.bytes());
                }
                return;
            }
        }
        private boolean isVisible(int page) {
            return (!PageGroupLimits.CONTINUOUS || foreground) && (plan.visible(page) || visibleDemand.get(page));
        }
        private void cancelPending() {
            for (int i = 0; i < lanes.length; i++) {
                Lane lane = lanes[i];
                if (lane == null) continue;
                lane.abandoned = true;
                lane.probe.cancel();
                if (LANES.remove(lane)) {
                    lanes[i] = null;
                    plan.finish(lane.claim, false, false);
                }
            }
            Iterator<Integer> pending = readers.keySet().iterator();
            while (pending.hasNext()) {
                int page = pending.next();
                // An executing writer (or a direct first image) still owns this page until it exits.
                if (plan.inFlight(page) != null && !closed) continue;
                readers.get(page).complete(null);
                plan.releaseDemand(page);
                visibleDemand.clear(page);
                pending.remove();
            }
        }
        private synchronized boolean canTransfer(Lane lane) {
            if (PageGroupLimits.CONTINUOUS) return enabled() && lane.route.current();
            if (enabled() && !routes.current()) {
                disabled = true; cancelPending();
                Log.i(TAG, "page_groups stopped reason=network_changed");
            }
            return enabled();
        }

        byte[] read(int index) throws Exception {
            long waitStart = SystemClock.elapsedRealtime();
            for (;;) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Reader closed");
                PageGroupPlan.Claim direct = null;
                CompletableFuture<byte[]> shared = null;
                synchronized (this) {
                    if (closed) throw new InterruptedIOException("Reader closed");
                    if (hasJump && !plan.nearSeek(index) && !isVisible(index) && !ReaderDemand.onScreen()) {
                        throw new ReaderDemand.Skipped();
                    }
                    if (plan.inFlight(index) == null && (!enabled() || plan.done(index) || plan.exhausted(index)
                            || (PageGroupLimits.CONTINUOUS && !routes.online()))) {
                        direct = plan.direct(index);
                    } else {
                        shared = readers.computeIfAbsent(index, p -> new CompletableFuture<>());
                        if (ReaderDemand.onScreen() && (!AdaptiveImageBridge.sharedImageScheduling()
                                || !plan.hasViewport() || plan.visible(index))) visibleDemand.set(index);
                        if (enabled()) plan.demand(index);
                        dispatch();
                    }
                }
                if (direct != null) {
                    byte[] bytes = null;
                    try { bytes = EarlyChapter.page(api, chapter, index); return bytes; }
                    finally { finish(direct, bytes, false); }
                }
                byte[] bytes;
                try { bytes = shared.get(); }
                catch (ExecutionException stopped) {
                    if (stopped.getCause() instanceof ReaderDemand.Skipped) throw (ReaderDemand.Skipped) stopped.getCause();
                    throw stopped;
                }
                if (bytes != null) {
                    if (ReaderDemand.onScreen()) Log.i(TAG, "page_group_visible page=" + (index + 1)
                            + " wait_ms=" + (SystemClock.elapsedRealtime() - waitStart));
                    return bytes;
                }
                // A paused or exhausted group gives control back to the legacy per-image loader.
            }
        }

        private synchronized void finish(PageGroupPlan.Claim claim, byte[] bytes, boolean attempted) {
            boolean ok = bytes != null && bytes.length > 0;
            if (ok && PageGroupLimits.ACTIVE_TAKEOVER && claim.lane >= 0) {
                Lane lane = lanes[claim.lane];
                if (lane != null && lane.route == routes && routes.current() && lane.probe.bytes() > 0)
                    takeoverOrder.success(claim.lane, SystemClock.elapsedRealtime());
            }
            plan.finish(claim, ok, attempted);
            if (claim.lane >= 0) lanes[claim.lane] = null;
            if (ok || !enabled() || plan.exhausted(claim.page) || claim.lane < 0) {
                var reader = readers.remove(claim.page);
                plan.releaseDemand(claim.page);
                visibleDemand.clear(claim.page);
                if (reader != null) reader.complete(ok ? bytes : null);
            }
            dispatch();
        }

        private final class Lane implements Runnable {
            final PageGroupPlan.Claim claim;
            final AdaptiveImageBridge.GroupRoutes route = routes;
            final AdaptiveRoute.Probe probe = new AdaptiveRoute.Probe(SystemClock::elapsedRealtime);
            volatile boolean abandoned;
            volatile boolean visible;
            Lane(PageGroupPlan.Claim claim) { this.claim = claim; visible = isVisible(claim.page); }
            @Override public void run() {
                byte[] bytes = null;
                boolean attempted = false;
                try {
                    if (!canTransfer(this) || probe.cancelled()) return;
                    attempted = true;
                    Log.i(TAG, "page_group_claim page=" + (claim.page + 1) + " group="
                            + (claim.page / PageGroupPlan.SIZE + 1) + " lane=" + (claim.lane + 1)
                            + " steal=" + claim.stolen + " replacement_for=" + (claim.replacementFor + 1));
                    bytes = route.page(api, chapter, claim.page, claim.lane, probe, () -> visible ? 0 : 2,
                            () -> onBudgetWait(this), PageGroupLimits.FROM_HEAD ? null : () -> onResponse(this),
                            PageGroupLimits.CONTINUOUS && claim.page == 0,
                            PageGroupLimits.ACTIVE_TAKEOVER && route.parallelism() > 1 ? () -> onSlow(this) : null);
                } catch (Exception failedTransfer) {
                    // Each failed page may move to a different host; a partial response is never cached.
                    if (!probe.displaced && !abandoned) Log.i(TAG, "page_group_error page=" + (claim.page + 1) + " lane=" + (claim.lane + 1));
                } finally {
                    if (bytes != null) Log.i(TAG, "page_group_ready page=" + (claim.page + 1) + " lane="
                            + (claim.lane + 1) + " source=" + (probe.bytes() == 0 ? "cache" : "network"));
                    finish(claim, bytes, attempted && canTransfer(this) && !abandoned && !probe.displaced);
                }
            }
        }
    }
}
