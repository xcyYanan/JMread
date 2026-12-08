package com.local.litereader.perf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import java.lang.ref.WeakReference;

/** A local, first-entry notice; only the explicit acknowledgment is persisted. */
public final class FirstRunNotice {
    private static final String KEY = "first_run_disclaimer_ack_v1";
    private static WeakReference<Activity> owner = new WeakReference<>(null);
    private static WeakReference<AlertDialog> current = new WeakReference<>(null);

    private FirstRunNotice() { }

    public static void onResume(Activity screen) {
        var prefs = screen.getSharedPreferences("lite_reader_settings", Context.MODE_PRIVATE);
        if (prefs.getBoolean(KEY, false)) return;
        var view = screen.getWindow().getDecorView();
        view.post(() -> {
            if (!view.isAttachedToWindow() || screen.isFinishing() || screen.isDestroyed() || prefs.getBoolean(KEY, false)) return;
            var prior = current.get();
            if (prior != null && prior.isShowing()) {
                if (owner.get() == screen) return;
                prior.dismiss();
            }
            var dialog = new AlertDialog.Builder(screen)
                    .setTitle("免责声明")
                    .setMessage("JMread 是非官方阅读客户端，不提供或托管漫画内容。请仅访问和保存你有权查看的内容，并遵守平台条款及适用法律。\n\n完整说明可在「设置 → 免责声明」查看。")
                    .setPositiveButton("知道了", (ignored, which) -> prefs.edit().putBoolean(KEY, true).apply())
                    .create();
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnDismissListener(ignored -> {
                if (current.get() == dialog) { current.clear(); owner.clear(); }
            });
            owner = new WeakReference<>(screen);
            current = new WeakReference<>(dialog);
            dialog.show();
        });
    }

    public static void onDestroy(Activity screen) {
        if (owner.get() != screen) return;
        var dialog = current.get();
        current.clear(); owner.clear();
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }
}
