package com.local.litereader.perf;

import a.e1;
import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import b.d;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Re-run the same related loader without discarding the old list if new searches fail. */
public final class RelatedRefresh {
    private static final ThreadLocal<State> COLLECTING = new ThreadLocal<>();
    private static final String READY = "↓ 下拉或点击刷新相关漫画";
    private static final String MORE = "继续加载相关漫画";
    private static final int FIRST = 50, APPEND = 30, NO_BATCH = -2;

    /** Keeps the original renderer and an independent input buffer, both used only on the UI thread. */
    private static final class Source {
        final RelatedBatchCursor<d> cursor;
        final ArrayList<d> renderInput;
        final Runnable renderer;
        Source(List<d> rows, ArrayList<d> renderInput, Runnable renderer) {
            cursor = new RelatedBatchCursor<>(rows); this.renderInput = renderInput; this.renderer = renderer;
        }
    }

    private static final class State {
        final Activity activity;
        final LinearLayout list;
        final Button strip, footer;
        final Executor executor;
        final Runnable loader;
        boolean running, refresh, appending;
        volatile int freshReplies;
        long startedAt, collectAt;
        Source source;
        int renderMode = NO_BATCH, renderedInBatch, visibleRows;

        State(Activity activity, LinearLayout list, Button strip, Button footer, Executor executor, Runnable loader) {
            this.activity = activity; this.list = list; this.strip = strip; this.footer = footer;
            this.executor = executor; this.loader = loader;
        }

        boolean attached() { return !activity.isFinishing() && !activity.isDestroyed() && list.isAttachedToWindow(); }

        void start(String trigger) {
            if (running || appending || !attached()) return;
            running = true;
            final boolean fresh = !"initial".equals(trigger);
            refresh = fresh;
            freshReplies = 0;
            startedAt = SystemClock.elapsedRealtime();
            strip.setEnabled(false);
            strip.setText(fresh ? "正在刷新相关漫画…" : "正在加载相关漫画…");
            footer.setEnabled(false);
            if (fresh) Log.i("JMreadPerf", "related_refresh state=start trigger=" + trigger);
            try {
                executor.execute(() -> {
                    COLLECTING.set(this);
                    collectAt = SystemClock.elapsedRealtime();
                    try { loader.run(); }
                    catch (RuntimeException failure) { activity.runOnUiThread(this::unexpectedFailure); }
                    finally { COLLECTING.remove(); }
                });
            } catch (RuntimeException unavailable) {
                unexpectedFailure();
            }
        }

        private void unexpectedFailure() {
            if (!attached() || !running) return;
            if (!refresh) {
                list.removeAllViews();
                var message = new TextView(activity);
                message.setText("暂时无法加载相关漫画");
                message.setTextColor(e1.d);
                list.addView(message);
            }
            finish(refresh, true, 0);
        }

        void finish(boolean retained, boolean failed, int rows) {
            running = false;
            strip.setEnabled(true);
            footer.setEnabled(true);
            if (!refresh) { strip.setText(READY); return; }
            String outcome;
            if (retained) {
                outcome = failed ? "failed" : "unavailable";
                strip.setText(failed ? "刷新失败，保留原列表 · 重试" : "暂时没有可刷新的结果 · 重试");
            } else {
                outcome = "ok";
                strip.setText("已刷新 · 下拉或点击可再刷新");
            }
            Log.i("JMreadPerf", "related_refresh state=" + outcome + " fresh_queries=" + freshReplies
                    + " rows=" + rows + " old_preserved=" + retained + " ms=" + (SystemClock.elapsedRealtime() - startedAt));
        }

        private List<d> verify(Source input, int count) {
            // TagFilter retains its fail-closed metadata policy. Do not start another lookup window
            // after spending significant time on this one, even if fewer than count rows cleared.
            final long deadlineToStartAnotherWindow = SystemClock.elapsedRealtime() + 1_000;
            return input.cursor.next(count, rows -> {
                var known = TagFilter.display(activity, rows);
                return known.size() == rows.size() ? known : TagFilter.verifyAll(activity, rows);
            }, () -> SystemClock.elapsedRealtime() < deadlineToStartAnotherWindow && !Thread.currentThread().isInterrupted());
        }

        void collected(Source next, int candidateCount, Exception failure) {
            long verifyAt = SystemClock.elapsedRealtime();
            Log.i("JMreadPerf", "related_source phase=" + (refresh ? "refresh" : "initial")
                    + " candidates=" + candidateCount + " source_error=" + (failure != null) + " collect_ms=" + (verifyAt - collectAt));
            List<d> rows = verify(next, FIRST);
            long verifiedMs = SystemClock.elapsedRealtime() - verifyAt;
            activity.runOnUiThread(() -> {
                if (!attached() || !running) return;
                boolean retain = RelatedRefreshPolicy.retain(refresh, freshReplies, failure != null, rows.isEmpty());
                if (retain) {
                    finish(true, failure != null, rows.size());
                    logBatch("first", next, rows.size(), 0, verifiedMs, 0, "retained");
                    return;
                }
                source = next;
                long drawAt = SystemClock.elapsedRealtime();
                int drawn = render(next, rows, false);
                long drawMs = SystemClock.elapsedRealtime() - drawAt;
                visibleRows = drawn;
                finish(false, failure != null, drawn);
                updateFooter(false);
                logBatch("first", next, rows.size(), drawn, verifiedMs, drawMs, "ok");
            });
        }

