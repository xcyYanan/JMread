package com.local.litereader.perf;

import a.W;
import a.Y;
import a.p;
import android.content.ContextWrapper;
import android.util.Log;
import b.a;
import java.io.File;
import java.io.IOException;

public final class DownloadSizeUi {
    private static final ThreadLocal<DownloadSizeModel> JOB = new ThreadLocal<>();

    public static File download(a album, File root, Y status, long limit, W cancelled,
                                ContextWrapper context, boolean export) throws Exception {
        JOB.set(new DownloadSizeModel());
        try { return p.k(album, root, status, limit, cancelled, context, export); }
        finally { JOB.remove(); }
    }

    public static String display(long bytes) { return DownloadSizeModel.format(bytes); }

    public static long minimumToStart() { return DownloadSizeModel.START_RESERVE; }

    public static void verifyJpeg(boolean ok) throws IOException {
        if (!ok && JOB.get() != null) throw new IOException("图片保存失败");
    }

    /** Only called after the output stream closed successfully. */
    public static void stored(File file) throws IOException {
        var job = JOB.get();
        if (job != null) {
            long length = file.length();
            if (length <= 0) throw new IOException("保存的图片为空");
            job.saved(length);
        }
    }

    public static String progress(String old, int totalPages) {
        var job = JOB.get();
        if (job == null || job.bytes() <= 0) return old;
        String value = old + " · 已保存 " + display(job.bytes());
        long estimate = job.projected(totalPages);
        return estimate > job.bytes() ? value + " / 预计约 " + display(estimate) + "（单份）" : value + "（单份）";
    }

    public static void beforeExport(ContextWrapper context, File stage) throws IOException {
        var job = JOB.get();
        long bytes = job != null ? job.bytes() : DownloadSizeModel.imageBytes(stage);
        if (bytes <= 0) throw new IOException("没有可下载的图片");
        long needed = DownloadSizeModel.needsExport(bytes);
        long available = p.c(context);
        if (available < needed) throw new IOException("导出副本空间不足：需要至少 " + display(needed) + "，当前可用 " + display(available));
    }

    public static String completion(File directory) {
        return completion(DownloadSizeModel.imageBytes(directory));
    }

    static String completion(long bytes) {
        Log.i("JMreadPerf", "download_size_complete image_bytes=" + bytes);
        return "100% · 下载完成 · 图片单份 " + display(bytes);
    }
}
