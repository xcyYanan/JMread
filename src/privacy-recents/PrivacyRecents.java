package com.local.litereader.perf;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.WeakHashMap;

/** UI-thread window protection, not a process/task lifecycle policy. */
public final class PrivacyRecents {
    private static final String PREFS = "lite_reader_settings";
    private static final String KEY = "privacy";
    private static final String TAG = "JMreadPerf";
    private static final int SECURE = WindowManager.LayoutParams.FLAG_SECURE;
    private static final WeakHashMap<Activity, PrivacyWindowState> WINDOWS = new WeakHashMap<>();

    private PrivacyRecents() { }

    private static boolean enabled(Activity activity) {
        return activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false);
    }

    public static void attach(Activity activity) {
        apply(activity, WINDOWS.computeIfAbsent(activity, ignored -> new PrivacyWindowState()), enabled(activity));
    }

    /** SharedPreferences.apply has updated the in-memory value before the settings click returns. */
    public static void settingsChanged(Activity activity) {
        boolean value = enabled(activity);
        WINDOWS.computeIfAbsent(activity, ignored -> new PrivacyWindowState());
        for (Activity screen : new ArrayList<>(WINDOWS.keySet())) {
            if (!screen.isDestroyed()) apply(screen, WINDOWS.get(screen), value);
        }
        Log.i(TAG, "privacy_recents setting=" + value);
    }

    private static void apply(Activity activity, PrivacyWindowState state, boolean value) {
        Window window = activity.getWindow();
        if (window == null || state == null) return;
        state.apply(value, Build.VERSION.SDK_INT >= 33, new PrivacyWindowState.WindowControl() {
            @Override public boolean secure() { return (window.getAttributes().flags & SECURE) != 0; }
            @Override public void secure(boolean enabled) {
                if (enabled) window.addFlags(SECURE);
                else window.clearFlags(SECURE);
            }
            @Override public void recents(boolean enabled) {
                try { Api33.setRecents(activity, enabled); }
                catch (RuntimeException | LinkageError unavailable) {
                    Log.w(TAG, "privacy_recents platform snapshot control unavailable: " + unavailable.getClass().getSimpleName());
                }
            }
        });
    }

    /** The manifest launcher used CLEAR_TOP; don't use it to return to an already open reader. */
    public static boolean returnToExistingTask(Activity launcher) {
        Intent intent = launcher.getIntent();
        if (intent == null || !Intent.ACTION_MAIN.equals(intent.getAction())
                || !intent.hasCategory(Intent.CATEGORY_LAUNCHER) || intent.getData() != null
                || !enabled(launcher)) return false;
        int current = launcher.getTaskId();
        if (!launcher.isTaskRoot() && liveScreenIn(current, launcher)) return true;
        try {
            ActivityManager manager = launcher.getSystemService(ActivityManager.class);
            if (manager == null) return false;
            for (ActivityManager.AppTask task : manager.getAppTasks()) {
                try {
                    ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                    if (info == null) continue;
                    int id = Build.VERSION.SDK_INT >= 29 ? Api29.id(info) : info.persistentId;
                    if (id == current) {
                        if (!launcher.isTaskRoot() && isAppBase(info, launcher)) return true;
                        continue;
                    }
                    if (!liveScreenIn(id, launcher) && !(Build.VERSION.SDK_INT >= 29 && Api29.hasAppScreen(info, launcher))) {
                        continue;
                    }
                    task.moveToFront();
                    Log.i(TAG, "privacy_recents existing_task_selected");
                    return true;
                } catch (RuntimeException removedDuringSelection) {
                    // The user/system can remove a task at any time; try another or launch normally.
                }
            }
        } catch (RuntimeException unavailable) {
            // Don't interfere with startup if the platform task API is unavailable.
        }
        return false;
    }

    private static boolean liveScreenIn(int id, Activity launcher) {
        for (Activity screen : new ArrayList<>(WINDOWS.keySet())) {
            if (screen.getClass() != launcher.getClass() && !screen.isDestroyed() && !screen.isFinishing()
                    && screen.getTaskId() == id) return true;
        }
        return false;
    }

    private static boolean isAppBase(ActivityManager.RecentTaskInfo info, Activity launcher) {
        Intent base = info.baseIntent;
        ComponentName component = base == null ? null : base.getComponent();
        return component != null && launcher.getPackageName().equals(component.getPackageName());
    }

    private static final class Api29 {
        static int id(ActivityManager.RecentTaskInfo info) { return info.taskId; }
        static boolean hasAppScreen(ActivityManager.RecentTaskInfo info, Activity launcher) {
            ComponentName top = info.topActivity;
            return info.numActivities > 0 && top != null && launcher.getPackageName().equals(top.getPackageName())
                    && !launcher.getClass().getName().equals(top.getClassName());
        }
    }

    private static final class Api33 {
        static void setRecents(Activity activity, boolean enabled) { activity.setRecentsScreenshotEnabled(enabled); }
    }
}
