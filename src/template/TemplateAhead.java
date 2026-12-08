package com.local.litereader.perf;

import a.G;
import a.I;
import a.h0;
import a.k0;
import android.app.Activity;
import android.util.Log;
import b.c;
import java.io.InterruptedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

/** Runs a bounded template request using a separate client with the existing credentials. */
public final class TemplateAhead {
    private static final EarlyFetch FETCH = new EarlyFetch();
    private static final Object LOCK = new Object();
    private static final WeakHashMap<Activity, Scope> OPEN = new WeakHashMap<>();
    private static final ThreadLocal<Scope> READER = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> ISOLATED = new ThreadLocal<>();
    private static final Pattern SCRAMBLE = Pattern.compile("var\\s+scramble_id\\s*=\\s*[0-9]{1,12};");

    private static final class Scope {
        volatile boolean closed;
        String chapter;
        TemplateGuard.State sent;
        Future<TemplateGuard.Result<h0>> task;
    }

    public static c open(k0 api, String chapter, Activity owner) throws Exception {
        var scope = new Scope();
        synchronized (LOCK) {
            if (owner.isFinishing() || owner.isDestroyed()) scope.closed = true;
            else cancel(OPEN.put(owner, scope));
        }
        READER.set(scope);
        try { return EarlyChapter.open(api, chapter, owner); }
        finally {
            READER.remove();
            synchronized (LOCK) {
                if (OPEN.get(owner) == scope) OPEN.remove(owner);
                cancel(scope);
            }
        }
    }

    public static void close(Activity owner) {
        synchronized (LOCK) { cancel(OPEN.remove(owner)); }
    }

    private static void cancel(Scope scope) {
        if (scope == null) return;
        scope.closed = true;
        if (scope.task != null) scope.task.cancel(true);
    }
    private static TemplateGuard.State state(k0 api) {
        return new TemplateGuard.State(api.c, k0.n);
    }

    public static void begin(k0 api, String chapter) {
        Scope scope = READER.get();
        if (scope == null || scope.closed || Thread.currentThread().isInterrupted()) return;
        try {
            var sent = state(api);
            if (!api.b && !sent.protocol.equals(OnlineReuse.freshProtocol(G.a))) return;
            if (OnlineReuse.template(G.a, chapter, sent.protocol) != null) return;
            // Use a separate client: response cookies and route scoring never
            // overwrite the main reader's while the chapter API is in flight.
            var isolated = new k0();
            isolated.c = sent.session;
            isolated.d = api.d;
            isolated.e = api.e;
            isolated.g = api.g.clone();
            synchronized (LOCK) {
                if (scope.closed || scope.task != null) return;
                scope.chapter = chapter;
                scope.sent = sent;
                scope.task = FETCH.tryStart(() -> {
                    ISOLATED.set(Boolean.TRUE);
                    try {
                        if (!sent.matches(state(isolated))) return null;
                        var args = new LinkedHashMap<String, String>();
                        args.put("id", chapter);
                        args.put("mode", "vertical");
                        args.put("page", "0");
                        args.put("app_img_shunt", "1");
                        args.put("express", "off");
                        args.put("v", Long.toString(System.currentTimeMillis() / 1000));
                        h0 reply = isolated.y("/chapter_view_template", args, "18comicAPPContent");
                        var after = state(isolated);
                        if (reply == null || reply.a == null || !SCRAMBLE.matcher(reply.a).find()) return null;
                        return new TemplateGuard.Result<>(after, reply);
                    } finally { ISOLATED.remove(); }
                });
                if (scope.task != null) Log.i("JMreadPerf", "template_ahead_started");
            }
        } catch (RuntimeException optionalWorkUnavailable) {
            // Normal metadata goes ahead when the optional snapshot is unavailable.
        }
    }

    public static h0 reply(k0 api, String chapter, Map<?, ?> originalArgs) throws Exception {
        Scope scope = READER.get();
        if (scope != null) {
            if (scope.closed || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Reader closed");
            if (scope.task != null && chapter.equals(scope.chapter)) {
                h0 early = TemplateGuard.take(scope.sent, scope.task, () -> state(api), () -> !scope.closed);
                if (early != null) {
                    Log.i("JMreadPerf", "template_ahead_used");
                    return early;
                }
                scope.task.cancel(true);
                Log.i("JMreadPerf", "template_ahead_fallback");
            }
        }
        return api.y("/chapter_view_template", originalArgs, "18comicAPPContent");
    }

    /** Preserve the original API probe scheduling except on the speculative client. */
    public static void routeCheck() {
        if (ISOLATED.get() != Boolean.TRUE) I.b();
    }
}
