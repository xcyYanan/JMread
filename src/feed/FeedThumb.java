package com.local.litereader.perf;

/** Scrollbar geometry shared by drawing and the draggable hit target. */
final class FeedThumb {
    final int range;
    final float top, rail, length;

    private FeedThumb(int range, float top, float rail, float length) {
        this.range = range; this.top = top; this.rail = rail; this.length = length;
    }

    static FeedThumb measure(int height, int scrollRange, float inset, float minimum) {
        int range = Math.max(0, scrollRange);
        float rail = Math.max(0, height - 2 * inset);
        float proportional = (float)(rail * (double)height / Math.max(1.0, (double)height + range));
        return new FeedThumb(range, inset, rail, Math.min(rail, Math.max(minimum, proportional)));
    }

    static int gutterStart(int width, int originalRightPadding, int gutter) {
        return Math.max(0, width - originalRightPadding - gutter);
    }

    static float gutterCenter(int width, int originalRightPadding, int gutter) {
        return (gutterStart(width, originalRightPadding, gutter) + width - originalRightPadding) / 2f;
    }

    static boolean hitsGutter(int width, int originalRightPadding, int gutter, float x) {
        return gutter > 0 && x >= gutterStart(width, originalRightPadding, gutter)
                && x < width - originalRightPadding;
    }

    boolean visible() { return range > 0 && rail - length >= 1f; }
    float startForScroll(int scroll) {
        if (!visible()) return top;
        return top + (float)((rail - length) * (double) Math.max(0, Math.min(range, scroll)) / range);
    }
    int scrollForCenter(float center) { return scrollForThumbStart(center - length / 2f); }
    int scrollForThumbStart(float start) {
        if (!visible()) return 0;
        double fraction = Math.max(0, Math.min(1, (start - top) / (double)(rail - length)));
        return (int)Math.round(fraction * range);
    }
}
