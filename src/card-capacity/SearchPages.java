package com.local.litereader.perf;

import a.I;
import a.e1;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import b.d;
import b.e;
import com.local.litereader.android.MainActivity;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

/** Search uses the existing paged API. Page 1 starts on submit; each later page needs a user action. */
public final class SearchPages {
    private SearchPages() {}

    public static void invalidate(LinearLayout results) {
        if (results.getTag() instanceof Session) results.setTag(null);
    }

    public static void start(MainActivity activity, String query, int scope, String order, String time,
                             LinearLayout results, TextView status, EditText input) {
        var session = new Session(activity, query, scope, order, time, results, status, input);
        results.setTag(session);
        session.request();
    }

    private static final class Session {
        final MainActivity activity;
        final String query, order, time;
        final int scope;
        final LinearLayout results;
        final TextView status;
        final EditText input;
        final SearchPageState pages = new SearchPageState();
        Button footer;

        Session(MainActivity activity, String query, int scope, String order, String time, LinearLayout results,
                TextView status, EditText input) {
            this.activity = activity; this.query = query; this.scope = scope; this.order = order; this.time = time;
            this.results = results; this.status = status; this.input = input;
        }

        boolean alive() {
            return results.getTag() == this && results.isAttachedToWindow()
                    && !activity.isFinishing() && !activity.isDestroyed();
        }

        void request() {
            if (!alive()) return;
            if (TagFilter.blockedQuery(activity, query)) { blocked(); return; }
            int page = pages.begin();
            if (page == 0) return;
            if (footer != null) {
                footer.setEnabled(false);
                footer.setText("正在加载…");
            }
            if (page == 1) PerfTrace.search(this);
            try {
                I.b.execute(() -> fetch(page));
            } catch (RejectedExecutionException rejected) {
                if (page == 1) PerfTrace.failed(this);
                failed(page);
            }
        }

        void fetch(int page) {
            if (page == 1) PerfTrace.queued(this);
            try {
                e result = I.a.z(query, scope, order, time, page);
                List<d> verified = TagFilter.verifyAll(activity, result.a);
                int raw = result.a.size(), total = result.b;
                if (page == 1) PerfTrace.ready(this);
                activity.runOnUiThread(() -> received(page, raw, total, verified));
            } catch (Exception unavailable) {
                if (page == 1) PerfTrace.failed(this);
                activity.runOnUiThread(() -> failed(page));
            }
        }

        void received(int page, int raw, int total, List<d> rows) {
            if (!alive() || !pages.complete(page, raw, total)) return;
            if (TagFilter.blockedQuery(activity, query)) { blocked(); return; }
            clearLoading(page);
            for (d row : TagFilter.display(activity, rows)) {
                if (pages.add(row.a)) activity.d(results, row);
            }
            if (pages.visible() > 0) status.setText("显示 " + pages.visible() + " 个结果");
            else if (pages.more()) status.setText("本页没有符合筛选条件的结果");
            else {
                status.setText("没有搜索结果");
                results.addView(activity.K(input));
            }
            if (pages.more()) button("加载更多");
            if (page == 1) {
                try { activity.H(query, scope); } catch (RuntimeException ignored) {}
            }
        }

        void failed(int page) {
            if (!alive()) return;
            pages.failed(page);
            clearLoading(page);
            status.setText(page == 1 ? "搜索失败，请重试" : "加载失败 · 已显示 " + pages.visible() + " 个结果");
            button("重试加载");
        }

        void clearLoading(int page) {
            if (page == 1) results.removeAllViews();
            else if (footer != null) results.removeView(footer);
            footer = null;
        }

        void blocked() {
            invalidate(results);
            results.removeAllViews();
            status.setText("已按喜好黑名单过滤");
            results.addView(activity.K(input));
        }

        void button(String label) {
            footer = e1.f(activity, label, false);
            footer.setOnClickListener(view -> request());
            results.addView(footer);
        }
    }
}
