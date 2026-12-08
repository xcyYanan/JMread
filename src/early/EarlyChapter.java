package com.local.litereader.perf;

import a.k0;
import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import b.c;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.WeakHashMap;
import java.util.concurrent.Future;
import org.json.JSONObject;

/** Starts the original raw-byte fetch while the independent rendering template is pending. */
public final class EarlyChapter {
    private static final EarlyFetch FETCH = new EarlyFetch();
    private static final ThreadLocal<Scope> LOADING = new ThreadLocal<>();
    private static final Object LOCK = new Object();
    private static final WeakHashMap<Activity, Scope> OPEN = new WeakHashMap<>();
    private static final WeakHashMap<c, Scope> READY = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Integer> PREFERRED = new WeakHashMap<>();

    private static final class Scope {
        final WeakReference<Activity> owner;
        volatile boolean closed;
        Future<byte[]> future;
        String id, name;
        int wanted, page;
        Scope(Activity activity) { owner = new WeakReference<>(activity); }
    }

    public static c open(k0 api, String id, Activity owner) throws Exception {
        var scope = new Scope(owner);
        synchronized (LOCK) {
            scope.wanted = PREFERRED.getOrDefault(owner, 0);
            if (owner.isFinishing() || owner.isDestroyed()) scope.closed = true;
            else stop(OPEN.put(owner, scope));
        }
        LOADING.set(scope);
        boolean handedOff = false;
        try {
            c chapter = api.m(id);
            synchronized (LOCK) {
                if (!scope.closed && scope.future != null && scope.id.equals(chapter.a)
                        && scope.page < chapter.c.size() && scope.name.equals(chapter.c.get(scope.page))) {
                    READY.put(chapter, scope);
                    handedOff = true;
                }
            }
            return chapter;
        } finally {
            LOADING.remove();
            if (!handedOff) {
                synchronized (LOCK) { stop(scope); }
            }
        }
    }

    public static void preferPage(Activity owner, int index) {
        synchronized (LOCK) { PREFERRED.put(owner, Math.max(0, index)); }
    }

    /** This hook is reached only when the original reader must fetch the rendering template. */
    public static void start(k0 api, String chapterId, JSONObject chapter) {
        Scope scope = LOADING.get();
        if (scope == null || scope.closed || Thread.currentThread().isInterrupted()) return;
        try {
            ArrayList<?> pages = k0.B(chapter.opt("images"));
            if (pages.isEmpty()) return;
            int index = scope.wanted < pages.size() ? scope.wanted : 0;
            if (!(pages.get(index) instanceof String)) return;
            String filename = (String) pages.get(index);
            if (filename.isEmpty()) return;
            ArrayList<String> first = new ArrayList<>(1);
            first.add(filename);
            // The existing byte fetch uses only the chapter ID and filenames;
            // no image reordering or rendering occurs on this worker.
            c rawPage = new c(chapterId, "", first);
            synchronized (LOCK) {
                if (scope.closed || scope.future != null) return;
                scope.id = chapterId;
                scope.name = filename;
                scope.page = index;
                scope.future = FETCH.tryStart(() -> {
                    long start = SystemClock.elapsedRealtime();
                    byte[] bytes = ReaderDemand.firstPage(() -> api.j(rawPage, 0));
                    Log.i("JMreadPerf", "early_page_ready ms=" + (SystemClock.elapsedRealtime() - start));
                    return bytes;
                });
                if (scope.future != null) Log.i("JMreadPerf", "early_page_started page=" + (index + 1));
            }
        } catch (RuntimeException optionalWorkUnavailable) {
            // Do not let the optimization change the original chapter path.
        }
    }

    public static byte[] page(k0 api, c chapter, int index) throws Exception {
        Scope scope;
        synchronized (LOCK) {
            Scope candidate = READY.get(chapter);
            scope = candidate != null && candidate.page == index ? READY.remove(chapter) : null;
        }
        if (scope == null) return api.j(chapter, index);
        boolean ready = scope.future.isDone();
        boolean[] fallback = {false};
        try {
            byte[] result = EarlyFetch.consume(scope.future, () -> {
                fallback[0] = true;
                Log.i("JMreadPerf", "early_page_fallback");
                return api.j(chapter, index);
            }, () -> !scope.closed);
            if (!fallback[0]) Log.i("JMreadPerf", "early_page_used buffered=" + ready);
            return result;
        } finally {
            synchronized (LOCK) { stop(scope); }
        }
    }

    public static void close(Activity owner) {
        synchronized (LOCK) { PREFERRED.remove(owner); stop(OPEN.get(owner)); }
    }

    private static void stop(Scope scope) {
        if (scope == null) return;
        scope.closed = true;
        Activity owner = scope.owner.get();
        if (owner != null && OPEN.get(owner) == scope) OPEN.remove(owner);
        Iterator<Scope> pending = READY.values().iterator();
        while (pending.hasNext()) if (pending.next() == scope) pending.remove();
        if (scope.future != null) scope.future.cancel(true);
    }
}
