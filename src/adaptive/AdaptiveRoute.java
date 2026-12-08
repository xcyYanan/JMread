package com.local.litereader.perf;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Per-network scores; sequential fallback unless one foreground image legitimately needs a second lane. */
final class AdaptiveRoute {
    private static final long SAMPLE_TTL = 10 * 60_000L;
    private static final Semaphore RACE_SLOT = new Semaphore(1);
    private static final java.util.concurrent.ExecutorService WORKERS = Executors.newFixedThreadPool(2,
            job -> daemon(job, "jmread-image-lane"));
    // A network change or reader close can stop six grouped requests plus the two original race legs.
    private static final java.util.concurrent.ExecutorService ABORT = new java.util.concurrent.ThreadPoolExecutor(
            0, 8, 15, TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<>(),
            job -> daemon(job, "jmread-image-abort"), new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
    private final LongSupplier clock;
    private final ImageRoutePolicy health;
    private final int timeoutThreshold;
    private final LinkedHashMap<String, Sample> samples = new LinkedHashMap<>();

    AdaptiveRoute(LongSupplier clock) { this(clock, 1); }
    AdaptiveRoute(LongSupplier clock, int timeoutThreshold) {
        this.clock = clock;
        this.timeoutThreshold = timeoutThreshold;
        health = new ImageRoutePolicy(clock);
    }
    private static Thread daemon(Runnable job, String name) {
        var thread = new Thread(job, name); thread.setDaemon(true); return thread;
    }

    interface Transfer { byte[] get(String host, boolean quick, Probe probe) throws IOException; }
    interface AvailableFirst { List<String> plan(List<String> ranked, int healthyCount); }
    interface Observer {
        void leg(String host, int slot, boolean quick, Probe probe, String result);
        void race(String winner, int discardedBodyBytes);
        default void cooldown() {}
    }
    static final class Result {
        final String host; final int slot; final boolean quick; final byte[] bytes; final long elapsed;
        Result(Outcome outcome) {
            host = outcome.host; slot = outcome.slot; quick = outcome.quick; bytes = outcome.bytes;
            elapsed = outcome.probe.elapsed();
        }
    }
    private static final class Sample {
        long when; double first, perByte; boolean hasRate;
        Sample(long when, long first) { this.when = when; this.first = first; }
    }
    synchronized void remember(String host, long first, long body, int bytes) {
        if (first < 0 || bytes <= 0) return;
        long now = clock.getAsLong();
        var old = samples.get(host);
        if (old == null || now - old.when >= SAMPLE_TTL) old = new Sample(now, first);
        else old.first = old.first * .5 + first * .5;
        old.when = now;
        if (bytes >= 32 * 1024) {
            double rate = Math.max(10, body) / (double)bytes;
            old.perByte = old.hasRate ? old.perByte * .4 + rate * .6 : rate;
            old.hasRate = true;
        }
        samples.remove(host); samples.put(host, old);
        if (samples.size() > 32) samples.remove(samples.keySet().iterator().next());
    }
    synchronized List<String> ordered(String[] ranked, int size) {
        long now = clock.getAsLong();
        samples.values().removeIf(s -> now - s.when >= SAMPLE_TTL);
        // Sorted estimates use equal-sized images. Give unmeasured routes a neutral score,
        // so repeated slow successes can lose priority without first timing out.
        var base = new ArrayList<>(new java.util.LinkedHashSet<>(java.util.Arrays.asList(ranked)));
        base.removeIf(h -> h == null || h.isEmpty());
        base.sort(Comparator.comparingDouble(h -> estimate(samples.get(h), size)));
        return health.order(base.toArray(new String[0]));
    }
    private static double estimate(Sample sample, int size) {
        return sample == null ? 1050 : sample.first + size * (sample.hasRate ? sample.perByte : 1.0 / 1024);
    }
    synchronized boolean measuredSlow(String host, String best, int size) {
        if (host.equals(best)) return false;
        if (health.readyCount(java.util.Collections.singletonList(host)) == 0) return true;
        long now = clock.getAsLong();
        var a = samples.get(host); var b = samples.get(best);
        if (a == null || b == null || now - a.when >= SAMPLE_TTL || now - b.when >= SAMPLE_TTL) return false;
        double lead = estimate(b, size), own = estimate(a, size);
        return own >= 1.6 * lead && own - lead >= 250;
    }

    static final class Probe {
        private final LongSupplier clock;
        private volatile long start;
        private volatile long end = -1, first = -1, bodyEnd = -1;
        private volatile int bytes;
        volatile long expected = -1;
        boolean validateImage;
        private volatile boolean cancelled;
        private volatile boolean waitingSlot;
        private volatile boolean transportExpired;
        private boolean enteredSlot;
        volatile boolean displaced;
        private Runnable abort;
        Probe(LongSupplier clock) { this.clock = clock; start = clock.getAsLong(); }
        void read(int count) {
            if (count <= 0) return;
            if (first < 0) first = clock.getAsLong();
            bytes += count;
        }
        synchronized void attach(Runnable action) throws InterruptedIOException {
            check(); abort = action;
        }
        synchronized void detach() { abort = null; }
        synchronized void cancel() {
            cancelled = true;
            if (abort != null) { ABORT.execute(abort); abort = null; }
        }
        synchronized void expireTransfer() {
            if (cancelled || end >= 0 || bodyEnd >= 0 || waitingSlot) return;
            transportExpired = true;
            cancel();
        }
        boolean cancelled() { return cancelled; }
        synchronized void markWaiting() throws InterruptedIOException { check(); waitingSlot = true; }
        synchronized void enterSlot() throws InterruptedIOException { check(); begin(); waitingSlot = false; enteredSlot = true; }
        synchronized boolean handoffSlowTransfer() {
            if (!enteredSlot || waitingSlot || cancelled || end >= 0 || bodyEnd >= 0 || !slow()) return false;
            cancel();
            return true;
        }
        synchronized void clearWaiting() { waitingSlot = false; }
        synchronized boolean dropQueued() {
            if (!waitingSlot || cancelled) return false;
            displaced = true;
            cancelled = true;
            return true;
        }
        void check() throws InterruptedIOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Image reader stopped");
        }
        int bytes() { return bytes; }
        void begin() { start = clock.getAsLong(); }
        void bodyComplete() { bodyEnd = clock.getAsLong(); }
        void ended() { end = clock.getAsLong(); }
        long elapsed() { return (end < 0 ? clock.getAsLong() : end) - start; }
        long firstMs() { return first < 0 ? -1 : first - start; }
        long bodyMs() { return first < 0 ? -1 : Math.max(0, (bodyEnd >= 0 ? bodyEnd : end >= 0 ? end : clock.getAsLong()) - first); }
        boolean slow() {
            if (waitingSlot) return false;
            long age = elapsed();
            if (age < 650) return false;
            if (bytes == 0) return true;
            // Avoid re-requesting a known very large image, or one already close to complete.
            if (expected > 4L * 1024 * 1024 || (expected > 0 && bytes >= expected * .72)) return false;
            return age >= 950 && bodyMs() >= 475 && bytes < 192.0 * 1024 / 1000 * bodyMs();
        }
    }
    private static final class Outcome {
        final String host; final int slot; final boolean quick; final Probe probe;
        byte[] bytes; Throwable failure;
        Outcome(String host, int slot, boolean quick, Probe probe) {
            this.host = host; this.slot = slot; this.quick = quick; this.probe = probe;
        }
        IOException error() {
            if (failure instanceof Error) throw (Error) failure;
            if (failure instanceof RuntimeException) throw (RuntimeException) failure;
            return failure == null ? new IOException("No image received") : (IOException) failure;
        }
    }
    private Outcome pull(Outcome leg, Transfer from, Observer log) {
        leg.probe.begin();
        try {
            leg.probe.check(); leg.bytes = from.get(leg.host, leg.quick, leg.probe); leg.probe.check();
        } catch (IOException | RuntimeException | Error failure) { leg.bytes = null; leg.failure = failure; }
        finally { leg.probe.ended(); }
        if (leg.probe.transportExpired) {
            leg.bytes = null;
            leg.failure = new SocketTimeoutException("Image transfer deadline reached");
        }
        boolean canceled = !leg.probe.transportExpired && (leg.probe.cancelled()
                || (leg.failure instanceof InterruptedIOException && !(leg.failure instanceof SocketTimeoutException)));
        if (!canceled) {
            if (leg.bytes != null) {
                health.succeeded(leg.host);
                remember(leg.host, leg.probe.firstMs(), leg.probe.bodyMs(), leg.probe.bytes());
            } else if (leg.failure instanceof SocketTimeoutException) {
                if (health.timedOut(leg.host, timeoutThreshold)) log.cooldown();
            } else if (leg.failure instanceof IOException) health.failed(leg.host);
        }
        log.leg(leg.host, leg.slot, leg.quick, leg.probe, canceled ? "cancelled"
                : leg.bytes != null ? "ok" : leg.failure instanceof SocketTimeoutException ? "timeout" : "error");
        return leg;
    }
    private Outcome leg(String host, int slot, boolean quick) { return new Outcome(host, slot, quick, new Probe(clock)); }

