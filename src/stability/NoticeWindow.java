package com.local.litereader.perf;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.ref.WeakReference;

/** Independent notice window: don't inherit the app's transparent alert background. */
public final class NoticeWindow {
    private static final String PREFS = "lite_reader_settings";
    private static final String ACK = "first_run_disclaimer_ack_v2";
    private static final String TITLE = "免责声明";
    private static final String SUMMARY =
            "JMread 是非官方阅读客户端，不提供或托管漫画内容。请仅访问和保存你有权查看的内容，并遵守平台条款及适用法律。\n\n"
            + "完整说明可在「设置 → 免责声明」查看。";
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final int INK = 0xff161616;
    private static final int BODY = 0xff414141;
    private static WeakReference<Activity> owner = new WeakReference<>(null);
    private static WeakReference<Dialog> current = new WeakReference<>(null);

    private NoticeWindow() { }

    public static void onResume(Activity screen) {
        var prefs = screen.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(ACK, false)) return;
        var decor = screen.getWindow().getDecorView();
        decor.post(() -> {
            if (!prefs.getBoolean(ACK, false)) {
                show(screen, SUMMARY, "知道了", () -> prefs.edit().putBoolean(ACK, true).apply());
            }
        });
    }

    public static void onDestroy(Activity screen) {
        if (owner.get() != screen) return;
        var dialog = current.get();
        current.clear();
        owner.clear();
        if (dialog != null) dialog.dismiss();
    }

    public static void addSettingsButton(Activity screen, LinearLayout card, TextView originalBody) {
        int bodyIndex = card.indexOfChild(originalBody);
        if (bodyIndex < 0) return;
        var button = action(screen, "查看免责声明", false);
        button.setOnClickListener(v -> show(screen, originalBody.getText(), "关闭", null));
        var params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(screen, 8);
        card.addView(button, bodyIndex, params);
    }

    private static void show(Activity screen, CharSequence message, String label, Runnable ack) {
        if (screen.isFinishing() || screen.isDestroyed()
                || !screen.getWindow().getDecorView().isAttachedToWindow()) return;
        var prior = current.get();
        if (prior != null && prior.isShowing()) {
            if (owner.get() == screen) return;
            prior.dismiss();
        }

        var dialog = new Dialog(screen, android.R.style.Theme_Material_Light_Dialog_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setTitle(TITLE);
        var window = dialog.getWindow();
        window.setBackgroundDrawable(rounded(screen, Color.WHITE, 22, 0xffdedede));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(0.48f);
        window.setGravity(Gravity.CENTER);

        var card = new LinearLayout(screen);
        card.setOrientation(LinearLayout.VERTICAL);
        int widthDp = screen.getResources().getConfiguration().screenWidthDp;
        int padding = dp(screen, widthDp >= 360 ? 24 : 16);
        card.setPadding(padding, dp(screen, 20), padding, dp(screen, 16));

        // Limit only the scrollable title/body; the dismissal control remains on screen.
        var scroll = new ScrollView(screen) {
            @Override protected void onMeasure(int w, int h) {
                int screenDp = screen.getResources().getConfiguration().screenHeightDp;
                int limit = dp(screen, Math.min(420, Math.max(72, screenDp * 2 / 3)));
                if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) {
                    limit = Math.min(limit, MeasureSpec.getSize(h));
                }
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        var copy = new LinearLayout(screen);
        copy.setOrientation(LinearLayout.VERTICAL);
        var title = new TextView(screen);
        title.setText(TITLE);
        title.setTextColor(INK);
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        copy.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        var body = new TextView(screen);
        body.setText(message);
        body.setTextSize(15);
        body.setTextColor(BODY);
        body.setLineSpacing(dp(screen, 3), 1f);
        var bodyParams = new LinearLayout.LayoutParams(MATCH, WRAP);
        bodyParams.topMargin = dp(screen, 10);
        copy.addView(body, bodyParams);
        scroll.addView(copy);
        card.addView(scroll, new LinearLayout.LayoutParams(MATCH, WRAP, 1f));

        var close = action(screen, label, true);
        close.setOnClickListener(v -> {
            if (ack != null) ack.run();
            dialog.dismiss();
        });
        var actionParams = new LinearLayout.LayoutParams(MATCH, WRAP);
        actionParams.topMargin = dp(screen, 16);
        card.addView(close, actionParams);
        dialog.setContentView(card);
        dialog.setOnDismissListener(ignored -> {
            if (current.get() == dialog) {
                current.clear();
                owner.clear();
            }
        });
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException race) {
            Log.w("JMreadNotice", "Activity window closed before the notice could open", race);
            return;
        }
        owner = new WeakReference<>(screen);
        current = new WeakReference<>(dialog);
        int available = widthDp > 0 ? dp(screen, widthDp) : screen.getWindow().getDecorView().getWidth();
        if (available > 0) {
            int margin = Math.min(dp(screen, 24), available / 8);
            window.setLayout(Math.min(dp(screen, 480), available - 2 * margin), WRAP);
        }
    }

    private static Button action(Context context, String label, boolean filled) {
        var button = new Button(context);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(16);
        button.setTextColor(filled ? Color.WHITE : INK);
        button.setMinimumHeight(dp(context, 48));
        button.setMinHeight(dp(context, 48));
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        button.setPaddingRelative(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
        button.setStateListAnimator(null);
        var shape = rounded(context, filled ? INK : Color.WHITE, 14, filled ? INK : 0xffc8c8c8);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(filled ? 0x30ffffff : 0x24000000), shape, null));
        return button;
    }

    private static GradientDrawable rounded(Context context, int fill, int radius, int stroke) {
        var shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(context, radius));
        shape.setStroke(Math.max(1, dp(context, 1)), stroke);
        return shape;
    }

    private static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }
}
