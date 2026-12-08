package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Per-network leases for six distinct existing image hosts; one active cover per host. */
final class CoverLanes {
    static final int MAX = 6;
    static final class Ticket {
        final String host;
        final int slot;
        Ticket(String host, int slot) { this.host = host; this.slot = slot; }
    }
    private final List<String> hosts;
    private final Ticket[] live;
    private int next;

    CoverLanes(List<String> available) {
        var distinct = new ArrayList<>(new LinkedHashSet<>(available));
        distinct.removeIf(host -> host == null || host.isEmpty());
        hosts = java.util.Collections.unmodifiableList(new ArrayList<>(distinct.subList(0, Math.min(MAX, distinct.size()))));
        live = new Ticket[hosts.size()];
    }
    int size() { return live.length; }

    synchronized Ticket take(Set<String> tried, long waitMs) throws InterruptedException {
        return take(tried, waitMs, null);
    }

    List<String> candidates() { return hosts; }

    synchronized Ticket take(Set<String> tried, long waitMs, Supplier<List<String>> rank) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
        while (true) {
            boolean any = false;
            if (rank != null) {
                for (String host : rank.get()) {
                    int i = hosts.indexOf(host);
                    if (i < 0 || tried.contains(host)) continue;
                    any = true;
                    if (live[i] == null) return live[i] = new Ticket(host, i + 1);
                }
            } else {
                for (int i = 0; i < live.length; i++) {
                    int index = (next + i) % live.length;
                    String host = hosts.get(index);
                    if (tried.contains(host)) continue;
                    any = true;
                    if (live[index] != null) continue;
                    next = (index + 1) % live.length;
                    return live[index] = new Ticket(host, index + 1);
                }
            }
            long remaining = end - System.nanoTime();
            if (!any || remaining <= 0) return null;
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
    }

    synchronized void release(Ticket ticket) {
        int i = ticket.slot - 1;
        if (live[i] != ticket) return;
        live[i] = null;
        notifyAll();
    }
}
