package com.local.litereader.perf;

import a.G;
import a.k0;
import android.app.Activity;
import android.graphics.Bitmap;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import b.c;
import java.io.IOException;
import java.io.InterruptedIOException;
import org.json.JSONObject;

/** Online-only recovery. Healthy data follows the existing render and cache paths. */
public final class ReaderRecovery {
    private static final String TAG = "JMreadPerf";
    private static final ThreadLocal<Boolean> FRESH_PAGE = new ThreadLocal<>();
    static { AdaptiveImageBridge.validateOnlinePages(); }

    public static boolean usableChapterCache(String endpoint, JSONObject body, boolean fromDisk) {
        if (ReaderRecoveryPolicy.cacheable(endpoint, body)) return true;
        Log.i(TAG, "reader_recovery_chapter source=" + (fromDisk ? "cache" : "network")
                + " result=" + (fromDisk ? "skip_empty" : "not_cached"));
        return false;
    }

    public static void requireImages(JSONObject body) throws IOException {
        if (!ReaderRecoveryPolicy.hasImages(body)) throw new IOException("服务器没有返回这章的图片，请重试或切换章节。");
    }

    public static boolean freshPage() { return FRESH_PAGE.get() == Boolean.TRUE; }

    public static Bitmap decode(k0 api, c chapter, int page, Activity owner, int width) throws Exception {
        boolean[] retried = {false};
        Bitmap bitmap = ReaderRecoveryPolicy.decode(() -> ReaderGroups.page(api, chapter, page, owner), () -> {
            if (owner.isFinishing() || owner.isDestroyed() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Reader closed");
            }
            retried[0] = true;
            Log.i(TAG, "reader_recovery_page page=" + (page + 1) + " action=retry_uncached");
            FRESH_PAGE.set(Boolean.TRUE);
            try { return api.j(chapter, page); }
            finally { FRESH_PAGE.remove(); }
        }, data -> G.c(data, width));
        if (retried[0]) Log.i(TAG, "reader_recovery_page page=" + (page + 1) + " result=decoded");
        return bitmap;
    }

    public static void retryButton(Activity owner, LinearLayout root) {
        if (owner.isFinishing() || owner.isDestroyed()) return;
        Button retry = new Button(owner);
        retry.setAllCaps(false);
        retry.setText("重新加载本章");
        retry.setOnClickListener(view -> {
            if (owner.isFinishing() || owner.isDestroyed()) return;
            retry.setEnabled(false);
            Log.i(TAG, "reader_recovery_chapter action=user_retry");
            owner.recreate();
        });
        var params = new LinearLayout.LayoutParams(-2, -2);
        params.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        root.addView(retry, params);
    }
}
