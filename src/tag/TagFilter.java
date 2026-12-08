package com.local.litereader.perf;

import a.I;
import android.content.Context;
import android.os.SystemClock;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import b.d;
import com.local.litereader.android.MainActivity;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

public final class TagFilter {
    private static final String[] FIELDS = {"tags", "tag_list", "tagList"};
    private static final String[] LABELS = {"name", "title", "label", "tag", "tag_name"};
    private static final long TTL = 15 * 60_000L;
    private static final LinkedHashMap<String, Known> CACHE = new LinkedHashMap<>(128, .75f, true);
    private static final ConcurrentHashMap<String, CompletableFuture<Void>> PENDING = new ConcurrentHashMap<>();
    private static final ThreadPoolExecutor LOOKUP = new ThreadPoolExecutor(4, 4, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(28), run -> new Thread(run, "jmread-tag-check"));
    static { LOOKUP.allowCoreThreadTimeOut(true); }
    private static final class Known {
        final List<String> names;
        final long at = SystemClock.elapsedRealtime();
        Known(List<String> names) { this.names = names; }
    }
    private TagFilter() { }

    public static String normalize(String tag) { return TagRules.normalize(tag); }
    public static boolean matches(String tag, List<String> list) { return TagRules.has(tag, list); }
    public static boolean blockedQuery(Context context, String query) { return rules(context).blockedQuery(query); }

