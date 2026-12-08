package com.local.litereader.perf;

import java.io.File;
import java.util.Locale;

final class DownloadSizeModel {
    static final long START_RESERVE = 64L << 20;
    private long bytes;
    private int pages;

    void saved(long count) {
        if (count > 0) { bytes = add(bytes, count); if (pages < Integer.MAX_VALUE) pages++; }
    }
    long bytes() { return bytes; }
    long projected(int totalPages) {
        if (totalPages <= 0 || pages == 0) return -1;
        if (pages >= totalPages) return bytes;
        if (pages < 3) return -1;
        return Math.max(bytes, Math.round((double) bytes / pages * totalPages));
    }
    static long needsExport(long bytes) { return add(bytes, 32L << 20); }
    private static long add(long a, long b) { return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b; }
    static String format(long bytes) {
        if (bytes < 1_000) return bytes + " B";
        if (bytes < 1_000_000) return String.format(Locale.ROOT, "%.2f kB", bytes / 1_000.0);
        if (bytes < 1_000_000_000) return String.format(Locale.ROOT, "%.2f MB", bytes / 1_000_000.0);
        return String.format(Locale.ROOT, "%.2f GB", bytes / 1_000_000_000.0);
    }
    static long imageBytes(File entry) {
        if (entry.isFile()) return entry.getName().endsWith(".jpg") ? entry.length() : 0;
        long result = 0;
        File[] children = entry.listFiles();
        if (children != null) for (File child : children) result = add(result, imageBytes(child));
        return result;
    }
}
