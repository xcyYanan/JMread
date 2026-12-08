package com.local.litereader.perf;

import a.I;
import a.e1;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Toast;
import b.d;
import b.e;
import com.local.litereader.android.MainActivity;
import java.util.Collections;
import java.util.List;
import java.util.WeakHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;

/** Shared ranked-list rendering: first 50, then no more than 30 per scroll/tap. */
final class FeedPages {
    private static final WeakHashMap<LinearLayout, String> RANKED_PENDING = new WeakHashMap<>();
    private static final String[] RANDOM_ORDERS = { "mr", "mv", "mp", "tf" };
    private FeedPages() { }

    static final class Preserved {
        final Object tag;
        final Page footer;
        Preserved(Object tag, Page footer) { this.tag = tag; this.footer = footer; }
    }

    static final class Prepared {
        final FeedBatches<d> batches;
        final List<d> initial;
        final long filterMs;
        Prepared(FeedBatches<d> batches, List<d> initial, long filterMs) {
            this.batches = batches; this.initial = initial; this.filterMs = filterMs;
        }
    }

    private static Page footer(LinearLayout panel) {
        View last = panel.getChildCount() == 0 ? null : panel.getChildAt(panel.getChildCount() - 1);
        return last != null && last.getTag() instanceof Page ? (Page) last.getTag() : null;
    }

    static Preserved preserve(LinearLayout panel) {
        return PagedScrollView.isPull(panel) ? preserveRendered(panel) : null;
    }

    static Preserved preserveRendered(LinearLayout panel) {
        if (panel.getTag() == null || panel.getChildCount() == 0
                || panel.getChildAt(0) instanceof ProgressBar) return null;
        var page = footer(panel);
        if (page != null) {
            page.epoch.invalidate();
            page.button.setEnabled(false);
        }
        return new Preserved(page == null ? panel.getTag() : page.stamp, page);
    }

    static void restore(LinearLayout panel, Preserved previous) {
        panel.setTag(previous.tag);
        panel.animate().cancel();
        panel.setAlpha(1f);
        if (previous.footer != null && previous.footer.button.getParent() == panel) previous.footer.idle();
    }

    static void clearButton(LinearLayout panel) {
        var page = footer(panel);
        if (page != null) {
            page.epoch.invalidate();
            panel.removeView(page.button);
        }
        PagedScrollView.setMore(panel, null);
    }

    static void monthly(MainActivity activity, LinearLayout panel, ScrollView scroll) {
        ranked(activity, panel, scroll, "mv", "m", false);
    }

    static void random(MainActivity activity, LinearLayout panel, ScrollView scroll) {
        var order = RANDOM_ORDERS[ThreadLocalRandom.current().nextInt(RANDOM_ORDERS.length)];
        ranked(activity, panel, scroll, order, "a", true);
    }

    private static String label(String period) { return "a".equals(period) ? "random" : period; }

