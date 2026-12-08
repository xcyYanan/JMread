package com.local.litereader.perf;

import a.G;
import a.I;
import a.k0;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.net.SocketTimeoutException;

/** Switches only existing CDN candidates; transport, TLS and headers remain in k0.h. */
public final class ImageRouteBridge {
    private static final ImageRoutePolicy POLICY = new ImageRoutePolicy(SystemClock::elapsedRealtime);
    private static final ThreadLocal<Boolean> QUICK = new ThreadLocal<>();

    public static int connectTimeout() {
        return QUICK.get() == Boolean.TRUE ? ImageRoutePolicy.FAST_CONNECT_MS : ImageRoutePolicy.NORMAL_CONNECT_MS;
    }
    public static int readTimeout() {
        return QUICK.get() == Boolean.TRUE ? ImageRoutePolicy.FAST_READ_MS : ImageRoutePolicy.NORMAL_READ_MS;
    }

    public static byte[] fetch(k0 client, String path) throws IOException {
        String kind = path.startsWith("/media/albums/") ? "cover" : "page";
        long start = SystemClock.elapsedRealtime();
        try {
            Pair winner = POLICY.fetch(client.n(), (host, quick, slot) -> {
                QUICK.set(quick);
                long began = SystemClock.elapsedRealtime();
                try {
                    byte[] bytes = client.h("https://" + host + path);
                    observe(client, host, began, kind, quick, slot, "ok", true);
                    return new Pair(host, bytes);
                } catch (IOException failure) {
                    observe(client, host, began, kind, quick, slot,
                            failure instanceof SocketTimeoutException ? "timeout" : "error", false);
                    throw failure;
                } finally {
                    QUICK.remove();
                }
            });
            client.f = winner.host;
            G.r("route_image", winner.host, 21_600_000L);
            return winner.bytes;
        } finally {
            if (!Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() - start > 900) I.b();
        }
    }

    private static void observe(k0 client, String host, long start, String kind, boolean quick,
                                int slot, String result, boolean success) {
        long elapsed = SystemClock.elapsedRealtime() - start;
        if (!Thread.currentThread().isInterrupted()) k0.v(client.m, host, elapsed, success);
        Log.i("JMreadPerf", "image_route kind=" + kind + " slot=" + slot + " mode="
                + (quick ? "quick" : "normal") + " ms=" + elapsed + " result=" + result);
    }
    private static final class Pair {
        final String host;
        final byte[] bytes;
        Pair(String host, byte[] bytes) { this.host = host; this.bytes = bytes; }
    }
}
