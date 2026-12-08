package com.local.litereader.perf;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.Executors;
import java.util.function.IntSupplier;
import java.util.function.BooleanSupplier;
import android.os.SystemClock;

/** Schedules clipped, visible cover views only; no queued off-screen network work. */
public final class VisibleCovers {
    private static final int DEFAULT = 2, CEILING = 6;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final IdentityHashMap<View, Host> HOSTS = new IdentityHashMap<>();
    private static final java.util.concurrent.Executor WORKERS = Executors.newFixedThreadPool(CEILING);
    private static final ThreadLocal<Job> IN_JOB = new ThreadLocal<>();
    private static volatile IntSupplier limit;
    private static long checkedAt = -1000;
    private static int cachedLimit = DEFAULT;
    private static int active;

    static boolean loading() { return IN_JOB.get() != null; }
    static BooleanSupplier visibility() {
        Job current = IN_JOB.get();
        return current == null ? () -> false : () -> current.visible;
    }
    static void parallelism(IntSupplier value) { limit = value; }
    private static int maxActive() {
        IntSupplier supplier = limit;
        if (supplier == null) return DEFAULT;
        long now = SystemClock.elapsedRealtime();
        if (now - checkedAt >= 500) {
            checkedAt = now;
            cachedLimit = Math.max(DEFAULT, Math.min(CEILING, supplier.getAsInt()));
        }
        return cachedLimit;
    }

    public static void defer(View image, Runnable request) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> defer(image, request));
            return;
        }
        Job job = new Job(image, request);
        image.addOnAttachStateChangeListener(job);
        if (image.isAttachedToWindow()) job.onViewAttachedToWindow(image);
    }

    private static void drainAll() {
        for (Host host : new ArrayList<>(HOSTS.values())) {
            host.drain();
        }
    }

    private static final class Job implements View.OnAttachStateChangeListener {
        final View image;
        final Runnable request;
        Host host;
        boolean started;
        volatile boolean visible;
        Job(View image, Runnable request) { this.image = image; this.request = request; }
        @Override public void onViewAttachedToWindow(View view) {
            if (host != null) return;
            View root = view.getRootView();
            host = HOSTS.get(root);
            if (host == null) {
                host = new Host(root);
                HOSTS.put(root, host);
            }
            if (started) host.running.add(this);
            else host.pending.add(this);
        }
        @Override public void onViewDetachedFromWindow(View view) {
            Host old = host;
            host = null;
            visible = false;
            if (old != null) {
                old.pending.remove(this);
                old.running.remove(this);
                old.stopIfEmpty();
            }
        }
        void start() {
            started = true;
            visible = true;
            host.running.add(this);
            active++;
            Log.i("JMreadPerf", "cover_visible_dispatch active=" + active);
            WORKERS.execute(() -> {
                IN_JOB.set(this);
                try { request.run(); }
                finally {
                    IN_JOB.remove();
                    MAIN.post(() -> {
                        image.removeOnAttachStateChangeListener(this);
                        onViewDetachedFromWindow(image);
                        active--;
                        drainAll();
                    });
                }
            });
        }
    }

    private static final class Host implements ViewTreeObserver.OnPreDrawListener,
            ViewTreeObserver.OnWindowFocusChangeListener {
        final View root;
        final ViewTreeObserver observer;
        final LinkedHashSet<Job> pending = new LinkedHashSet<>();
        final LinkedHashSet<Job> running = new LinkedHashSet<>();
        final Rect rect = new Rect();
        Host(View root) {
            this.root = root;
            observer = root.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
            observer.addOnWindowFocusChangeListener(this);
        }
        @Override public boolean onPreDraw() { drain(); return true; }
        @Override public void onWindowFocusChanged(boolean hasFocus) { drain(); }
        private boolean visible(Job job) {
            if (!job.image.isAttachedToWindow() || !job.image.isShown()) return false;
            for (View v = job.image; ; ) {
                if (v.getAlpha() <= .01f) return false;
                if (v == root || !(v.getParent() instanceof View)) break;
                v = (View)v.getParent();
            }
            return job.image.getGlobalVisibleRect(rect) && !rect.isEmpty();
        }
        void drain() {
            boolean focused = root.hasWindowFocus();
            for (Job job : running) job.visible = focused && visible(job);
            if (pending.isEmpty()) { stopIfEmpty(); return; }
            if (!focused) return;
            int max = maxActive();
            if (active >= max) return;
            for (var it = pending.iterator(); it.hasNext() && active < max;) {
                Job job = it.next();
                if (visible(job)) {
                    it.remove();
                    job.start();
                }
            }
            stopIfEmpty();
        }
        void stopIfEmpty() {
            if (!pending.isEmpty() || !running.isEmpty()) return;
            if (HOSTS.get(root) == this) HOSTS.remove(root);
            if (observer.isAlive()) {
                observer.removeOnPreDrawListener(this);
                observer.removeOnWindowFocusChangeListener(this);
            }
        }
    }
}
