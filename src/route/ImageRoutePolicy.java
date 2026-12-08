package com.local.litereader.perf;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.LongSupplier;

/** Sequential, bounded failover. Uses the application's existing route order as its base. */
final class ImageRoutePolicy {
    static final int FAST_CONNECT_MS = 1300;
    static final int FAST_READ_MS = 2400;
    static final int NORMAL_CONNECT_MS = 1800;
    static final int NORMAL_READ_MS = 6000;
    static final long COOLDOWN_MS = 45_000L;
    private static final int QUICK_LIMIT = 2, MAX_TRACKED = 32;
    private final LongSupplier clock;
    private final LinkedHashMap<String, Long> unhealthy = new LinkedHashMap<>();
    private final LinkedHashMap<String, Integer> timeoutStreak = new LinkedHashMap<>();

    ImageRoutePolicy(LongSupplier clock) { this.clock = clock; }

    interface Attempt<T> {
        T get(String route, boolean quick, int slot) throws IOException;
    }

    synchronized List<String> order(String[] ranked) {
        long now = clock.getAsLong();
        unhealthy.values().removeIf(deadline -> deadline <= now);
        var unique = new LinkedHashSet<String>();
        for (String host : ranked) if (host != null && !host.isEmpty()) unique.add(host);
        var result = new ArrayList<String>();
        for (String host : unique) if (!unhealthy.containsKey(host)) result.add(host);
        for (String host : unique) if (unhealthy.containsKey(host)) result.add(host);
        return result;
    }

    synchronized int readyCount(List<String> order) {
        long now = clock.getAsLong();
        int good = 0;
        for (String host : order) if (unhealthy.getOrDefault(host, now) <= now) good++;
        return good;
    }

    synchronized void failed(String host) {
        timeoutStreak.remove(host);
        unhealthy.remove(host);
        unhealthy.put(host, clock.getAsLong() + COOLDOWN_MS);
        if (unhealthy.size() > MAX_TRACKED) unhealthy.remove(unhealthy.keySet().iterator().next());
    }

    /** Return true only when a new timeout streak has triggered down-ranking. */
    synchronized boolean timedOut(String host, int threshold) {
        int count = timeoutStreak.getOrDefault(host, 0) + 1;
        if (count >= threshold) { failed(host); return true; }
        timeoutStreak.remove(host);
        timeoutStreak.put(host, count);
        if (timeoutStreak.size() > MAX_TRACKED) timeoutStreak.remove(timeoutStreak.keySet().iterator().next());
        return false;
    }

    synchronized void succeeded(String host) { unhealthy.remove(host); timeoutStreak.remove(host); }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Image request interrupted");
    }

    <T> T fetch(String[] ranked, Attempt<T> attempt) throws IOException {
        List<String> plan = order(ranked);
        checkInterrupted();
        int ready = readyCount(plan);
        int quickCount = ready > 1 ? Math.min(ready, QUICK_LIMIT) : 0;
        var timedOut = new ArrayList<String>(QUICK_LIMIT);
        IOException last = null;
        int slot = 0;
        for (String host : plan) {
            checkInterrupted();
            boolean quick = slot < quickCount;
            try {
                T result = attempt.get(host, quick, ++slot);
                checkInterrupted();
                succeeded(host);
                return result;
            } catch (IOException error) {
                checkInterrupted();
                if (error instanceof SocketTimeoutException && quick) timedOut.add(host);
                else if (error instanceof InterruptedIOException && !(error instanceof SocketTimeoutException)) throw error;
                failed(host);
                last = error;
            }
        }
        // A quick timeout alone is not conclusive: retain the old patience after
        // trying alternatives. Do not repeat HTTP errors or non-timeout failures.
        for (String host : timedOut) {
            checkInterrupted();
            try {
                T result = attempt.get(host, false, ++slot);
                checkInterrupted();
                succeeded(host);
                return result;
            } catch (IOException error) {
                checkInterrupted();
                if (error instanceof InterruptedIOException && !(error instanceof SocketTimeoutException)) throw error;
                failed(host);
                last = error;
            }
        }
        if (last != null) throw last;
        throw new IOException("没有可用图片线路");
    }
}
