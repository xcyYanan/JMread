package com.local.litereader.perf;

final class RelatedBatchEdge {
    private boolean armed, consumed;
    void start() { armed = consumed = false; }
    void arm(boolean up) { armed = up; }
    void cancel() { armed = false; }
    boolean consume(boolean bottom) {
        if (!bottom || !armed || consumed) return false;
        consumed = true;
        armed = false;
        return true;
    }
}
