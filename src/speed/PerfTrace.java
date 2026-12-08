package com.local.litereader.perf;

import android.os.SystemClock;
import android.util.Log;
import java.util.WeakHashMap;

/** Local logcat only: do not include queries, URLs, titles, or item IDs. */
public final class PerfTrace {
    private static final WeakHashMap<Object, Span> SPANS = new WeakHashMap<>();
    private static final class Span {
        final String stage;
        final long start = SystemClock.elapsedRealtime();
        Span(String stage) { this.stage = stage; }
    }
    private static synchronized void start(Object who, String stage) {
        SPANS.put(who, new Span(stage));
    }
    private static synchronized void end(Object who, String result) {
        Span span = SPANS.remove(who);
        if (span != null) Log.i("JMreadPerf", span.stage + " ms="
                + (SystemClock.elapsedRealtime() - span.start) + " result=" + result);
    }
    public static void home(Object task) { start(task, "home_recommendations_ready"); }
    public static void homeCache(Object view) { start(view, "home_recommendations_cache"); }
    public static void cacheHit(Object view) { end(view, "bound"); }
    public static synchronized void forget(Object view) { SPANS.remove(view); }
    public static synchronized void queued(Object task) {
        Span span = SPANS.get(task);
        if (span != null) Log.i("JMreadPerf", span.stage + "_queue ms="
                + (SystemClock.elapsedRealtime() - span.start) + " tid=" + Thread.currentThread().getId());
    }
    public static void search(Object task) { start(task, "search_first_results_ready"); }
    public static void reader(Object activity) { start(activity, "online_first_image"); }
    public static void ready(Object task) { end(task, "ready"); }
    public static void failed(Object task) { end(task, "error"); }
    public static void firstImage(Object activity) { end(activity, "bound"); }
    public static void readerClosed(Object activity) { end(activity, "closed_without_image"); }
}
