package com.local.litereader.perf;

import a.G;
import a.I;
import a.e1;
import a.p;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** One list/detail status per manga, with no speculative network work on bind. */
public final class MangaSizeUi {
    private static final String PREFS = "jmread_measured_download_size_v1";
    private static final long RESULT_TTL = 6L * 60 * 60_000, JOB_MS = 35_000, PAGE_MS = 12_000;
    private static final long MAX_PIXELS = 6_000_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Long> ACTUAL = new HashMap<>(), LEGACY = new HashMap<>();
    private static final Map<TextView, Binding> VIEWS = new WeakHashMap<>();
    private static final LinkedHashMap<String, Result> RESULTS = new LinkedHashMap<>();
    private static Job active;
    private static boolean started;

    private static final class Binding {
        final String id;
        final b.a detail;
        Binding(String id, b.a detail) { this.id = id; this.detail = detail; }
        boolean large() { return detail != null && detail.h.size() > MangaSizeModel.MAX_CHAPTERS; }
    }

    private static final class Result {
        final long bytes, expiry;
        final boolean retryable;
        final String reason;
        Result(long bytes, boolean retryable, String reason) {
            this.bytes = bytes; this.retryable = retryable; this.reason = reason;
            expiry = SystemClock.elapsedRealtime() + RESULT_TTL;
        }
    }

    private static final class Job {
        final Binding binding;
        Thread thread;
        boolean timedOut;
        Job(Binding binding) { this.binding = binding; }
    }

    public static void card(Context context, LinearLayout target, String id) {
        bind(context, target, id, null);
    }

    public static void detail(Context context, LinearLayout target, b.a album) {
        bind(context, target, album.a, album);
    }

    private static void bind(Context context, LinearLayout target, String rawId, b.a detail) {
        if (!started) loadPreviouslySaved(context.getApplicationContext());
        var binding = new Binding(MangaSizeModel.id(rawId), detail);
        var view = new TextView(context);
        view.setTextSize(12);
        view.setMaxLines(1);
        view.setEllipsize(TextUtils.TruncateAt.END);
        VIEWS.put(view, binding);
        render(view, binding);
        target.addView(view);
    }

    private static void loadPreviouslySaved(Context app) {
        started = true;
        launch("jmread-local-size", () -> {
            try {
                var stored = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getAll();
                MAIN.post(() -> {
                    for (var record : stored.entrySet()) if (record.getValue() instanceof Long && (long) record.getValue() > 0)
                        ACTUAL.putIfAbsent(record.getKey(), (long) record.getValue());
                    refresh(null);
                });
                File[] roots = p.q(app).listFiles();
                if (roots == null) return;
                var legacy = new HashMap<String, Long>();
                for (File root : roots) {
                    if (stored.containsKey(root.getName())) continue;
                    long count = MangaSizeModel.localBytes(root);
                    if (count > 0) legacy.put(root.getName(), count);
                }
                MAIN.post(() -> { LEGACY.putAll(legacy); refresh(null); });
            } catch (RuntimeException unavailable) {
                Log.w("JMreadPerf", "manga_size_no_local_metadata");
            }
        });
    }

