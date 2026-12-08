package com.local.litereader.perf;

/** UI-only token owner: invalidating a request does not let its late completion commit. */
final class RequestEpoch {
    private long generation;
    long begin() { return ++generation; }
    void invalidate() { ++generation; }
    boolean current(long token) { return token == generation; }
}
