package com.local.litereader.perf;

import a.l0;
import android.util.Log;
import android.widget.LinearLayout;
import com.local.litereader.android.MainActivity;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Consumer;

/** Only constructs cards in the active library/downloads view; storage and task cards stay original. */
public final class ShelfBatches {
    private ShelfBatches() { }

    public static void favorites(MainActivity activity, LinearLayout owner, ArrayList<l0> rows, String folder) {
        start(owner, "favorites", new ShelfBatchCursor<>(rows), row -> activity.qaShelfCard(owner, folder, row));
    }

    public static void downloads(MainActivity activity, LinearLayout owner, File[] rows) {
        start(owner, "downloads", new ShelfBatchCursor<>(Arrays.asList(rows)), row -> activity.qaDownloadCard(owner, row));
    }

    private static <T> void start(LinearLayout owner, String kind, ShelfBatchCursor<T> batch, Consumer<T> render) {
        append(kind, batch, render);
        if (!batch.hasMore()) return;
        PagedScrollView.bind(owner, null, () -> {
            if (!owner.isAttachedToWindow()) return;
            append(kind, batch, render);
            if (!batch.hasMore()) PagedScrollView.setMore(owner, null);
        });
    }

    private static <T> void append(String kind, ShelfBatchCursor<T> batch, Consumer<T> render) {
        int added = batch.append(render);
        if (added > 0) Log.i("JMreadPerf", "shelf_batch kind=" + kind + " added=" + added
                + " shown=" + batch.shown() + " total=" + batch.size());
    }
}
