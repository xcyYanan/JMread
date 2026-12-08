package com.local.litereader.perf;

/** Priority values consumed by the one network image lease pool. */
final class ImageScheduling {
    static final int CURRENT_PAGE = 0, VISIBLE_COVER = 1, PREFETCH = 2, BACKGROUND = 3;
    private ImageScheduling() {}
    static int cover(boolean visible) { return visible ? VISIBLE_COVER : BACKGROUND; }
    static int page(boolean visible, boolean reader) { return visible ? CURRENT_PAGE : reader ? PREFETCH : BACKGROUND; }
}
