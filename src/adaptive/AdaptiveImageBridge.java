package com.local.litereader.perf;

import a.G;
import a.I;
import a.k0;
import b.c;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.util.HashSet;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/** Existing app image transport; no changes to the URL path, headers, TLS, quality or disk cache. */
public final class AdaptiveImageBridge {
    private static volatile ConnectivityManager networkManager;
    private static volatile boolean validatePages;
    private static volatile boolean cardParallel;
    private static volatile boolean priorityEnabled;
    private static volatile boolean readerIdleRouting;
    private static volatile boolean sharedImageScheduling;
    private static final AtomicInteger FOREGROUND_READERS = new AtomicInteger();
    private static final PriorityImageSlots IMAGE_SLOTS = new PriorityImageSlots(6);
    private static final ScheduledThreadPoolExecutor DEADLINES = new ScheduledThreadPoolExecutor(1, job -> {
        var thread = new Thread(job, "jmread-page-deadline"); thread.setDaemon(true); return thread;
    });
    static { DEADLINES.setRemoveOnCancelPolicy(true); }
    private static final ThreadLocal<Active> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Fixed> FIXED_PAGE = new ThreadLocal<>();
    private static final ThreadLocal<PageSample> PAGE_SAMPLE = new ThreadLocal<>();
    private static final Profile UNKNOWN = new Profile(null, false);
    private static final Profile UNKNOWN_SHARED = new Profile(null, false, true);
    private static Profile lastProfile = UNKNOWN;

