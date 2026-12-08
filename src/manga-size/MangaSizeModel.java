package com.local.litereader.perf;

import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.regex.Pattern;

final class MangaSizeModel {
    static final int MAX_CHAPTERS = 8, MAX_SAMPLES = 3;
    static final int MAX_SAMPLE_BYTES = 8 * 1024 * 1024;
    private static final Pattern ID = Pattern.compile("(?i)(?:JM)?([0-9]{1,18})");
    private static final Pattern ORDINAL = Pattern.compile("([0-9]{3,8}) .+");
    private static final Pattern PAGE = Pattern.compile("([0-9]{5,8})\\.jpg");

    static String id(String raw) {
        if (raw == null) return null;
        var match = ID.matcher(raw.trim());
        return match.matches() ? match.group(1) : null;
    }

    static final class Plan {
        final int pages;
        final int[] indices;
        Plan(int pages, int[] indices) { this.pages = pages; this.indices = indices; }
    }

    static Plan plan(int[] chapterPages) {
        if (chapterPages.length == 0 || chapterPages.length > MAX_CHAPTERS) return null;
        int pages = 0;
        for (int count : chapterPages) {
            if (count <= 0 || count > Integer.MAX_VALUE - pages) return null;
            pages += count;
        }
        int n = Math.min(pages, MAX_SAMPLES);
        var indices = new int[n];
        for (int i = 0; i < n; i++) indices[i] = (int)((2L * i + 1) * pages / (2 * n));
        return new Plan(pages, indices);
    }

    static long project(Plan plan, long[] sizes) {
        if (plan == null || sizes.length != plan.indices.length) return -1;
        long bytes = 0;
        for (long size : sizes) {
            if (size <= 0 || size > MAX_SAMPLE_BYTES) return -1;
            bytes += size;
        }
        return (bytes * plan.pages + sizes.length / 2) / sizes.length;
    }

    /** Recognize only the downloader's finalized directory naming/shape, not staged pages or page cache. */
    static long localBytes(File album) {
        String id = id(album.getName());
        if (id == null || !id.equals(album.getName()) || Files.isSymbolicLink(album.toPath())) return -1;
        File[] chapters = album.listFiles();
        if (chapters == null || chapters.length > 1_500) return -1;
        var chapterNumbers = new HashSet<Integer>();
        long total = 0;
        for (File chapter : chapters) {
            var number = ORDINAL.matcher(chapter.getName());
            if (!number.matches()) continue;
            int ordinal = Integer.parseInt(number.group(1));
            if (!chapterNumbers.add(ordinal) || ordinal <= 0 || Files.isSymbolicLink(chapter.toPath())) return -1;
            File[] pages = chapter.listFiles();
            if (pages == null || pages.length > 10_000) return -1;
            var pageNumbers = new HashSet<Integer>();
            for (File file : pages) {
                var page = PAGE.matcher(file.getName());
                if (!page.matches()) continue;
                int index = Integer.parseInt(page.group(1));
                if (!pageNumbers.add(index) || index <= 0 || !file.isFile() || Files.isSymbolicLink(file.toPath())) return -1;
                long bytes = file.length();
                if (bytes <= 0 || total > Long.MAX_VALUE - bytes) return -1;
                total += bytes;
            }
            if (pageNumbers.isEmpty() || !consecutive(pageNumbers)) return -1;
        }
        return total > 0 && consecutive(chapterNumbers) ? total : -1;
    }

    private static boolean consecutive(HashSet<Integer> numbers) {
        for (int i = 1; i <= numbers.size(); i++) if (!numbers.contains(i)) return false;
        return true;
    }
}
