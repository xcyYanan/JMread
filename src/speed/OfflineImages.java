package com.local.litereader.perf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.LruCache;
import android.view.ViewGroup;
import android.widget.ImageView;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Per-reader cache and bounded decode queue; all view changes stay on the UI thread. */
public final class OfflineImages {
    private static final int MAX_DECODE_PIXELS = 4 * 1024 * 1024;
    private static final WeakHashMap<Activity, OfflineImages> ACTIVE = new WeakHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 3, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), task -> new Thread(() -> {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                task.run();
            }, "jmread-offline-decode"));
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(
            (int) Math.min(24L << 20, Math.max(4L << 20, Runtime.getRuntime().maxMemory() / 12))) {
        @Override protected int sizeOf(String key, Bitmap image) {
            return image.getAllocationByteCount();
        }
    };
    private final LruCache<String, Integer> heights = new LruCache<>(256);
    private volatile boolean closed;

    private OfflineImages() { workers.allowCoreThreadTimeOut(true); }

    public static void bind(Activity owner, ImageView image, String path, int width) {
        OfflineImages loader = ACTIVE.get(owner);
        if (loader == null) {
            loader = new OfflineImages();
            ACTIVE.put(owner, loader);
        }
        loader.load(image, path, Math.max(1, width));
    }

    public static void close(Activity owner) {
        OfflineImages loader = ACTIVE.remove(owner);
        if (loader != null) {
            loader.closed = true;
            loader.workers.shutdownNow();
            loader.main.removeCallbacksAndMessages(null);
            loader.cache.evictAll();
            loader.heights.evictAll();
        }
    }

    private void load(ImageView image, String path, int width) {
        String key = width + ":" + path;
        Object existing = image.getTag();
        if (existing instanceof Binding && ((Binding) existing).key.equals(key)) return;
        if (existing instanceof Binding) {
            Binding old = (Binding) existing;
            old.cancel();
        }
        Binding binding = new Binding(image, key, path, width);
        image.setTag(binding);
        Bitmap cached = cache.get(key);
        if (cached != null) {
            render(image, binding, cached);
            return;
        }
        Integer height = heights.get(key);
        resize(image, height != null ? height : Math.max(1, width * 3 / 2));
        image.setContentDescription("正在加载图片");
        image.setImageDrawable(new ColorDrawable(0x10000000));
        binding.submit();
    }

    private static void resize(ImageView image, int height) {
        ViewGroup.LayoutParams params = image.getLayoutParams();
        if (params != null && params.height != height) {
            params.height = height;
            image.setLayoutParams(params);
        }
    }

    private void render(ImageView image, Binding binding, Bitmap bitmap) {
        if (closed || image.getTag() != binding) return;
        if (bitmap == null) {
            image.setContentDescription("图片无法读取");
            image.setImageDrawable(new ColorDrawable(0x18000000));
            return;
        }
        int height = (int) Math.max(1, Math.min(Integer.MAX_VALUE / 64L,
                (long) binding.width * bitmap.getHeight() / bitmap.getWidth()));
        cache.put(binding.key, bitmap);
        heights.put(binding.key, height);
        resize(image, height);
        image.setContentDescription(null);
        image.setImageBitmap(bitmap);
    }

    static int sampleSize(int width, int height, int targetWidth) {
        int sample = 1;
        while (sample < (1 << 29)) {
            long w = (width + (long) sample - 1) / sample;
            long h = (height + (long) sample - 1) / sample;
            if (w * h <= MAX_DECODE_PIXELS && width / (sample * 2) < targetWidth) break;
            sample *= 2;
        }
        return sample;
    }

    static int fitHeight(int width, int height, int targetWidth) {
        return (int) Math.max(1, (long) targetWidth * height / width);
    }

    private static Bitmap decode(String path, int width) {
        if (!new File(path).isFile()) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        if (opts.outWidth < 1 || opts.outHeight < 1 || Thread.currentThread().isInterrupted()) return null;
        opts.inSampleSize = sampleSize(opts.outWidth, opts.outHeight, width);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap decoded = BitmapFactory.decodeFile(path, opts);
        if (decoded == null || decoded.getWidth() <= width) return decoded;
        // Avoid uploading/caching pixels that cannot be displayed in the column.
        Bitmap sized = Bitmap.createScaledBitmap(decoded, width,
                fitHeight(decoded.getWidth(), decoded.getHeight(), width), true);
        if (sized != decoded) decoded.recycle();
        return sized;
    }

    private final class Binding {
        final WeakReference<ImageView> image;
        final String key, path;
        final int width;
        final Runnable retry = this::submit;
        FutureTask<Void> task;
        Binding(ImageView view, String key, String path, int width) {
            this.image = new WeakReference<>(view);
            this.key = key;
            this.path = path;
            this.width = width;
        }
        void cancel() {
            main.removeCallbacks(retry);
            if (task != null) {
                task.cancel(false);
                workers.remove(task);
            }
        }
        void submit() {
            ImageView view = image.get();
            if (closed || view == null || view.getTag() != this) return;
            task = new FutureTask<>(() -> {
                Bitmap loaded;
                try { loaded = decode(path, width); }
                catch (RuntimeException | OutOfMemoryError ignored) { loaded = null; }
                Bitmap result = loaded;
                if (!closed) main.post(() -> {
                    ImageView current = image.get();
                    if (current != null) render(current, this, result);
                });
                return null;
            });
            try { workers.execute(task); }
            catch (RejectedExecutionException rejected) {
                if (!closed) main.postDelayed(retry, 65);
            }
        }
    }
}
