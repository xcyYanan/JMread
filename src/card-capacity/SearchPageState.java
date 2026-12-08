package com.local.litereader.perf;

import java.util.HashSet;
import java.util.Set;

/** UI-thread state; server progress is independent of rendered/deduplicated cards. */
final class SearchPageState {
    private final Set<String> shown = new HashSet<>();
    private int next = 1;
    private int pending;
    private int visible;
    private long consumed;

    boolean more() { return next != 0; }
    int visible() { return visible; }

    int begin() {
        if (pending != 0 || !more()) return 0;
        return pending = next;
    }

    void failed(int page) {
        if (pending == page) pending = 0;
    }

    boolean complete(int page, int raw, int total) {
        if (pending == 0 || pending != page) return false;
        pending = 0;
        consumed += raw;
        next = raw == 0 || consumed >= total || page == Integer.MAX_VALUE ? 0 : page + 1;
        return true;
    }

    boolean add(String rawId) {
        String key = TagRules.id(rawId);
        if (key.isEmpty()) key = TagRules.normalize(rawId);
        if (!key.isEmpty() && !shown.add(key)) return false;
        visible++;
        return true;
    }
}