    private static Thread launch(String name, Runnable job) {
        var thread = new Thread(job, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    public static String completion(Context context, String rawId, File directory) {
        long bytes = DownloadSizeModel.imageBytes(directory);
        String id = MangaSizeModel.id(rawId);
        if (id != null && bytes > 0) {
            try {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(id, bytes).apply();
            } catch (RuntimeException unavailable) {
                Log.w("JMreadPerf", "manga_size_record_not_persisted");
            }
            MAIN.post(() -> { ACTUAL.put(id, bytes); RESULTS.remove(id); refresh(id); });
        }
        return DownloadSizeUi.completion(bytes);
    }

    private static void refresh(String id) {
        for (var entry : VIEWS.entrySet()) {
            TextView view = entry.getKey();
            if (view != null && (id == null || id.equals(entry.getValue().id))) render(view, entry.getValue());
        }
    }

    private static Result result(String id) {
        Result result = RESULTS.get(id);
        if (result != null && result.expiry < SystemClock.elapsedRealtime()) { RESULTS.remove(id); return null; }
        return result;
    }

    private static void render(TextView view, Binding binding) {
        String id = binding.id;
        Long actual = ACTUAL.get(id), legacy = LEGACY.get(id);
        Result result = result(id);
        String label, meaning;
        boolean clickable = false;
        if (actual != null) {
            label = "实测 " + DownloadSizeModel.format(actual);
            meaning = "上次下载的单份图片大小";
        } else if (legacy != null) {
            label = "本地 " + DownloadSizeModel.format(legacy);
            meaning = "旧下载目录中的单份图片实测大小";
        } else if (id == null || binding.large() || (result != null && result.bytes < 0 && !result.retryable)) {
            label = "大小暂不可估";
            meaning = result == null ? "超出估算范围或未取得作品 ID，下载后才可实测" : result.reason;
        } else if (active != null && id.equals(active.binding.id) && !active.timedOut) {
            label = "正在估算大小…";
            meaning = "正在按同一下载格式抽样估算单份图片大小";
        } else if (result != null && result.bytes > 0) {
            label = "下载约 " + DownloadSizeModel.format(result.bytes);
            meaning = "仅抽样估算，不是精确大小；单份图片、不含重复导出和下载流量";
        } else {
            clickable = true;
            label = result == null ? "大小待估算" : "大小未知 · 重试";
            meaning = result == null ? "点击估算下载大小" : result.reason;
        }
        view.setText(label);
        view.setContentDescription(label + "，" + meaning);
        view.setTextColor(clickable ? e1.a(view.getContext()) : e1.d);
        view.setOnClickListener(clickable ? v -> confirm(v.getContext(), binding) : null);
        view.setClickable(clickable);
        view.setFocusable(clickable);
    }

    private static void confirm(Context context, Binding binding) {
        if (active != null) {
            Toast.makeText(context, "另一本漫画正在估算，请稍后重试", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(context).setTitle("估算下载大小")
                .setMessage("最多抽样 3 页按下载时的 JPEG 格式估算单份图片大小，可能使用移动流量。实际大小以下载完成后为准。")
                .setNegativeButton("取消", null).setPositiveButton("开始估算", (dialog, button) -> start(binding)).show();
    }

    private static void start(Binding binding) {
        if (active != null || ACTUAL.containsKey(binding.id) || LEGACY.containsKey(binding.id)) return;
        var job = new Job(binding);
        active = job;
        refresh(binding.id);
        Runnable timeout = () -> {
            if (active != job) return;
            job.timedOut = true;
            job.thread.interrupt();
            save(binding.id, new Result(-1, true, "估算超时，可以重试"));
        };
        MAIN.postDelayed(timeout, JOB_MS);
        job.thread = launch("jmread-size-sample", () -> {
            Result result;
            try { result = sample(binding, SystemClock.elapsedRealtime() + JOB_MS); }
            catch (AdaptiveImageBridge.SampleLimitException unavailable) {
                result = new Result(-1, false, "样本图片超出估算范围");
            }
            catch (Exception | OutOfMemoryError unavailable) {
                Log.i("JMreadPerf", "manga_size_sample_unavailable type=" + unavailable.getClass().getSimpleName());
                result = new Result(-1, true, "图片或线路不可用，暂无法估算大小");
            }
            Result finished = result;
            MAIN.post(() -> {
                MAIN.removeCallbacks(timeout);
                active = null;
                if (!job.timedOut) save(binding.id, finished);
                else refresh(binding.id);
            });
        });
    }

    private static void save(String id, Result result) {
        RESULTS.remove(id);
        RESULTS.put(id, result);
        while (RESULTS.size() > 128) RESULTS.remove(RESULTS.keySet().iterator().next());
        refresh(id);
    }

    private static void check(long deadline) throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted() || SystemClock.elapsedRealtime() >= deadline)
            throw new InterruptedIOException("Manga size sample timed out");
    }

    private static Result sample(Binding binding, long deadline) throws Exception {
        var client = I.a;
        b.a album = binding.detail != null ? binding.detail : client.l(binding.id);
        if (album == null || !binding.id.equals(MangaSizeModel.id(album.a)) || album.h == null || album.h.isEmpty())
            return new Result(-1, false, "未取得完整章节资料，不能估算");
        if (album.h.size() > MangaSizeModel.MAX_CHAPTERS) return new Result(-1, false, "章节太多，下载完成后实测");
        var chapters = new ArrayList<b.c>(album.h.size());
        var counts = new int[album.h.size()];
        for (int i = 0; i < counts.length; i++) {
            check(deadline);
            b.c chapter = client.m(album.h.get(i).a);
            counts[i] = chapter == null || chapter.c == null ? 0 : chapter.c.size();
            if (counts[i] <= 0) return new Result(-1, false, "未取得完整章节页数，不能估算");
            chapters.add(chapter);
        }
        var plan = MangaSizeModel.plan(counts);
        if (plan == null) return new Result(-1, false, "未取得完整章节页数，不能估算");
        var sizes = new long[plan.indices.length];
        int chapterIndex = 0, chapterOffset = 0;
        for (int sample = 0; sample < sizes.length; sample++) {
            check(deadline);
            int index = plan.indices[sample];
            while (index >= chapterOffset + counts[chapterIndex]) chapterOffset += counts[chapterIndex++];
            var chapter = chapters.get(chapterIndex);
            int page = index - chapterOffset;
            byte[] data = AdaptiveImageBridge.sampledPage(client, chapter, page, MangaSizeModel.MAX_SAMPLE_BYTES,
                    Math.min(deadline, SystemClock.elapsedRealtime() + PAGE_MS));
            sizes[sample] = encodedBytes(chapter, page, data);
            if (sizes[sample] <= 0 || sizes[sample] > MangaSizeModel.MAX_SAMPLE_BYTES)
                return new Result(-1, false, "样本图片超出估算范围");
        }
        check(deadline);
        long estimate = MangaSizeModel.project(plan, sizes);
        if (estimate <= 0) return new Result(-1, false, "样本图片超出估算范围");
        Log.i("JMreadPerf", "manga_size_estimate pages=" + plan.pages + " sample_count=" + sizes.length + " projected_bytes=" + estimate);
        return new Result(estimate, false, null);
    }

    private static long encodedBytes(b.c chapter, int page, byte[] data) throws IOException {
        var bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || (long) bounds.outWidth * bounds.outHeight > MAX_PIXELS)
            return -1;
        Bitmap raw = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (raw == null) throw new IOException("Size sample decode failed");
        Bitmap output = null;
        try {
            output = G.w(G.u(chapter.b, chapter.a, (String) chapter.c.get(page)), raw);
            var counter = new CountBytes();
            return output.compress(Bitmap.CompressFormat.JPEG, 94, counter) ? counter.size : -1;
        } finally {
            if (output != null && output != raw) output.recycle();
            if (!raw.isRecycled()) raw.recycle();
        }
    }

    private static final class CountBytes extends OutputStream {
        long size;
        @Override public void write(int value) { size++; }
        @Override public void write(byte[] bytes, int start, int len) { size += len; }
    }
}