    private static void ranked(MainActivity activity, LinearLayout panel, ScrollView scroll,
                               String order, String period, boolean shuffled) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (RANKED_PENDING.get(panel) != null && RANKED_PENDING.get(panel).equals(panel.getTag())
                && ((String) panel.getTag()).startsWith(label(period) + "-")) return;
        boolean fresh = PagedScrollView.isPull(panel);
        var previous = preserve(panel);
        if (previous == null) clearButton(panel);
        String stamp = label(period) + "-" + System.nanoTime();
        panel.setTag(stamp);
        RANKED_PENDING.put(panel, stamp);
        int position = scroll == null ? 0 : scroll.getScrollY();
        panel.animate().cancel();
        if (panel.getChildCount() == 0) {
            var progress = new ProgressBar(activity);
            e1.G(progress);
            panel.addView(progress);
        } else panel.animate().alpha(0.58f).setDuration(120L).start();
        Object trace = new Object();
        PerfTrace.home(trace);
        try {
            I.c.execute(() -> {
                PerfTrace.queued(trace);
                try {
                    long start = now();
                    e first = shuffled ? (fresh ? I.a.qaRankingFresh(order, period, 1) : I.a.u(order, period, 1))
                            : (fresh ? I.a.qaMonthlyFresh() : I.a.u("mv", "m", 1));
                    long network = now() - start;
                    start = now();
                    var checked = TagFilter.verifyAll(activity, unique(first.a));
                    long filter = now() - start;
                    PerfTrace.ready(trace);
                    activity.runOnUiThread(() -> {
                        RANKED_PENDING.remove(panel, stamp);
                        if (!active(activity, panel, stamp)) return;
                        var firstBatch = prepare(activity, first, checked, -1, -1, shuffled);
                        long renderStart = now();
                        activity.E(position, panel, scroll, stamp, firstBatch.initial);
                        View empty = firstBatch.initial.isEmpty() && panel.getChildCount() > 0 ? panel.getChildAt(0) : null;
                        show(activity, panel, stamp, order, period, "", firstBatch, empty, shuffled);
                        reportFirst(period, firstBatch, first.a.size(), first.qaTotal, fresh, network,
                                filter, now() - renderStart);
                    });
                } catch (Exception failure) {
                    PerfTrace.failed(trace);
                    activity.runOnUiThread(() -> failRanked(activity, panel, stamp, previous, shuffled));
                }
            });
        } catch (RejectedExecutionException failure) {
            PerfTrace.failed(trace);
            failRanked(activity, panel, stamp, previous, shuffled);
        }
    }

    private static void failRanked(MainActivity activity, LinearLayout panel, String stamp, Preserved previous, boolean shuffled) {
        RANKED_PENDING.remove(panel, stamp);
        if (!active(activity, panel, stamp)) return;
        if (previous != null) {
            restore(panel, previous);
            Toast.makeText(activity, "刷新失败 · 已保留当前推荐", Toast.LENGTH_SHORT).show();
            return;
        }
        panel.removeAllViews();
        panel.animate().cancel();
        panel.setAlpha(1f);
        String title = shuffled ? "随机推荐" : "每月推荐";
        panel.addView(e1.n(activity, "RECOMMENDATIONS", title + "加载失败", "请检查网络，或点「" + title + "」重试。"));
    }

    static long now() { return SystemClock.elapsedRealtime(); }
    static List<d> unique(List<d> rows) { return new FeedCursor().unique(rows, FeedPages::key); }

    private static List<d> order(MainActivity activity, List<d> checked, boolean shuffled) {
        var ranked = shuffled ? TagFilter.display(activity, checked) : TagFilter.homeAll(activity, checked);
        if (shuffled) Collections.shuffle(ranked);
        return ranked;
    }

    static Prepared prepare(MainActivity activity, e first, List<d> checked, int cachedRaw, int cachedTotal, boolean shuffled) {
        long start = now();
        return prepareOrdered(first, order(activity, checked, shuffled), cachedRaw, cachedTotal, start);
    }

    static Prepared prepareOrdered(e first, List<d> ordered, int cachedRaw, int cachedTotal, long start) {
        int raw = first == null ? (cachedRaw >= 0 ? cachedRaw : ordered.size()) : first.a.size();
        int total = first == null ? cachedTotal : first.qaTotal;
        var batches = new FeedBatches<d>(raw, total, first == null ? ordered : first.a, ordered, FeedPages::key);
        var initial = batches.take(FeedBatches.INITIAL, rows -> rows);
        return new Prepared(batches, initial, now() - start);
    }

    static void reportFirst(String period, Prepared first, int raw, int total, boolean refresh,
                            long network, long filter, long render) {
        Log.i("JMreadPerf", "recommendation_page period=" + label(period) + " page=1 raw=" + raw
                + " total=" + total + " added=" + first.initial.size() + " refresh=" + refresh
                + " network_ms=" + network + " filter_ms=" + (filter + first.filterMs) + " render_ms=" + render);
        Log.i("JMreadPerf", "recommendation_batch period=" + label(period) + " kind=first added=" + first.initial.size()
                + " shown=" + first.initial.size() + " buffered=" + first.batches.buffered());
    }

    static void show(MainActivity activity, LinearLayout panel, String stamp, String order, String period,
                     String day, Prepared prepared, View clearOnAppend, boolean shuffled) {
        if (!prepared.batches.more()) return;
        var page = new Page(activity, panel, stamp, order, period, day, prepared, clearOnAppend, shuffled);
        panel.addView(page.button);
        page.idle();
    }

    static String key(d row) { return TagRules.id(row.a); }
    private static boolean active(MainActivity activity, LinearLayout panel, String stamp) {
        return !activity.isFinishing() && !activity.isDestroyed() && panel.isAttachedToWindow()
                && stamp.equals(panel.getTag());
    }

    private static final class Page {
        final MainActivity activity;
        final LinearLayout panel;
        final String stamp, order, period, day;
        final FeedBatches<d> rows;
        final Button button;
        final View clearOnAppend;
        final boolean shuffled;
        final RequestEpoch epoch = new RequestEpoch();
        final Runnable auto = () -> load(true);
        boolean retryRequired;
        int shown, remaining, appended;

        Page(MainActivity activity, LinearLayout panel, String stamp, String order, String period, String day,
             Prepared first, View clearOnAppend, boolean shuffled) {
            this.activity = activity; this.panel = panel; this.stamp = stamp; this.order = order; this.period = period;
            this.day = day; this.rows = first.batches; this.shown = first.initial.size();
            this.clearOnAppend = clearOnAppend; this.shuffled = shuffled;
            button = e1.f(activity, "加载更多", false);
            button.setTag(this);
            button.setOnClickListener(view -> load(false));
        }

        boolean valid() { return active(activity, panel, stamp) && button.getParent() == panel; }
        boolean expired() { return "t".equals(period) && !day.equals(MainActivity.l()); }

        void idle() {
            button.setEnabled(true);
            button.setText(retryRequired ? "加载失败 · 重试" : "加载更多");
            PagedScrollView.setMore(panel, retryRequired ? null : auto);
        }

        void load(boolean automatic) {
            if (!valid() || !button.isEnabled() || !rows.more() || (automatic && retryRequired)) return;
            if (expired()) { expire(); return; }
            long request = epoch.begin();
            retryRequired = false;
            remaining = FeedBatches.APPEND;
            appended = 0;
            button.setEnabled(false);
            button.setText("加载中…");
            render(request, 0, null, null, 0, 0);
        }

        void fetch(long request, int page) {
            try {
                I.c.execute(() -> {
                    try {
                        long start = now();
                        e result = shuffled ? I.a.u(order, period, page)
                                : ("t".equals(period) ? I.a.qaDailyFreshPage(page) : I.a.u("mv", period, page));
                        long network = now() - start;
                        start = now();
                        var checked = TagFilter.verifyAll(activity, unique(result.a));
                        long filter = now() - start;
                        activity.runOnUiThread(() -> render(request, page, result, checked, network, filter));
                    } catch (Exception failure) {
                        activity.runOnUiThread(() -> failed(request, page));
                    }
                });
            } catch (RejectedExecutionException failure) { failed(request, page); }
        }

        void expire() {
            clearButton(panel);
            Toast.makeText(activity, "日期已更新，请下拉刷新每日推荐。", Toast.LENGTH_SHORT).show();
        }

        void render(long request, int page, e result, List<d> checked, long network, long verified) {
            if (!valid() || !epoch.current(request)) return;
            if (expired()) { expire(); return; }
            long start = now();
            if (result != null && !rows.receive(page, result.qaTotal, result.a, order(activity, checked, shuffled), false)) return;
            var display = rows.take(remaining, visible -> TagFilter.display(activity, visible));
            long filter = verified + now() - start;
            start = now();
            if (!display.isEmpty()) {
                panel.removeView(button);
                if (clearOnAppend != null && clearOnAppend.getParent() == panel) panel.removeView(clearOnAppend);
                for (d row : display) activity.d(panel, row);
                panel.addView(button);
                if ("t".equals(period)) DailyRefresh.appended(panel, display);
                shown += display.size();
                appended += display.size();
                remaining -= display.size();
            }
            long render = now() - start;
            if (result != null) Log.i("JMreadPerf", "recommendation_page period=" + label(period) + " page=" + page
                    + " raw=" + result.a.size() + " total=" + result.qaTotal + " added=" + display.size()
                    + " next=" + rows.nextPage() + " repeated=" + rows.replayed() + " network_ms=" + network
                    + " filter_ms=" + filter + " render_ms=" + render);
            if (!display.isEmpty()) Log.i("JMreadPerf", "recommendation_batch period=" + label(period)
                    + " kind=append source=" + (result == null ? "memory" : "network") + " added=" + display.size()
                    + " shown=" + shown + " buffered=" + rows.buffered() + " render_ms=" + render);
            if (remaining > 0 && rows.nextPage() != 0) { fetch(request, rows.nextPage()); return; }
            if (rows.more()) idle();
            else {
                clearButton(panel);
                if (appended == 0) Toast.makeText(activity, "没有更多推荐了。", Toast.LENGTH_SHORT).show();
            }
        }

        void failed(long request, int page) {
            if (!valid() || !epoch.current(request)) return;
            retryRequired = true;
            idle();
            Log.i("JMreadPerf", "recommendation_page period=" + label(period) + " page=" + page + " outcome=network_error");
        }
    }
}
