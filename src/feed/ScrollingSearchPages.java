package com.local.litereader.perf;

import a.I;
import a.e1;
import android.util.Log;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import b.d;
import b.e;
import com.local.litereader.android.MainActivity;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

/** Keeps search parameters and committed cards across an in-flight pull or append. */
public final class ScrollingSearchPages {
    private ScrollingSearchPages() { }

    public static void invalidate(LinearLayout results) {
        if (results.getTag() instanceof Session) results.setTag(null);
        PagedScrollView.unbind(results);
    }

    public static void start(MainActivity activity, String query, int scope, String order, String time,
                             LinearLayout results, TextView status, EditText input) {
        var session = new Session(activity, query, scope, order, time, results, status, input);
        results.setTag(session);
        PagedScrollView.bind(results, session::refresh, session::autoNext);
        session.next();
    }

    private static String key(d row) {
        String id = TagRules.id(row.a);
        return id.isEmpty() ? TagRules.normalize(row.a) : id;
    }

    private static final class Session {
        final MainActivity activity;
        final String query, order, time;
        final int scope;
        final LinearLayout results;
        final TextView status;
        final EditText input;
        final RequestEpoch epoch = new RequestEpoch();
        FeedBatches<d> rows = new FeedBatches<>(ScrollingSearchPages::key);
        Button footer;
        int visible, remaining;
        boolean busy, pulling, committed, retryRequired;

        Session(MainActivity activity, String query, int scope, String order, String time, LinearLayout results,
                TextView status, EditText input) {
            this.activity = activity; this.query = query; this.scope = scope; this.order = order; this.time = time;
            this.results = results; this.status = status; this.input = input;
        }

        boolean alive() {
            return results.getTag() == this && results.isAttachedToWindow()
                    && !activity.isFinishing() && !activity.isDestroyed();
        }

        boolean ready() {
            if (!alive()) return false;
            if (TagFilter.blockedQuery(activity, query)) { blocked(); return false; }
            return true;
        }

        void autoNext() { if (!retryRequired) next(); }

        void next() {
            if (busy || !rows.more() || !ready()) return;
            if (!committed) { first(false); return; }
            long request = begin(false);
            remaining = FeedBatches.APPEND;
            append(request, 0, null, null, 0, 0);
        }

        void refresh() { if (!pulling && ready()) first(true); }

        void first(boolean fresh) {
            long request = begin(fresh);
            if (fresh) status.setText("正在刷新…");
            load(request, 1, fresh);
        }

        long begin(boolean fresh) {
            busy = true;
            pulling = fresh;
            retryRequired = false;
            if (footer != null) {
                footer.setEnabled(false);
                footer.setText(fresh ? "正在刷新…" : "正在加载…");
            }
            return epoch.begin();
        }

        void load(long request, int page, boolean fresh) {
            var trace = new Object();
            if (page == 1) PerfTrace.search(trace);
            try {
                I.b.execute(() -> fetch(request, page, fresh, trace));
            } catch (RejectedExecutionException rejected) {
                if (page == 1) PerfTrace.failed(trace);
                failed(request, page, fresh);
            }
        }

        void fetch(long request, int page, boolean fresh, Object trace) {
            if (page == 1) PerfTrace.queued(trace);
            try {
                long start = FeedPages.now();
                e result = fresh ? I.a.qaSearchFresh(query, scope, order, time, page) : I.a.z(query, scope, order, time, page);
                long network = FeedPages.now() - start;
                start = FeedPages.now();
                var checked = TagFilter.verifyAll(activity, new FeedCursor().unique(result.a, ScrollingSearchPages::key));
                long filter = FeedPages.now() - start;
                if (page == 1) PerfTrace.ready(trace);
                activity.runOnUiThread(() -> {
                    if (page == 1) receivedFirst(request, fresh, result, checked, network, filter);
                    else append(request, page, result, checked, network, filter);
                });
            } catch (Exception unavailable) {
                if (page == 1) PerfTrace.failed(trace);
                activity.runOnUiThread(() -> failed(request, page, fresh));
            }
        }