        void more() {
            final Source current = source;
            if (!attached() || running || appending || current == null || !current.cursor.hasMore()) return;
            appending = true;
            strip.setEnabled(false);
            footer.setEnabled(false);
            footer.setText("正在加载更多相关漫画…");
            long knownAt = SystemClock.elapsedRealtime();
            try {
                List<d> known = current.cursor.tryKnown(APPEND, rows -> TagFilter.display(activity, rows));
                if (known != null) {
                    publishMore(current, known, SystemClock.elapsedRealtime() - knownAt, "cache");
                    return;
                }
                executor.execute(() -> {
                    long verifyAt = SystemClock.elapsedRealtime();
                    try {
                        List<d> rows = verify(current, APPEND);
                        long verifyMs = SystemClock.elapsedRealtime() - verifyAt;
                        activity.runOnUiThread(() -> publishMore(current, rows, verifyMs, "verify"));
                    } catch (RuntimeException unavailable) {
                        activity.runOnUiThread(this::appendFailure);
                    }
                });
            } catch (RuntimeException unavailable) { appendFailure(); }
        }

        private void appendFailure() {
            appending = false;
            if (!attached()) return;
            strip.setEnabled(true);
            footer.setEnabled(true);
            footer.setText("加载更多失败 · 重试");
            Log.i("JMreadPerf", "related_batch phase=append status=failed rows=0 total=" + visibleRows);
        }

        private void publishMore(Source current, List<d> rows, long verifyMs, String mode) {
            appending = false;
            if (!attached() || source != current) return;
            strip.setEnabled(true);
            long drawAt = SystemClock.elapsedRealtime();
            int drawn = rows.isEmpty() ? 0 : render(current, rows, visibleRows > 0);
            long drawMs = SystemClock.elapsedRealtime() - drawAt;
            visibleRows += drawn;
            updateFooter(drawn == 0);
            logBatch("append", current, rows.size(), drawn, verifyMs, drawMs, mode);
        }

        private int render(Source input, List<d> rows, boolean append) {
            renderMode = append ? 1 : 0;
            renderedInBatch = 0;
            input.renderInput.addAll(rows);
            try { input.renderer.run(); return renderedInBatch; }
            finally { renderMode = NO_BATCH; input.renderInput.clear(); }
        }

        private void updateFooter(boolean noRows) {
            boolean more = source != null && source.cursor.hasMore();
            footer.setVisibility(more ? View.VISIBLE : View.GONE);
            footer.setEnabled(more);
            if (more) footer.setText(noRows ? "这一批暂无可显示结果 · 继续加载" : MORE);
        }

        private void logBatch(String phase, Source input, int ready, int drawn, long verifyMs, long drawMs, String mode) {
            Log.i("JMreadPerf", "related_batch phase=" + phase + " mode=" + mode + " ready=" + ready
                    + " rows=" + drawn + " total=" + visibleRows + " source_position=" + input.cursor.position()
                    + " has_more=" + input.cursor.hasMore() + " verify_ms=" + verifyMs + " draw_ms=" + drawMs);
        }
    }

    public static void bind(Activity activity, View title, LinearLayout panel, Executor executor, Runnable loader) {
        if (!(panel.getParent() instanceof LinearLayout)) { executor.execute(loader); return; }
        var wrapper = (LinearLayout) panel.getParent();
        var strip = e1.f(activity, READY, false);
        strip.setMinHeight((int) (44 * activity.getResources().getDisplayMetrics().density));
        strip.setTextSize(13);
        var footer = e1.f(activity, MORE, false);
        footer.setMinHeight((int) (44 * activity.getResources().getDisplayMetrics().density));
        footer.setTextSize(13);
        footer.setVisibility(View.GONE);
        var state = new State(activity, panel, strip, footer, executor, loader);
        panel.setTag(state); // dedicated related results container, not individual card tags
        wrapper.addView(strip, wrapper.indexOfChild(panel),
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        wrapper.addView(footer, wrapper.indexOfChild(panel) + 1,
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        strip.setOnClickListener(v -> state.start("tap"));
        footer.setOnClickListener(v -> state.more());
        RelatedScrollView.bind(panel, title, strip, () -> state.start("pull"), state::more);
        if (panel.isAttachedToWindow()) state.start("initial");
        else panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                view.removeOnAttachStateChangeListener(this);
                state.start("initial");
            }
            @Override public void onViewDetachedFromWindow(View view) { }
        });
    }

    // Only the explicitly refreshed related job changes its two search call sites.
    public static boolean fresh() {
        var state = COLLECTING.get();
        return state != null && state.refresh;
    }

    public static void freshReply() {
        var state = COLLECTING.get();
        if (state != null && state.refresh) state.freshReplies++;
    }

    public static boolean acceptCandidates(LinearLayout panel, List<d> rows, ArrayList<d> output,
                                           Exception failure, Runnable renderer) {
        var state = COLLECTING.get();
        if (state == null || state.list != panel) return false;
        state.collected(new Source(rows, output, renderer), rows.size(), failure);
        return true;
    }

    public static int beforeBatchRender(LinearLayout panel, List<?> results, Exception failure) {
        if (panel.getTag() instanceof State) {
            var state = (State) panel.getTag();
            if (state.renderMode != NO_BATCH) {
                state.renderedInBatch = results.size();
                return state.renderMode == 1 && results.isEmpty() ? -1 : state.renderMode;
            }
        }
        return beforeRender(panel, results, failure) ? 0 : -1;
    }

    public static boolean beforeRender(LinearLayout panel, List<?> results, Exception failure) {
        if (!(panel.getTag() instanceof State)) return true;
        var state = (State) panel.getTag();
        if (!state.attached() || !state.running) return false;
        boolean retain = RelatedRefreshPolicy.retain(state.refresh, state.freshReplies, failure != null, results.isEmpty());
        state.finish(retain, failure != null, results.size());
        return !retain;
    }
}