    byte[] fixed(String host, int slot, Probe probe, Transfer from, Observer log) throws IOException {
        return fixed(host, slot, true, probe, from, log);
    }

    byte[] fixed(String host, int slot, boolean quick, Probe probe, Transfer from, Observer log) throws IOException {
        probe.validateImage = true;
        var outcome = pull(new Outcome(host, slot, quick, probe), from, log);
        if (outcome.bytes == null) throw outcome.error();
        return outcome.bytes;
    }

    Result fetch(String[] ranked, int sampleSize, BooleanSupplier allowRace, Transfer from, Observer log) throws IOException {
        return fetch(ranked, sampleSize, allowRace, from, log, null);
    }

    int readyCount(List<String> ranked) { return health.readyCount(ranked); }

    Result fetch(String[] ranked, int sampleSize, BooleanSupplier allowRace, Transfer from, Observer log,
                 AvailableFirst availableFirst) throws IOException {
        List<String> plan = ordered(ranked, sampleSize);
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Image reader stopped");
        int good = health.readyCount(plan);
        if (availableFirst != null) plan = availableFirst.plan(plan, good);
        int quickLimit = good >= 2 ? 2 : 0;
        var timeouts = new ArrayList<String>(2);
        String first = plan.isEmpty() ? null : plan.get(0);
        IOException last = null;
        int next = 0;
        if (quickLimit == 2 && allowRace.getAsBoolean() && RACE_SLOT.tryAcquire()) {
            Outcome lead = leg(first, 1, true);
            Outcome backup = leg(plan.get(1), 2, true);
            var race = new Race(lead, backup, log);
            try {
                race.launch(lead, from);
                for (;;) {
                    Outcome done = race.results.poll(85, TimeUnit.MILLISECONDS);
                    if (done != null) {
                        if (done.bytes != null) {
                            race.winner = done;
                            return new Result(done);
                        }
                        IOException err = done.error();
                        if (err instanceof SocketTimeoutException) timeouts.add(done.host);
                        if (err instanceof InterruptedIOException && !(err instanceof SocketTimeoutException)) throw err;
                        last = err;
                        if (++next >= (race.doubled ? 2 : 1)) break;
                    }
                    if (!race.doubled && lead.probe.slow() && allowRace.getAsBoolean()) {
                        // Recheck completion after probing current network, rather than race an already-finished image.
                        if (lead.probe.end < 0 && race.results.isEmpty()) race.launch(backup, from);
                    }
                }
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt(); throw new InterruptedIOException("Image reader stopped");
            } finally { race.close(); }
        }
        for (; next < plan.size(); next++) {
            var out = pull(leg(plan.get(next), next + 1, next < quickLimit), from, log);
            if (out.bytes != null) return new Result(out);
            last = out.error();
            if (last instanceof SocketTimeoutException && out.quick) timeouts.add(out.host);
            if (last instanceof InterruptedIOException && !(last instanceof SocketTimeoutException)) throw last;
        }
        int slot = plan.size();
        for (String host : timeouts) {
            var out = pull(leg(host, ++slot, false), from, log);
            if (out.bytes != null) return new Result(out);
            last = out.error();
            if (last instanceof InterruptedIOException && !(last instanceof SocketTimeoutException)) throw last;
        }
        if (last != null) throw last;
        throw new IOException("No available image route");
    }

