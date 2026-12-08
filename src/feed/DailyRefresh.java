package com.local.litereader.perf;

import a.I;
import a.e1;
import android.content.Context;
import android.util.Log;
import android.view.View;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Toast;
import b.d;
import b.e;
import com.local.litereader.android.MainActivity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;
import java.util.concurrent.RejectedExecutionException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Recommendation entry: Daily requests and the latest real results for the current local day. */
public final class DailyRefresh {
    private static final Object DAILY_NOTICE = new Object();
    private static final WeakHashMap<LinearLayout, Flight> PENDING = new WeakHashMap<>();
    private static final WeakHashMap<LinearLayout, Painted> PAINTED = new WeakHashMap<>();
    private static final WeakHashMap<LinearLayout, DailyOrder.State> ORDER = new WeakHashMap<>();

    private DailyRefresh() { }

    private static final class Painted {
        final List<String> blacklist;
        final List<d> rows;
        Painted(List<String> blacklist, List<d> rows) {
            this.blacklist = blacklist;
            this.rows = new ArrayList<>(rows);
        }
    }

    static void appended(LinearLayout panel, List<d> rows) {
        var painted = PAINTED.get(panel);
        if (painted != null) painted.rows.addAll(rows);
    }

    private static final class Flight {
        final boolean forced;
        final String day;
        String stamp;
        final FeedPages.Preserved old;
        final List<String> blacklist;
        boolean pendingManual;
        Flight(boolean forced, String day, String stamp, FeedPages.Preserved old, List<String> blacklist) {
            this.forced = forced; this.day = day; this.stamp = stamp; this.old = old; this.blacklist = blacklist;
        }
    }

    public static boolean maybeLoad(MainActivity activity, LinearLayout panel, String period, boolean forced) {
        if ("month".equals(period)) {
            FeedPages.monthly(activity, panel, parentScroll(panel));
            return true;
        }
        if ("random".equals(period)) {
            FeedPages.random(activity, panel, parentScroll(panel));
            return true;
        }
        if (!"today".equals(period)) {
            FeedPages.clearButton(panel);
            return false;
        }
        if (activity.isFinishing() || activity.isDestroyed()) return true;

        String day = MainActivity.l();
        String stamp = DailyPolicy.dayStamp(day, System.nanoTime());
        var blacklist = currentBlacklist(activity);
        var painted = PAINTED.get(panel);
        boolean sameDayRows = DailyPolicy.hasSameDayStamp(panel.getTag(), day) && hasCards(panel)
                && painted != null && blacklist.equals(painted.blacklist);
        if (!sameDayRows) {
            // Never leave a Monthly, random, yesterday, or no-longer-verified list under the Daily tab.
            FeedPages.clearButton(panel);
            panel.removeAllViews();
            PAINTED.remove(panel);
        }
        var running = PENDING.get(panel);
        if (running != null && day.equals(running.day)) {
            panel.setTag(stamp);
            running.stamp = stamp;
            running.pendingManual |= forced && !running.forced;
            if (panel.getChildCount() == 0) showProgress(activity, panel);
            Log.i("JMreadPerf", "daily_recommendations_coalesced manual=" + forced);
            return true;
        }
        var old = sameDayRows ? FeedPages.preserveRendered(panel) : null;
        if (old == null) FeedPages.clearButton(panel);
        panel.setTag(stamp);
        var flight = new Flight(forced, day, stamp, old, blacklist);
        PENDING.put(panel, flight);
        panel.animate().cancel();
        if (panel.getChildCount() == 0) {
            showProgress(activity, panel);
        } else {
            panel.animate().alpha(0.58f).setDuration(120L).start();
        }
        ScrollView scroll = parentScroll(panel);
        int position = scroll == null ? 0 : scroll.getScrollY();
        var data = new Data(activity, day);
        PerfTrace.home(flight);
        try {
            I.c.execute(() -> {
                PerfTrace.queued(flight);
                DailyPolicy.Result<d> loaded;
                try {
                    loaded = DailyPolicy.load(flight.forced, flight.day, data, true);
                } catch (RuntimeException unavailable) {
                    loaded = unavailable();
                }
                final var result = loaded;
                log(flight, result, data);
                activity.runOnUiThread(() -> finish(activity, panel, scroll, position, flight, result, data));
            });
        } catch (RejectedExecutionException unavailable) {
            var result = unavailable();
            log(flight, result, data);
            finish(activity, panel, scroll, position, flight, result, data);
        }
        return true;
    }