    private static TagRules rules(Context context) {
        var prefs = context.getSharedPreferences("lite_reader_settings", Context.MODE_PRIVATE);
        return new TagRules(list(prefs.getString("blocked_tags_v1", "[]")), list(prefs.getString("blocked_manga_v1", "[]")),
                list(prefs.getString("preferred_tags_v1", "[]")));
    }
    private static List<String> list(String json) {
        var output = new ArrayList<String>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                if (arr.opt(i) instanceof String) output.add(arr.optString(i));
            }
        } catch (Exception ignored) { }
        return output;
    }
    private static boolean values(Object value, LinkedHashSet<String> out, int depth) {
        if (depth > 5 || value == null || value == JSONObject.NULL) return false;
        if (value instanceof JSONArray) {
            var items = (JSONArray)value;
            boolean valid = true;
            for (int i = 0; i < items.length(); i++) if (!values(items.opt(i), out, depth + 1)) valid = false;
            return valid;
        }
        if (value instanceof JSONObject) {
            var item = (JSONObject)value;
            for (String key : LABELS) {
                var part = item.opt(key);
                if (part instanceof String && !TagRules.normalize((String) part).isEmpty()) return values(part, out, depth + 1);
            }
            return false;
        }
        if (!(value instanceof String)) return false;
        String text = ((String)value).trim();
        if (text.startsWith("[") || text.startsWith("{")) {
            try { return values(text.startsWith("[") ? new JSONArray(text) : new JSONObject(text), out, depth + 1); }
            catch (Exception unparsed) { return false; }
        }
        for (String element : text.split("[,，、;；|｜/\\n\\r]+")) {
            String tag = element.trim(); if (!TagRules.normalize(tag).isEmpty()) out.add(tag);
        }
        return true;
    }
    public static ArrayList<String> parse(JSONObject object, boolean album) {
        var result = new LinkedHashSet<String>();
        boolean saw = false, valid = true;
        for (String key : FIELDS) {
            Object value = object.opt(key);
            if (value != null && value != JSONObject.NULL) {
                saw = true;
                if (!values(value, result, 0)) valid = false;
            }
        }
        values(object.opt("category"), result, 0);
        values(object.opt("category_sub"), result, 0);
        if (album) {
            String id = TagRules.id(object.optString("id", ""));
            if (!id.isEmpty()) synchronized (CACHE) {
                if (saw && valid) CACHE.put(id, new Known(new ArrayList<>(result)));
                else CACHE.remove(id);
                if (CACHE.size() > 512) CACHE.remove(CACHE.keySet().iterator().next());
            }
        }
        return new ArrayList<>(result);
    }
    private static List<String> verified(String id) {
        synchronized (CACHE) {
            Known value = CACHE.get(id);
            if (value == null) return null;
            if (SystemClock.elapsedRealtime() - value.at >= TTL) { CACHE.remove(id); return null; }
            return value.names;
        }
    }
    private static CompletableFuture<Void> get(String id) {
        var job = new CompletableFuture<Void>();
        var running = PENDING.putIfAbsent(id, job);
        if (running != null) return running;
        try {
            LOOKUP.execute(() -> {
                try { if (verified(id) == null) I.a.l(id); }
                catch (Exception unavailable) { }
                finally { PENDING.remove(id, job); job.complete(null); }
            });
        } catch (RejectedExecutionException capacity) { PENDING.remove(id, job); job.complete(null); }
        return job;
    }
    public static ArrayList<d> verify(Context context, List<d> cards) {
        var start = rules(context);
        if (start.needsDetails()) {
            var waiting = new ArrayList<CompletableFuture<Void>>();
            for (d row : cards) {
                if (row == null || start.blocks(row.a, row.b, row.d)) continue;
                String id = TagRules.id(row.a);
                if (!id.isEmpty() && verified(id) == null && waiting.size() < 28) waiting.add(get(id));
            }
            if (!waiting.isEmpty()) try {
                CompletableFuture.allOf(waiting.toArray(new CompletableFuture<?>[0])).get(5200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException unavailable) { }
        }
        return display(context, cards);
    }
    // card-six only. Keep a bounded pending wave, not a ceiling on the number
    // of cards eligible for verification if the preceding wave finishes.
    public static ArrayList<d> verifyAll(Context context, List<d> cards) {
        var start = rules(context);
        if (start.needsDetails()) {
            final long deadline = SystemClock.elapsedRealtime() + 5200;
            var waiting = new ArrayList<CompletableFuture<Void>>(28);
            var requested = new LinkedHashSet<String>();
            try {
                for (d row : cards) {
                    if (SystemClock.elapsedRealtime() >= deadline || Thread.currentThread().isInterrupted()) break;
                    if (row == null || start.blocks(row.a, row.b, row.d)) continue;
                    String id = TagRules.id(row.a);
                    if (id.isEmpty() || verified(id) != null || !requested.add(id)) continue;
                    waiting.add(get(id));
                    if (waiting.size() == 28) {
                        waitUntil(waiting, deadline);
                        waiting.clear();
                    }
                }
                if (!waiting.isEmpty()) waitUntil(waiting, deadline);
            } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException unavailable) { }
        }
        return display(context, cards);
    }
    private static void waitUntil(List<CompletableFuture<Void>> waiting, long deadline)
            throws java.util.concurrent.TimeoutException, java.util.concurrent.ExecutionException, InterruptedException {
        CompletableFuture.allOf(waiting.toArray(new CompletableFuture<?>[0]))
                .get(Math.max(0, deadline - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS);
    }
    private static ArrayList<d> display(TagRules policy, List<d> cards) {
        var result = new ArrayList<d>();
        for (d card : cards) if (card != null && policy.allowed(card.a, card.b, card.d,
                policy.needsDetails() ? verified(TagRules.id(card.a)) : null)) result.add(card);
        return result;
    }
    public static ArrayList<d> display(Context context, List<d> cards) { return display(rules(context), cards); }
    public static ArrayList<d> home(Context context, List<d> cards) {
        return home(context, cards, false);
    }
    public static ArrayList<d> homeAll(Context context, List<d> cards) {
        return home(context, cards, true);
    }
    private static ArrayList<d> home(Context context, List<d> cards, boolean all) {
        var current = rules(context);
        var visible = display(current, cards);
        return current.recommend(visible, card -> {
            Collection<String> extra = verified(TagRules.id(card.a));
            if (extra == null || extra.isEmpty()) return card.d;
            var mixed = new ArrayList<String>(card.d); mixed.addAll(extra); return mixed;
        }, all ? visible.size() : 12);
    }
    public static void cached(MainActivity activity, int position, LinearLayout panel, ScrollView scroll, String stamp, List<d> cards) {
        cached(activity, position, panel, scroll, stamp, cards, false);
    }
    public static void cachedAll(MainActivity activity, int position, LinearLayout panel, ScrollView scroll, String stamp, List<d> cards) {
        cached(activity, position, panel, scroll, stamp, cards, true);
    }
    private static void cached(MainActivity activity, int position, LinearLayout panel, ScrollView scroll, String stamp, List<d> cards, boolean all) {
        if (!rules(activity).needsDetails()) {
            activity.E(position, panel, scroll, stamp, cards);
            PerfTrace.cacheHit(panel);
            return;
        }
        I.c.execute(() -> {
            var visible = all ? verifyAll(activity, cards) : verify(activity, cards);
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed() && panel.isAttachedToWindow() && stamp.equals(panel.getTag())) {
                    activity.E(position, panel, scroll, stamp, visible);
                    PerfTrace.cacheHit(panel);
                }
            });
        });
    }
}