    private final class Race {
        final Outcome lead, backup;
        final Observer observer;
        final BlockingQueue<Outcome> results = new ArrayBlockingQueue<>(2);
        boolean doubled, closed;
        int unfinished;
        Outcome winner;
        Race(Outcome lead, Outcome backup, Observer observer) { this.lead = lead; this.backup = backup; this.observer = observer; }
        synchronized void launch(Outcome leg, Transfer from) {
            if (leg == backup) doubled = true;
            leg.probe.validateImage = true;
            unfinished++;
            WORKERS.execute(() -> {
                try { results.add(pull(leg, from, observer)); }
                finally { synchronized (this) { unfinished--; releaseIfDone(); } }
            });
        }
        synchronized void close() {
            if (lead != winner && lead.probe.end < 0) lead.probe.cancel();
            if (doubled && backup != winner && backup.probe.end < 0) backup.probe.cancel();
            closed = true;
            releaseIfDone();
        }
        private void releaseIfDone() {
            if (!closed || unfinished != 0) return;
            RACE_SLOT.release();
            if (doubled) observer.race(winner == null ? "none" : winner == backup ? "backup" : "primary",
                    winner == null ? lead.probe.bytes() + backup.probe.bytes() : winner == lead ? backup.probe.bytes() : lead.probe.bytes());
        }
    }
}
