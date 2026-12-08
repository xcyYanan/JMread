package com.local.litereader.perf;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class MangaSizeModelTest {
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        var plan = MangaSizeModel.plan(new int[] { 13, 9, 8 });
        check(plan != null && plan.pages == 30, "all chapter page counts included");
        check(Arrays.equals(plan.indices, new int[] { 5, 15, 25 }), "one sample per third");
        check(Arrays.equals(MangaSizeModel.plan(new int[] { 1, 1 }).indices, new int[] { 0, 1 }), "no duplicate samples");
        check(MangaSizeModel.plan(new int[] { 22, 0 }) == null, "no missing chapter in projected page count");
        var longBook = MangaSizeModel.plan(new int[] { 1000 });
        check(longBook != null && Arrays.equals(longBook.indices, new int[] { 166, 500, 833 }),
                "a 1000-page single chapter still uses only 3 samples");
        check(MangaSizeModel.plan(new int[] { 1,1,1,1,1,1,1,1,1 }) == null, "limited chapter fetches");
        check(MangaSizeModel.plan(new int[] { Integer.MAX_VALUE, 1 }) == null, "no page count overflow");
        check(MangaSizeModel.project(plan, new long[] { 106000, 300000, 420000 }) == 8260000, "project JPEG bytes, not original CDN bytes");
        check(MangaSizeModel.project(plan, new long[] { 106000, 300000 }) < 0, "failed sample not projected");
        check(MangaSizeModel.project(plan, new long[] { 1, 0, 3 }) < 0, "empty sample not projected");
        check(MangaSizeModel.project(plan, new long[] { 1, Long.MAX_VALUE, 3 }) < 0, "no bad input overflow");
        check("1234".equals(MangaSizeModel.id("JM1234")), "label spelling uses same title ID");
        check(MangaSizeModel.id("../1234") == null && MangaSizeModel.id(null) == null, "never treat arbitrary paths as IDs");

        Path root = Files.createTempDirectory("jm-manga-size-test");
        try {
            Path album = Files.createDirectory(root.resolve("1234"));
            Path chapter = Files.createDirectory(album.resolve("001 first"));
            Files.write(chapter.resolve("00001.jpg"), new byte[113]);
            Files.write(chapter.resolve("00002.jpg"), new byte[87]);
            Files.write(chapter.resolve("cover.jpg"), new byte[83]);
            Files.write(album.resolve("info.json"), new byte[1001]);
            check(MangaSizeModel.localBytes(album.toFile()) == 200, "only saved page image bytes");
            Path partial = Files.createDirectory(root.resolve(".1234-partial"));
            Path partialChapter = Files.createDirectory(partial.resolve("001 hidden"));
            Files.write(partialChapter.resolve("00001.jpg"), new byte[333]);
            check(MangaSizeModel.localBytes(partial.toFile()) < 0, "never advertise staged data");
            Files.write(chapter.resolve("00003.jpg"), new byte[0]);
            check(MangaSizeModel.localBytes(album.toFile()) < 0, "does not promote truncated legacy files");
        } finally {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
            }
        }
        System.out.println("PASS manga-size: ID, exact JPEG bytes, bounded plan, projection, and staged/incomplete input");
    }
}