    public static void init(Context context) {
        if (networkManager == null) networkManager = context.getSystemService(ConnectivityManager.class);
    }
    static void validateOnlinePages() { validatePages = true; }
    public static void enableCoverLanes() {
        if (cardParallel) return;
        VisibleCovers.parallelism(() -> profile().unmetered ? CoverLanes.MAX : 2);
        cardParallel = true;
    }
    public static void enableImagePriority() { priorityEnabled = true; }
    public static void enableReaderIdleRouting() { readerIdleRouting = true; }
    public static void enableSharedImageScheduling() {
        if (sharedImageScheduling) return;
        sharedImageScheduling = true;
        Log.i("JMreadPerf", "image_queue_policy shared_slots=6 order=reader,cover,prefetch,background timeout_streak=2");
    }
    static boolean sharedImageScheduling() { return sharedImageScheduling; }
    static void readerForeground(boolean opening) {
        if (!priorityEnabled) return;
        if (opening) FOREGROUND_READERS.incrementAndGet();
        else FOREGROUND_READERS.updateAndGet(n -> Math.max(0, n - 1));
    }
    private static int coverPriority() { return FOREGROUND_READERS.get() == 0 ? 1 : 3; }
    private static final class Profile {
        final Network network;
        final boolean unmetered, shared;
        final AdaptiveRoute pages, covers;
        private CoverLanes coverLanes;
        Profile(Network network, boolean unmetered) { this(network, unmetered, false); }
        Profile(Network network, boolean unmetered, boolean shared) {
            this.network = network;
            this.unmetered = unmetered;
            this.shared = shared;
            pages = new AdaptiveRoute(SystemClock::elapsedRealtime, shared ? 2 : 1);
            covers = shared ? pages : new AdaptiveRoute(SystemClock::elapsedRealtime);
        }
        synchronized CoverLanes coverLanes(k0 client) {
            if (coverLanes == null) coverLanes = new CoverLanes(covers.ordered(client.n(), 96 * 1024));
            return coverLanes;
        }
    }
    private static synchronized Profile profile() {
        try {
            var cm = networkManager;
            if (cm != null) {
                Network active = cm.getActiveNetwork();
                if (active != null) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                    if (caps != null) {
                        boolean unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                                && !cm.isActiveNetworkMetered();
                        if (!active.equals(lastProfile.network) || unmetered != lastProfile.unmetered
                                || sharedImageScheduling != lastProfile.shared) {
                            lastProfile = new Profile(active, unmetered, sharedImageScheduling);
                        }
                        return lastProfile;
                    }
                }
            }
        } catch (RuntimeException stateUnavailable) {
            // Neither unreliable network state nor missing API/permission can enable a second download.
        }
        lastProfile = sharedImageScheduling ? UNKNOWN_SHARED : UNKNOWN;
        return lastProfile;
    }
    private static final class Active {
        final boolean quick;
        final AdaptiveRoute.Probe probe;
        HttpURLConnection connection;
        Active(boolean quick, AdaptiveRoute.Probe probe) { this.quick = quick; this.probe = probe; }
    }

    // Explicit size sampling only. A cached page still goes through the original cache path.
    static final class SampleLimitException extends InterruptedIOException {
        SampleLimitException() { super("Size sample exceeds byte limit"); }
    }
    private static final class PageSample {
        final long deadline;
        int remaining;
        PageSample(int remaining, long deadline) { this.remaining = remaining; this.deadline = deadline; }
        long timeLeft() throws InterruptedIOException {
            long left = deadline - SystemClock.elapsedRealtime();
            if (left <= 0 || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Size sample timed out");
            return left;
        }
    }
    static byte[] sampledPage(k0 client, c chapter, int index, int limit, long deadline) throws IOException {
        var sample = new PageSample(limit, deadline);
        PAGE_SAMPLE.set(sample);
        try {
            sample.timeLeft();
            byte[] bytes = client.j(chapter, index);
            sample.timeLeft();
            if (bytes.length > limit) throw new SampleLimitException();
            return bytes;
        } finally { PAGE_SAMPLE.remove(); }
    }

    // Opaque snapshot: route identities remain stable through a network change.
    static final class GroupRoutes {
        private final Profile source;
        private final String[] hosts;
        GroupRoutes(Profile source, String[] hosts) { this.source = source; this.hosts = hosts; }
        int size() { return hosts.length; }
        boolean current() { return profile() == source; }
        boolean online() { return source.network != null; }
        int parallelism() { return source.unmetered ? size() : 1; }
        int[] dispatchOrder() {
            int[] order = new int[hosts.length];
            if (!priorityEnabled) {
                for (int i = 0; i < order.length; i++) order[i] = i;
            } else {
                var ranked = source.pages.ordered(hosts, 512 * 1024);
                for (int i = 0; i < order.length; i++) {
                    for (int j = 0; j < hosts.length; j++) if (ranked.get(i).equals(hosts[j])) { order[i] = j; break; }
                }
            }
            return order;
        }
        int[] preferIdle(int[] order) {
            if (!readerIdleRouting || !priorityEnabled) return order;
            var ranked = new java.util.ArrayList<String>(order.length);
            for (int lane : order) ranked.add(hosts[lane]);
            var ready = IMAGE_SLOTS.preferFree(ranked, source.pages.readyCount(ranked));
            if (ready == ranked) return order;
            int[] result = new int[order.length];
            for (int i = 0; i < result.length; ++i)
                for (int lane : order) if (ready.get(i).equals(hosts[lane])) { result[i] = lane; break; }
            Log.i("JMreadPerf", "reader_route_idle_first mode=group");
            return result;
        }
        boolean assignFarther(int lane, int best) {
            return priorityEnabled && source.pages.measuredSlow(hosts[lane], hosts[best], 512 * 1024);
        }
        byte[] page(k0 client, c chapter, int index, int lane, AdaptiveRoute.Probe probe, IntSupplier priority,
                    Runnable onQueued, Runnable onResponse, boolean joinEarly, Runnable onSlow) throws Exception {
            probe.check();
            FIXED_PAGE.set(new Fixed(this, lane, probe, priority, onQueued, onResponse, onSlow));
            try { return joinEarly ? EarlyChapter.page(client, chapter, index) : client.j(chapter, index); }
            finally { FIXED_PAGE.remove(); }
        }
    }
    static GroupRoutes groupRoutes(k0 client, int maxLanes, boolean continuous, GroupRoutes previous) {
        Profile source = profile();
        if (!continuous && !source.unmetered) return null;
        if (previous != null) return new GroupRoutes(source, previous.hosts);
        var hosts = source.pages.ordered(client.n(), 512 * 1024);
        int count = Math.min(maxLanes, hosts.size());
        return count < (continuous ? 1 : 2) ? null : new GroupRoutes(source, hosts.subList(0, count).toArray(new String[0]));
    }
    private static final class Fixed {
        final GroupRoutes routes;
        final int lane;
        final AdaptiveRoute.Probe probe;
        final IntSupplier priority;
        final Runnable onQueued, onResponse, onSlow;
        Fixed(GroupRoutes routes, int lane, AdaptiveRoute.Probe probe, IntSupplier priority, Runnable onQueued, Runnable onResponse, Runnable onSlow) {
            this.routes = routes; this.lane = lane; this.probe = probe; this.priority = priority;
            this.onQueued = onQueued; this.onResponse = onResponse; this.onSlow = onSlow;
        }
        byte[] fetch(k0 client, String path) throws IOException {
            if (!routes.current()) throw new java.io.InterruptedIOException("Reader network changed");
            int slot = lane + 1;
            byte[] bytes = routes.source.pages.fixed(routes.hosts[lane], slot, probe,
                    (host, quick, p) -> transfer(client, host, path, quick, p, priority, routes.source, true, "reader_group", onQueued),
                    new AdaptiveRoute.Observer() {
                @Override public void leg(String host, int slot, boolean quick, AdaptiveRoute.Probe p, String result) {
                    Log.i("JMreadPerf", "image_transfer kind=page mode=group net="
                            + (routes.source.unmetered ? "unmetered" : "metered") + " slot=" + slot
                            + " first_ms=" + p.firstMs() + " body_ms=" + p.bodyMs() + " bytes=" + p.bytes()
                            + " total_ms=" + p.elapsed() + " result=" + result);
                }
                @Override public void race(String winner, int discarded) { }
                @Override public void cooldown() {
                    if (routes.source.shared) Log.i("JMreadPerf", "image_route_cooldown kind=page slot=" + slot);
                }
            });
            Log.i("JMreadPerf", "image_route kind=page slot=" + slot + " mode=group ms=" + probe.elapsed() + " result=ok");
            return bytes;
        }
    }

    private static byte[] transfer(k0 client, String host, String path, boolean quick,
                                   AdaptiveRoute.Probe probe, IntSupplier priority, Profile expected,
                                   boolean groupedPage, String kind, Runnable onQueued) throws IOException {
        if (!priorityEnabled) return download(client, host, path, quick, probe, groupedPage);
        long waitingSince = SystemClock.elapsedRealtime();
        var sample = PAGE_SAMPLE.get();
        probe.markWaiting();
        try {
            if (onQueued != null) onQueued.run();
            try (var lease = IMAGE_SLOTS.take(host, priority,
                    () -> probe.cancelled() || (sample != null && SystemClock.elapsedRealtime() >= sample.deadline))) {
                if (expected != null && expected != profile()) throw new InterruptedIOException("Reader network changed");
                probe.enterSlot(); // queue delay is not a measurement of host speed
                Log.i("JMreadPerf", "image_budget kind=" + kind + " active=" + lease.activeOnEntry
                        + " rank=" + priority.getAsInt() + " wait_ms=" + (SystemClock.elapsedRealtime() - waitingSince));
                return download(client, host, path, quick, probe, groupedPage);
            }
        } finally { probe.clearWaiting(); }
    }

    private static byte[] download(k0 client, String host, String path, boolean quick,
                                   AdaptiveRoute.Probe probe, boolean groupedPage) throws IOException {
        // Apply the existing grouped-page wall deadline to the active transfer, not its wait for a slot.
        var sample = PAGE_SAMPLE.get();
        var timer = sample != null ? DEADLINES.schedule(probe::cancel, sample.timeLeft(), TimeUnit.MILLISECONDS)
                : groupedPage ? DEADLINES.schedule(sharedImageScheduling ? probe::expireTransfer : probe::cancel,
                        8, TimeUnit.SECONDS) : null;
        var fixed = groupedPage ? FIXED_PAGE.get() : null;
        var watchdog = fixed != null && fixed.onSlow != null
                ? DEADLINES.scheduleWithFixedDelay(fixed.onSlow, 680, 140, TimeUnit.MILLISECONDS) : null;
        CURRENT.set(new Active(quick, probe));
        try { return client.h("https://" + host + path); }
        finally {
            probe.detach(); CURRENT.remove();
            if (timer != null) timer.cancel(false);
            if (watchdog != null) watchdog.cancel(false);
        }
    }
    public static int connectTimeout() {
        Active active = CURRENT.get();
        return active == null ? ImageRouteBridge.connectTimeout()
                : active.quick ? ImageRoutePolicy.FAST_CONNECT_MS : ImageRoutePolicy.NORMAL_CONNECT_MS;
    }
    public static int readTimeout() {
        Active active = CURRENT.get();
        return active == null ? ImageRouteBridge.readTimeout()
                : active.quick ? ImageRoutePolicy.FAST_READ_MS : ImageRoutePolicy.NORMAL_READ_MS;
    }
    public static void attach(HttpURLConnection connection) throws IOException {
        Active active = CURRENT.get();
        if (active != null) {
            active.connection = connection;
            active.probe.attach(connection::disconnect);
        }
    }
    public static byte[] readBody(InputStream stream) throws IOException {
        Active active = CURRENT.get();
        if (active == null) return k0.t(stream);
        Fixed fixed = FIXED_PAGE.get();
        if (fixed != null && fixed.onResponse != null) fixed.onResponse.run();
        AdaptiveRoute.Probe probe = active.probe;
        PageSample sample = PAGE_SAMPLE.get();
        try (InputStream in = stream; var out = new ByteArrayOutputStream()) {
            var connection = active.connection;
            if (connection != null && (connection.getContentEncoding() == null
                    || "identity".equalsIgnoreCase(connection.getContentEncoding()))) {
                probe.expected = connection.getContentLengthLong();
            }
            if (sample != null && probe.expected > sample.remaining) throw new SampleLimitException();
            byte[] buffer = new byte[16 * 1024];
            while (true) {
                probe.check();
                if (sample != null) sample.timeLeft();
                int n = sample == null ? in.read(buffer) : in.read(buffer, 0, Math.min(buffer.length, sample.remaining + 1));
                if (n < 0) break;
                if (sample != null && (sample.remaining -= n) < 0) throw new SampleLimitException();
                probe.read(n);
                probe.check();
                out.write(buffer, 0, n);
            }
            probe.bodyComplete();
            byte[] bytes = out.toByteArray();
            if (probe.validateImage) {
                if (probe.expected >= 0 && probe.expected != bytes.length) throw new IOException("Incomplete image response");
                var bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("Invalid image response");
            }
            return bytes;
        }
    }
    public static byte[] fetch(k0 client, String path) throws IOException {
        Fixed fixed = FIXED_PAGE.get();
        if (fixed != null && path.startsWith("/media/photos/")) return fixed.fetch(client, path);
        Profile startProfile = profile();
        boolean cover = path.startsWith("/media/albums/");
        BooleanSupplier viewportCover = cover ? VisibleCovers.visibility() : () -> false;
        if (cover && cardParallel && startProfile.unmetered && VisibleCovers.loading()) {
            var pool = startProfile.coverLanes(client);
            if (pool.size() >= 2) {
                byte[] parallel = fetchCard(client, path, startProfile, pool, viewportCover);
                if (parallel != null) return parallel;
                startProfile = profile(); // network changed while waiting for a free lease
            }
        }
        return fetchRegular(client, path, startProfile, cover, viewportCover);
    }

    private static byte[] fetchCard(k0 client, String path, Profile network, CoverLanes pool,
                                    BooleanSupplier viewportCover) throws IOException {
        var tried = new HashSet<String>();
        var timedOut = new HashSet<String>();
        IOException last = null;
        HashSet<String> excluded = tried;
        boolean quick = true;
        while (network == profile() && tried.size() < pool.size()) {
            CoverLanes.Ticket line;
            try {
                line = pool.take(excluded, 3500, !network.shared ? null : () -> {
                    var ranked = network.covers.ordered(pool.candidates().toArray(new String[0]), 96 * 1024);
                    return viewportCover.getAsBoolean() ? IMAGE_SLOTS.preferFree(ranked, network.covers.readyCount(ranked)) : ranked;
                });
            }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Cover worker stopped");
            }
            if (line == null) {
                if (!quick || timedOut.isEmpty()) break;
                // The caller waited for any remaining fast candidate. Give only a timed-out host
                // the old, longer read allowance; retain one held lease during the retry.
                excluded = new HashSet<>(tried);
                excluded.removeAll(timedOut);
                tried.removeAll(timedOut);
                quick = false;
                continue;
            }
            try {
                if (network != profile()) return null;
                tried.add(line.host);
                if (!quick) excluded.add(line.host);
                var probe = new AdaptiveRoute.Probe(SystemClock::elapsedRealtime);
                var bytes = network.covers.fixed(line.host, line.slot, quick, probe,
                        (host, shorter, p) -> transfer(client, host, path, shorter, p,
                                network.shared ? () -> ImageScheduling.cover(viewportCover.getAsBoolean())
                                        : AdaptiveImageBridge::coverPriority, network, false, "cover", null), new AdaptiveRoute.Observer() {
                    @Override public void leg(String host, int slot, boolean quick, AdaptiveRoute.Probe p, String result) {
                        Log.i("JMreadPerf", "image_transfer kind=cover mode=card_group net=unmetered slot=" + slot
                                + " first_ms=" + p.firstMs() + " body_ms=" + p.bodyMs() + " bytes=" + p.bytes()
                                + " total_ms=" + p.elapsed() + " result=" + result);
                    }
                    @Override public void race(String winner, int discarded) { }
                    @Override public void cooldown() {
                        if (network.shared) Log.i("JMreadPerf", "image_route_cooldown kind=cover");
                    }
                });
                Log.i("JMreadPerf", "image_route kind=cover slot=" + line.slot + " mode=card_group ms="
                        + probe.elapsed() + " result=ok");
                return bytes;
            } catch (IOException failed) {
                if (network != profile() && !Thread.currentThread().isInterrupted()) return null;
                if (failed instanceof InterruptedIOException && !(failed instanceof SocketTimeoutException)) throw failed;
                if (quick && failed instanceof SocketTimeoutException) timedOut.add(line.host);
                last = failed;
            } finally { pool.release(line); }
            if (quick && tried.size() == pool.size() && !timedOut.isEmpty()) {
                tried.removeAll(timedOut);  // the slow pass is bounded to the timed-out subset
                quick = false;
            }
        }
        if (network != profile()) return null;
        if (last != null) throw last;
        throw new IOException("No available cover lane");
    }

    private static byte[] fetchRegular(k0 client, String path, Profile startProfile, boolean cover,
                                       BooleanSupplier viewportCover) throws IOException {
        String kind = cover ? "cover" : "page";
        boolean sample = PAGE_SAMPLE.get() != null;
        boolean visible = !sample && !cover && ReaderDemand.onScreen();
        boolean reader = !sample && !cover && ReaderDemand.readerJob();
        String net = startProfile.unmetered ? "unmetered" : startProfile.network == null ? "unknown" : "metered";
        AdaptiveRoute policy = cover ? startProfile.covers : startProfile.pages;
        long start = SystemClock.elapsedRealtime();
        String[] ranked = client.n();
        try {
            AdaptiveRoute.Result winner = policy.fetch(ranked, cover ? 96 * 1024 : 512 * 1024,
                    () -> visible && !startProfile.shared && startProfile.unmetered && startProfile == profile()
                            && (!priorityEnabled || IMAGE_SLOTS.spare()), (host, quick, p) -> {
                        if (!cover && validatePages) p.validateImage = true;
                        return transfer(client, host, path, quick, p,
                                startProfile.shared
                                        ? (cover ? () -> ImageScheduling.cover(viewportCover.getAsBoolean())
                                                 : () -> ImageScheduling.page(visible, reader))
                                        : (cover ? AdaptiveImageBridge::coverPriority : () -> visible ? 0 : sample ? 3 : 2),
                                null, false, cover ? "cover" : visible ? "reader_visible" : "page_other", null);
                    }, new AdaptiveRoute.Observer() {
                        @Override public void leg(String host, int slot, boolean quick, AdaptiveRoute.Probe probe, String result) {
                            Log.i("JMreadPerf", "image_transfer kind=" + kind + " visible=" + visible + " net=" + net
                                    + " slot=" + slot + " first_ms=" + probe.firstMs() + " body_ms=" + probe.bodyMs()
                                    + " bytes=" + probe.bytes() + " total_ms=" + probe.elapsed() + " result=" + result);
                            if (startProfile == profile() && !result.equals("cancelled")) {
                                // Keep the existing ranking available for its periodic probes / legacy code.
                                k0.v(client.m, host, probe.elapsed(), result.equals("ok"));
                            }
                        }
                        @Override public void race(String winner, int discardedBodyBytes) {
                            Log.i("JMreadPerf", "image_race kind=page winner=" + winner + " extra_body_bytes=" + discardedBodyBytes);
                        }
                        @Override public void cooldown() {
                            if (startProfile.shared) Log.i("JMreadPerf", "image_route_cooldown kind=" + kind);
                        }
                    }, visible && startProfile.unmetered && readerIdleRouting && priorityEnabled ? (plan, count) -> {
                        var ready = IMAGE_SLOTS.preferFree(plan, count);
                        if (ready != plan) Log.i("JMreadPerf", "reader_route_idle_first mode=direct");
                        return ready;
                    } : null);
            Log.i("JMreadPerf", "image_route kind=" + kind + " slot=" + winner.slot + " mode="
                    + (winner.quick ? "quick" : "normal") + " ms=" + winner.elapsed + " result=ok");
            if (startProfile == profile()) {
                client.f = winner.host;
                G.r("route_image", winner.host, 21_600_000L);
            }
            return winner.bytes;
        } finally {
            if (!Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() - start > 900) I.b();
        }
    }
}
