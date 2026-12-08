package com.local.litereader.perf;

import android.os.SystemClock;
import android.util.Log;

/** Stage labels are allowlisted; no endpoint addresses, query text, or IDs are logged. */
public final class OnlineTrace {
    public static long now() { return SystemClock.elapsedRealtime(); }
    private static String category(String endpoint) {
        switch (endpoint) {
            case "/setting": return "config";
            case "/categories/filter": return "recommendations";
            case "/search": return "search";
            case "/album": return "album";
            case "/chapter": return "chapter";
            case "/chapter_view_template": return "template";
            default: return "other";
        }
    }
    public static String api(String endpoint) { return "api_" + category(endpoint); }
    public static String http(String endpoint) { return "http_" + category(endpoint); }
    public static void ok(String stage, long start) { report(stage, start, "ok"); }
    public static void error(String stage, long start) { report(stage, start, "error"); }
    private static void report(String stage, long start, String result) {
        Log.i("JMreadPerf", stage + " ms=" + (now() - start) + " result=" + result
                + " tid=" + Thread.currentThread().getId());
    }
}
