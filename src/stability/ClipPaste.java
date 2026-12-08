package com.local.litereader.perf;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** Main-thread only; only Home and Search can bind an editor. */
public final class ClipPaste {
    private static final String SETTINGS = "lite_reader_settings";
    private static final String CONSENT = "clipboard_smart_paste";
    private static final long FOCUS_SETTLE_MS = 150L;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<Activity, State> STATES = new WeakHashMap<>();

    private ClipPaste() {}

    public static void bind(Activity activity, EditText editor) {
        State state = state(activity);
        EditText previous = state.editor.get();
        if (previous != editor) {
            state.cancel();
            if (previous != null) previous.removeOnAttachStateChangeListener(state);
            state.editor = new WeakReference<>(editor);
            editor.addOnAttachStateChangeListener(state);
        }
        state.schedule();
    }

    public static void onResume(Activity activity) {
        State state = state(activity);
        state.resumed = true;
        state.schedule();
    }

    public static void onPause(Activity activity) {
        State state = STATES.get(activity);
        if (state == null) return;
        state.resumed = false;
        state.cancel();
    }

    public static void onWindowFocusChanged(Activity activity, boolean hasFocus) {
        State state = STATES.get(activity);
        if (state == null) return;
        if (hasFocus) state.schedule();
        else state.cancel();
    }

    private static State state(Activity activity) {
        State state = STATES.get(activity);
        if (state == null) {
            state = new State(activity);
            STATES.put(activity, state);
        }
        return state;
    }

    private static boolean allowed(Activity activity) {
        try {
            return activity.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(CONSENT, false);
        } catch (ClassCastException corruptedPreference) {
            return false;
        }
    }

    private static final class State implements Runnable, View.OnAttachStateChangeListener {
        private final WeakReference<Activity> activity;
        private WeakReference<EditText> editor = new WeakReference<>(null);
        private boolean resumed;
        private long consumedTimestamp;

        State(Activity activity) {
            this.activity = new WeakReference<>(activity);
        }

        @Override public void onViewAttachedToWindow(View view) {
            if (editor.get() == view) schedule();
        }

        @Override public void onViewDetachedFromWindow(View view) {
            if (editor.get() == view) cancel();
        }

        void cancel() {
            UI.removeCallbacks(this);
        }

        void schedule() {
            cancel();
            Activity host = activity.get();
            EditText target = editor.get();
            if (eligible(host, target)) UI.postDelayed(this, FOCUS_SETTLE_MS);
        }

        private boolean eligible(Activity host, EditText target) {
            return resumed && host != null && !host.isFinishing() && !host.isDestroyed()
                    && target != null && target.isAttachedToWindow() && target.length() == 0
                    && allowed(host);
        }

        @Override public void run() {
            Activity host = activity.get();
            EditText target = editor.get();
            if (!eligible(host, target) || !host.hasWindowFocus() || !target.isShown()) return;
            String id;
            long timestamp;
            try {
                ClipboardManager clipboard = host.getSystemService(ClipboardManager.class);
                if (clipboard == null) return;
                ClipDescription description = clipboard.getPrimaryClipDescription();
                if (description == null) return;
                timestamp = description.getTimestamp();
                if (timestamp == consumedTimestamp || !ClipPasteModel.isRecent(timestamp, System.currentTimeMillis())) return;

                ClipData clip = clipboard.getPrimaryClip();
                if (clip == null || clip.getItemCount() != 1 || clip.getDescription().getTimestamp() != timestamp) return;
                // getText stays in ClipData; it does not open URIs or process intents/HTML.
                id = ClipPasteModel.parse(clip.getItemAt(0).getText());
            } catch (RuntimeException unavailable) {
                return; // Focus/permissions can change while the platform services the request.
            }
            if (id == null || target != editor.get() || !eligible(host, target)
                    || !host.hasWindowFocus() || !target.isShown()) return;
            target.setText(id);
            target.setSelection(target.length());
            consumedTimestamp = timestamp;
        }
    }
}
