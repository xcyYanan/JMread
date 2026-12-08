package com.local.litereader.perf;

/** Continuous six-route preload with early replacement on real network stalls. */
final class PageGroupLimits {
    static final int LANES = 6, GROUPS_PER_LANE = 5, WINDOW = LANES * GROUPS_PER_LANE;
    static final boolean FROM_HEAD = true, NEARBY_AFTER_SCROLL = true, CONTINUOUS = true, ACTIVE_TAKEOVER = true;
}