        void receivedFirst(long request, boolean fresh, e result, List<d> checked, long network, long verified) {
            if (!epoch.current(request) || !ready()) return;
            long start = FeedPages.now();
            rows = new FeedBatches<>(ScrollingSearchPages::key);
            rows.receive(1, result.qaTotal, result.a, checked, result.qaTotal == -2);
            var display = rows.take(FeedBatches.INITIAL, visibleRows -> TagFilter.display(activity, visibleRows));
            long filter = verified + FeedPages.now() - start;
            start = FeedPages.now();
            committed = true;
            results.removeAllViews();
            footer = null;
            for (d row : display) activity.d(results, row);
            visible = display.size();
            finishAction();
            long render = FeedPages.now() - start;
            pageLog(1, fresh, result, display.size(), network, filter, render);
            batchLog("first", "network", display.size(), render);
            if (!fresh) {
                try { activity.H(query, scope); } catch (RuntimeException ignored) { }
            }
        }

        void append(long request, int page, e result, List<d> checked, long network, long verified) {
            if (!epoch.current(request) || !ready()) return;
            long start = FeedPages.now();
            if (result != null && !rows.receive(page, result.qaTotal, result.a, checked, result.qaTotal == -2)) return;
            var display = rows.take(remaining, visibleRows -> TagFilter.display(activity, visibleRows));
            long filter = verified + FeedPages.now() - start;
            start = FeedPages.now();
            if (!display.isEmpty()) {
                if (footer != null) results.removeView(footer);
                for (d row : display) activity.d(results, row);
                if (footer != null) results.addView(footer);
                visible += display.size();
                remaining -= display.size();
                status.setText("显示 " + visible + " 个结果");
            }
            long render = FeedPages.now() - start;
            if (result != null) pageLog(page, false, result, display.size(), network, filter, render);
            if (!display.isEmpty()) batchLog("append", result == null ? "memory" : "network", display.size(), render);
            if (remaining > 0 && rows.nextPage() != 0) { load(request, rows.nextPage(), false); return; }
            finishAction();
        }

        void pageLog(int page, boolean fresh, e result, int added, long network, long filter, long render) {
            Log.i("JMreadPerf", "search_page page=" + page + " scope=" + scope + " raw=" + result.a.size()
                    + " total=" + result.qaTotal + " added=" + added + " next=" + rows.nextPage()
                    + " repeated=" + rows.replayed() + " refresh=" + fresh + " network_ms=" + network
                    + " filter_ms=" + filter + " render_ms=" + render);
        }

        void batchLog(String kind, String source, int added, long render) {
            Log.i("JMreadPerf", "search_batch scope=" + scope + " kind=" + kind + " source=" + source + " added="
                    + added + " shown=" + visible + " buffered=" + rows.buffered() + " render_ms=" + render);
        }

        void finishAction() {
            busy = false;
            pulling = false;
            removeFooter();
            status.setText(visible > 0 ? "显示 " + visible + " 个结果" : rows.more()
                    ? "本页没有符合筛选条件的结果" : "没有搜索结果");
            if (rows.more()) makeFooter("加载更多");
            else if (visible == 0) results.addView(activity.K(input));
        }

        void failed(long request, int page, boolean fresh) {
            if (!alive() || !epoch.current(request)) return;
            busy = false;
            pulling = false;
            retryRequired = true;
            removeFooter();
            if (fresh && committed) {
                status.setText("刷新失败 · 已保留当前结果");
                if (rows.more()) makeFooter("加载更多");
            } else {
                if (page == 1) results.removeAllViews();
                status.setText(page == 1 ? "搜索失败，请重试" : "加载失败 · 已显示 " + visible + " 个结果");
                makeFooter("重试加载");
            }
        }

        void blocked() {
            invalidate(results);
            results.removeAllViews();
            status.setText("已按喜好黑名单过滤");
            results.addView(activity.K(input));
        }

        void removeFooter() {
            if (footer != null) results.removeView(footer);
            footer = null;
        }

        void makeFooter(String label) {
            footer = e1.f(activity, label, false);
            footer.setOnClickListener(view -> next());
            results.addView(footer);
        }
    }
}
