package com.local.litereader.perf;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/** One bounded image budget for the process. Equal priority is FIFO among eligible hosts. */
final class PriorityImageSlots {
    private final int limit;
    private final ArrayList<Waiter> waiters = new ArrayList<>();
    private final HashMap<String, Lease> live = new HashMap<>();

    PriorityImageSlots(int limit) { this.limit = limit; }
    synchronized int active() { return live.size(); }
    synchronized int queued() { return waiters.size(); }
    synchronized boolean spare() { return live.size() < limit && waiters.isEmpty(); }

    /** Reorder only the healthy prefix, and only if a transfer can actually start now. */
    synchronized List<String> preferFree(List<String> ranked, int healthy) {
        int end = Math.min(healthy, ranked.size());
        if (end < 2 || live.size() >= limit || !live.containsKey(ranked.get(0))) return ranked;
        var preferred = new ArrayList<String>(ranked.size());
        for (int i = 0; i < end; ++i) if (!live.containsKey(ranked.get(i))) preferred.add(ranked.get(i));
        if (preferred.isEmpty()) return ranked;
        for (int i = 0; i < end; ++i) if (live.containsKey(ranked.get(i))) preferred.add(ranked.get(i));
        preferred.addAll(ranked.subList(end, ranked.size()));
        return preferred;
    }

    private static final class Waiter {
        final String host;
        final IntSupplier priority;
        final BooleanSupplier stopped;
        Waiter(String host, IntSupplier priority, BooleanSupplier stopped) {
            this.host = host; this.priority = priority; this.stopped = stopped;
        }
    }

    final class Lease implements AutoCloseable {
        private final String host;
        final int activeOnEntry;
        Lease(String host, int activeOnEntry) { this.host = host; this.activeOnEntry = activeOnEntry; }
        @Override public void close() { release(this); }
    }

    private synchronized void release(Lease lease) {
        if (live.remove(lease.host, lease)) notifyAll();
    }

    synchronized Lease take(String host, IntSupplier rank, BooleanSupplier stopped) throws InterruptedIOException {
        var self = new Waiter(host, rank, stopped);
        waiters.add(self);
        try {
            while (!stopped.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                if (live.size() < limit && !live.containsKey(host)) {
                    Waiter best = null;
                    int highest = Integer.MAX_VALUE;
                    for (Waiter candidate : waiters) {
                        if (candidate.stopped.getAsBoolean() || live.containsKey(candidate.host)) continue;
                        int value = candidate.priority.getAsInt();
                        if (best == null || value < highest) { best = candidate; highest = value; }
                    }
                    if (best == self) {
                        var lease = new Lease(host, live.size() + 1);
                        live.put(host, lease);
                        return lease;
                    }
                }
                try { wait(80); } // bounded recheck for foreground changes and canceled queued probes
                catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
            }
            throw new InterruptedIOException("Image wait cancelled");
        } finally {
            waiters.remove(self);
            notifyAll();
        }
    }
}