    private static DailyPolicy.Result<d> unavailable() {
        return new DailyPolicy.Result<>(DailyPolicy.Outcome.NETWORK_ERROR, DailyPolicy.Display.NONE,
                Collections.emptyList(), -1, 0);
    }

    private static void log(Flight flight, DailyPolicy.Result<d> result, Data data) {
        Log.i("JMreadPerf", "daily_recommendations source=" + (flight.forced ? "manual" : "auto")
                + " outcome=" + result.outcome.name().toLowerCase(Locale.ROOT)
                + " raw=" + result.raw + " visible=" + result.visible
                + " display=" + result.display.name().toLowerCase(Locale.ROOT)
                + " fallback_raw=0 fallback_visible=0"
                + " daily_total=" + (data.firstDaily == null ? -1 : data.firstDaily.qaTotal));
        if (result.outcome == DailyPolicy.Outcome.NETWORK_ERROR) PerfTrace.failed(flight);
        else if (result.outcome == DailyPolicy.Outcome.CACHED) PerfTrace.forget(flight);
        else PerfTrace.ready(flight);
    }

    private static void finish(MainActivity activity, LinearLayout panel, ScrollView scroll, int position,
                               Flight flight, DailyPolicy.Result<d> result, Data data) {
        if (PENDING.get(panel) != flight) return;
        PENDING.remove(panel);
        if (activity.isFinishing() || activity.isDestroyed() || !panel.isAttachedToWindow()
                || !flight.stamp.equals(panel.getTag())) return;
        if (!flight.day.equals(MainActivity.l()) || flight.pendingManual) {
            maybeLoad(activity, panel, "today", true);
            return;
        }
        var painted = PAINTED.get(panel);
        var blacklist = currentBlacklist(activity);
        boolean empty = result.outcome == DailyPolicy.Outcome.EMPTY;
        if ((empty || result.outcome == DailyPolicy.Outcome.NETWORK_ERROR)
                && flight.old != null && painted != null && hasCards(panel)
                && flight.blacklist.equals(painted.blacklist) && flight.blacklist.equals(blacklist)
                && TagFilter.display(activity, painted.rows).size() == painted.rows.size()) {
            FeedPages.restore(panel, flight.old);
            Toast.makeText(activity, empty ? "今日榜单这次未返回作品，已保留今天先前获取的作品。"
                    : "每日推荐刷新失败，已保留今天先前获取的作品。", Toast.LENGTH_SHORT).show();
            presentation(empty ? "retained_empty" : "retained_error", painted.rows.size(), 0, flight.forced);
            return;
        }
        FeedPages.clearButton(panel);
        long prepareStart = FeedPages.now();
        // Re-check current filters and apply normal ranking once, before rotating the verified list.
        var cards = TagFilter.homeAll(activity, result.cards);
        DailyPolicy.Outcome outcome = result.outcome;
        if (cards.isEmpty() && !result.cards.isEmpty()
                && (outcome == DailyPolicy.Outcome.READY || outcome == DailyPolicy.Outcome.CACHED)) {
            outcome = DailyPolicy.Outcome.FILTERED;
        }
        var firstPage = outcome == DailyPolicy.Outcome.READY || outcome == DailyPolicy.Outcome.FILTERED
                ? data.firstDaily : null;
        var ordered = DailyOrder.arrange(flight.day, ORDER.get(panel), cards, FeedPages::key,
                flight.forced && outcome == DailyPolicy.Outcome.READY);
        if (!cards.isEmpty()) ORDER.put(panel, ordered.state);
        else ORDER.remove(panel);
        var prepared = FeedPages.prepareOrdered(firstPage, ordered.rows, data.cachedRaw, data.cachedTotal, prepareStart);
        long renderStart = FeedPages.now();
        PAINTED.put(panel, new Painted(blacklist, prepared.initial));
        if (outcome == DailyPolicy.Outcome.CACHED) PerfTrace.homeCache(panel);
        paint(activity, panel, scroll, flight.forced && outcome == DailyPolicy.Outcome.READY ? 0 : position,
                flight.stamp, prepared.initial);
        if (outcome == DailyPolicy.Outcome.CACHED) PerfTrace.cacheHit(panel);
        int reportedTotal = data.firstDaily == null ? data.cachedTotal : data.firstDaily.qaTotal;
        if (outcome == DailyPolicy.Outcome.READY || outcome == DailyPolicy.Outcome.CACHED) {
            FeedPages.show(activity, panel, flight.stamp, "mv", "t", flight.day, prepared, null, false);
            FeedPages.reportFirst("t", prepared, result.raw, reportedTotal,
                    flight.forced, data.networkMs, data.filterMs, FeedPages.now() - renderStart);
            presentation(ordered.change.name().toLowerCase(Locale.ROOT), prepared.initial.size(), ordered.state.offset, flight.forced);
            if (ordered.change == DailyOrder.Change.ROTATED) {
                Toast.makeText(activity, "本次没有新的可显示作品，已轮换今日作品。", Toast.LENGTH_SHORT).show();
            } else if (ordered.change == DailyOrder.Change.UNCHANGED) {
                Toast.makeText(activity, "已刷新，本次没有新的可显示作品。", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        boolean retained = result.display == DailyPolicy.Display.SAME_DAY && !cards.isEmpty();
        String title;
        String description;
        switch (outcome) {
            case EMPTY:
                title = retained ? "今日榜单暂未返回新结果" : "今日暂无推荐";
                description = "今日榜单这次未返回作品。可下拉或点「每日推荐」重试。";
                break;
            case FILTERED:
                title = "今日推荐已被筛选";
                description = "本页作品未通过黑名单或标签校验。可检查喜好设置，或重新获取今日榜单。";
                break;
            default:
                title = "每日推荐加载失败";
                description = "暂时无法获取每日推荐。请检查网络，或下拉、点「每日推荐」重试。";
        }
        if (retained) {
            description += " 下方保留今天已成功获取的作品。";
            presentation(empty ? "retained_empty" : "retained_error", prepared.initial.size(), ordered.state.offset, flight.forced);
        }
        View notice = dailyNotice(activity, title, description);
        panel.addView(notice, 0);
        if (outcome == DailyPolicy.Outcome.FILTERED && data.firstDaily != null) {
            FeedPages.show(activity, panel, flight.stamp, "mv", "t", flight.day, prepared, notice, false);
        } else if (retained) {
            FeedPages.show(activity, panel, flight.stamp, "mv", "t", flight.day, prepared, null, false);
        }
        FeedPages.reportFirst("t", prepared, result.raw, reportedTotal,
                flight.forced, data.networkMs, data.filterMs, FeedPages.now() - renderStart);
    }

    private static void presentation(String change, int shown, int offset, boolean manual) {
        Log.i("JMreadPerf", "daily_presentation change=" + change + " shown=" + shown
                + " offset=" + offset + " manual=" + manual);
    }

    private static void paint(MainActivity activity, LinearLayout panel, ScrollView scroll, int position,
                              String stamp, List<d> rows) {
        // MainActivity.E would sort the already ordered list again, undoing rotation for preferred tags.
        panel.removeAllViews();
        panel.animate().cancel();
        for (d row : rows) activity.d(panel, row);
        panel.setAlpha(rows.isEmpty() ? 1f : 0.72f);
        if (!rows.isEmpty()) panel.animate().alpha(1f).setDuration(240L)
                .setInterpolator(new DecelerateInterpolator(1.4f)).start();
        if (scroll != null) scroll.post(() -> {
            if (stamp.equals(panel.getTag()) && panel.isAttachedToWindow()) scroll.scrollTo(0, position);
        });
    }

    private static void showProgress(MainActivity activity, LinearLayout panel) {
        panel.animate().cancel();
        panel.setAlpha(1f);
        var progress = new ProgressBar(activity);
        e1.G(progress);
        panel.addView(progress);
    }

    private static List<String> currentBlacklist(MainActivity activity) {
        var prefs = activity.getSharedPreferences("lite_reader_settings", Context.MODE_PRIVATE);
        return java.util.Arrays.asList(prefs.getString("blocked_tags_v1", "[]"), prefs.getString("blocked_manga_v1", "[]"));
    }

    private static boolean hasCards(LinearLayout panel) {
        for (int i = 0; i < panel.getChildCount(); i++) {
            View child = panel.getChildAt(i);
            if (child.getTag() != DAILY_NOTICE && !(child instanceof Button) && !(child instanceof ProgressBar)) return true;
        }
        return false;
    }

    private static View dailyNotice(MainActivity activity, String title, String body) {
        View notice = e1.n(activity, "RECOMMENDATIONS", title, body);
        notice.setTag(DAILY_NOTICE);
        return notice;
    }

    private static List<d> decodeRows(JSONArray data) {
        var rows = new ArrayList<d>();
        if (data == null) return rows;
        for (int i = 0; i < data.length(); i++) {
            var item = data.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "");
            if (TagRules.id(id).isEmpty()) continue;
            var tags = new ArrayList<String>();
            var array = item.optJSONArray("tags");
            if (array != null) for (int index = 0; index < array.length(); index++) {
                String tag = array.optString(index, "");
                if (!TagRules.normalize(tag).isEmpty()) tags.add(tag);
            }
            rows.add(new d(id, item.optString("name", ""), item.optString("author", ""), tags));
        }
        return rows;
    }

    private static ScrollView parentScroll(View view) {
        ViewParent parent = view.getParent();
        while (parent instanceof View) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
            parent = parent.getParent();
        }
        return null;
    }

    private static final class Data implements DailyPolicy.Source<d> {
        private final MainActivity activity;
        private final String requestDay;
        e firstDaily;
        int cachedRaw = -1, cachedTotal = -1;
        long networkMs, filterMs;

        Data(MainActivity activity, String requestDay) {
            this.activity = activity;
            this.requestDay = requestDay;
        }

        private android.content.SharedPreferences prefs() {
            return activity.getSharedPreferences("lite_reader_settings", Context.MODE_PRIVATE);
        }

        public DailyPolicy.Snapshot<d> previous() {
            synchronized (DailyPolicy.class) {
                try {
                    var snapshot = new JSONObject(prefs().getString(DailyPolicy.CACHE_KEY, ""));
                    String day = snapshot.optString("day", "");
                    // Do not even read cards from a different day or legacy fallback keys.
                    if (requestDay.equals(day)) {
                        var rows = decodeRows(snapshot.optJSONArray("rows"));
                        if (!rows.isEmpty()) {
                            cachedRaw = Math.max(rows.size(), snapshot.optInt("raw", -1));
                            cachedTotal = snapshot.optInt("total", -1);
                            return new DailyPolicy.Snapshot<>(day, rows);
                        }
                    }
                } catch (Exception invalid) { /* A missing or unreadable snapshot is not data. */ }
                return new DailyPolicy.Snapshot<>("", Collections.emptyList());
            }
        }

        public List<d> fresh() throws Exception {
            long start = FeedPages.now();
            try { firstDaily = I.a.qaDailyFresh(); return firstDaily.a; }
            finally { networkMs += FeedPages.now() - start; }
        }
        public List<d> visible(List<d> rows) {
            long start = FeedPages.now();
            try { return TagFilter.verifyAll(activity, FeedPages.unique(rows)); }
            finally { filterMs += FeedPages.now() - start; }
        }

        public void save(String day, List<d> checkedRows) {
            synchronized (DailyPolicy.class) {
                if (!day.equals(MainActivity.l()) || firstDaily == null || checkedRows.isEmpty()) return;
                try {
                    var rows = new JSONArray();
                    for (d card : checkedRows) {
                        rows.put(new JSONObject().put("id", card.a).put("name", card.b)
                                .put("author", card.c).put("tags", new JSONArray(card.d)));
                    }
                    if (rows.length() == 0) return;
                    var snapshot = new JSONObject().put("day", day).put("raw", firstDaily.a.size())
                            .put("total", firstDaily.qaTotal).put("rows", rows);
                    prefs().edit().putString(DailyPolicy.CACHE_KEY, snapshot.toString()).apply();
                } catch (Exception ignored) { /* Cache is optional; a real result can still be shown. */ }
            }
        }

        public void clear(String day) {
            synchronized (DailyPolicy.class) {
                if (!day.equals(MainActivity.l())) return;
                try {
                    var snapshot = new JSONObject(prefs().getString(DailyPolicy.CACHE_KEY, ""));
                    if (day.equals(snapshot.optString("day", ""))) prefs().edit().remove(DailyPolicy.CACHE_KEY).apply();
                } catch (Exception ignored) { /* No valid current-day cache to clear. */ }
            }
        }
    }
}
