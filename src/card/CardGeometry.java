package com.local.litereader.perf;

/** Local display policy. Width is the app window's available dp, not the physical screen pixels. */
final class CardGeometry {
    private final int width;
    private final float font;
    // shelf, listing, related, detail, appearance preview
    private static final int[][] COVER = {{48,66,52,84,60}, {58,86,64,116,72}, {66,100,76,138,84}};
    CardGeometry(int width, float font) { this.width = width > 0 ? width : 412; this.font = font; }
    private int tier() { return width < 360 ? 0 : width < 600 ? 1 : 2; }
    int gutter() { return tier() == 0 ? 12 : tier() == 1 ? 16 : 24; }
    int cardPadX() { return tier() == 0 ? 12 : tier() == 1 ? 15 : 18; }
    int cardPadY() { return tier() == 0 ? 12 : tier() == 1 ? 14 : 16; }
    int cardGap() { return tier() == 0 ? 8 : tier() == 1 ? 10 : 12; }
    int pageMax() { return width > 760 ? 760 : -1; }
    int cover(int role) {
        int raw = COVER[tier()][role];
        return font >= 1.3f && width < 540 ? Math.max(42, raw - (role == 3 ? 8 : 4)) : raw;
    }
    static int coverHeight(int width) { return Math.round(width * 4f / 3f); }
    boolean shelveActions() { return width < 440 || (font >= 1.3f && width < 600); }
    boolean stackShelfButtons() { return width < 296 || font >= 1.55f; }
    boolean stackAlbumButtons() { return width < 366 || (width < 480 && font >= 1.35f); }
    boolean stackAlbumFooter() { return width < 366 || (width < 520 && font >= 1.3f); }
}
