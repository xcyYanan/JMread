package com.local.litereader.perf;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;

/** Pure scheduling state, accessed under the owning reader session's monitor. */
final class PageGroupPlan {
    static final int SIZE = 5, WINDOW = PageGroupLimits.WINDOW, SEEK_LOOKBACK = 5;
    private static final int NO_HOME = -1, STOLEN_HOME = -2;
    static final class Claim {
        final int page, lane;
        final boolean stolen;
        final int replacementFor;
        Claim(int page, int lane, boolean stolen, int replacementFor) {
            this.page = page; this.lane = lane; this.stolen = stolen; this.replacementFor = replacementFor;
        }
    }

    private final int count, lanes, all;
    private final int[] home;
    private final boolean[] started;
    private final Claim[] active;
    private final BitSet complete = new BitSet();
    private final HashMap<Integer, Claim> running = new HashMap<>();
    private final HashMap<Integer, Integer> failed = new HashMap<>();
    private final LinkedHashSet<Integer> urgent = new LinkedHashSet<>();
    private final LinkedHashMap<Integer, Integer> handoffs = new LinkedHashMap<>();
    private final BitSet handedOff = new BitSet();
    private final RollingGroupReservations reservations;
    private int start = -1, viewFirst, viewCount, prefetchFloor, seekAnchor = -1, seekOrigin = -1;

    PageGroupPlan(int count, int lanes) {
        this.count = count; this.lanes = lanes; all = (1 << lanes) - 1;
        home = new int[lanes]; Arrays.fill(home, NO_HOME);
        started = new boolean[lanes]; active = new Claim[lanes];
        reservations = PageGroupLimits.GROUPS_PER_LANE > 1
                ? new RollingGroupReservations(lanes, PageGroupLimits.GROUPS_PER_LANE, groupsFor(count)) : null;
    }

    void focus(int first, int visible) {
        if (first < 0 || first >= count) return;
        if (first < prefetchFloor) prefetchFloor = first;
        viewFirst = first;
        viewCount = Math.min(Math.max(1, visible), 5);
        if (seekOrigin >= 0 && (first < seekOrigin - SEEK_LOOKBACK || first > seekOrigin + SIZE)) seekOrigin = -1;
        if (PageGroupLimits.CONTINUOUS) {
            if (start < 0) moveWindow(0);
            return;
        }
        moveWindow(first / SIZE);
    }

    private void moveWindow(int anchor) {
        if (start == anchor) return;
        if (start < 0 || Math.abs((long)anchor - start) >= (reservations == null ? WINDOW : lanes + 1)) {
            for (int i = 0; i < lanes; i++) home[i] = anchor + i;
            Arrays.fill(started, false);
        } else {
            for (int i = 0; i < lanes; i++) {
                if (home[i] >= 0 && (home[i] < anchor || home[i] >= anchor + WINDOW)) home[i] = NO_HOME;
            }
        }
        if (reservations != null) reservations.focus(anchor);
        start = anchor;
    }

    private void advanceWindow() {
        if (start < 0) return;
        int cursor = start, end = groupsFor(count);
        while (cursor < end && settled(cursor)) ++cursor;
        moveWindow(cursor);
    }

    boolean prefetchFinished() { return start >= 0 && start == groupsFor(count); }
    int loadedPages() { return complete.cardinality(); }

    void seek(int first, int visible) {
        if (PageGroupLimits.FROM_HEAD) return;
        if (first < 0 || first >= count) return;
        prefetchFloor = Math.max(0, first - SEEK_LOOKBACK);
        seekAnchor = done(first) || exhausted(first) ? -1 : first;
        seekOrigin = first;
        focus(first, visible);
        urgent.removeIf(p -> !nearSeek(p));
    }
    boolean nearSeek(int page) {
        return page >= prefetchFloor && (inWindow(page)
                || (seekOrigin >= 0 && page >= seekOrigin - SEEK_LOOKBACK && page < seekOrigin));
    }
    void enterTransfer(Claim claim) {
        if (claim.page == seekAnchor && running.get(claim.page) == claim) seekAnchor = -1;
    }

    boolean inWindow(int page) { return start >= 0 && page >= 0 && page < count
            && page / SIZE >= start && page / SIZE < start + windowGroups(); }
    int windowGroups() { return reservations == null ? WINDOW : reservations.size(); }
    int reservedOwner(int group) { return reservations == null ? owner(group) : reservations.owner(group); }
    private static int groupsFor(int pages) { return (int)(((long)pages + SIZE - 1) / SIZE); }
    int openGroups() { return start < 0 ? 0 : openEnd() - start; }
    private int openEnd() {
        if (reservations == null) return Math.min(groupsFor(count), start + WINDOW);
        final int limit = reservations.end();
        int edge = Math.min(limit, start + lanes + 1);
        for (int group = start; group < edge && edge < limit; ++group) {
            if (settled(group)) ++edge;
        }
        return edge;
    }
    private boolean settled(int group) {
        int begin = group * SIZE;
        for (int i = begin; i < count && i - begin < SIZE; ++i) {
            if (!done(i) && !exhausted(i)) return false;
        }
        return true;
    }
    boolean visible(int page) { return start >= 0 && page >= viewFirst && page < viewFirst + viewCount; }
    boolean hasViewport() { return start >= 0; }
    boolean done(int page) { return complete.get(page); }
    boolean exhausted(int page) { return failed.getOrDefault(page, 0) == all; }
    Claim inFlight(int page) { return running.get(page); }
    int waitingVisible(BitSet extra) {
        if (start < 0) return 0;
        int waiting = 0;
        for (int i = viewFirst; i < viewFirst + viewCount && i < count; ++i) if (unassigned(i)) waiting++;
        for (int i = extra.nextSetBit(0); i >= 0 && i < count; i = extra.nextSetBit(i+1))
            if (!visible(i) && unassigned(i)) waiting++;
        return waiting;
    }
    boolean laneCanServeVisible(int lane, BitSet extra) {
        if (start < 0) return false;
        for (int i = viewFirst; i < viewFirst + viewCount && i < count; ++i) if (ready(i, lane)) return true;
        for (int i = extra.nextSetBit(0); i >= 0 && i < count; i = extra.nextSetBit(i+1)) if (ready(i, lane)) return true;
        return false;
    }
    private boolean unassigned(int page) { return !done(page) && !exhausted(page) && inFlight(page) == null; }
    void demand(int page) { if (page >= 0 && page < count) urgent.add(page); }
    void releaseDemand(int page) { urgent.remove(page); }
    Claim direct(int page) { return running.containsKey(page) ? null : claim(page, -1, false); }

    boolean canTakeOver(Claim previous, int peer) {
        return previous.lane >= 0 && peer != previous.lane && running.get(previous.page) == previous
                && !handedOff.get(previous.page) && (failed.getOrDefault(previous.page, 0) & (1 << peer)) == 0;
    }
    void requestTakeover(Claim previous) {
        if (running.get(previous.page) != previous || handedOff.get(previous.page)) return;
        handedOff.set(previous.page);
        handoffs.put(previous.page, previous.lane);
    }

    private Claim claim(int page, int lane, boolean stolen) {
        var source = handoffs.remove(page);
        var c = new Claim(page, lane, stolen || source != null, source != null ? source : -1);
        running.put(page, c);
        if (lane >= 0) {
            active[lane] = c;
            if ((reservations == null ? home[lane] == page / SIZE : reservations.owner(page / SIZE) == lane))
                started[lane] = true;
        }
        return c;
    }

    void finish(Claim c, boolean ok, boolean attempted) {
        if (c == null || running.get(c.page) != c) return;
        if (ok || attempted) enterTransfer(c);
        running.remove(c.page);
        if (c.lane >= 0) active[c.lane] = null;
        if (ok) {
            complete.set(c.page); failed.remove(c.page); urgent.remove(c.page);
        } else if (attempted && c.lane >= 0) {
            failed.put(c.page, failed.getOrDefault(c.page, 0) | (1 << c.lane));
        }
        if (ok || exhausted(c.page)) handoffs.remove(c.page);
        if (PageGroupLimits.CONTINUOUS && (ok || attempted)) advanceWindow();
    }

    private boolean ready(int page, int lane) {
        return page >= 0 && page < count && !complete.get(page) && !running.containsKey(page)
                && (failed.getOrDefault(page, 0) & (1 << lane)) == 0;
    }
    private int pending(int group, int lane) {
        if (group < 0) return -1;
        int begin = group * SIZE;
        for (int i = Math.max(prefetchFloor, begin); i < count && i - begin < SIZE; i++) if (ready(i, lane)) return i;
        return -1;
    }
    private int owner(int group) {
        for (int i = 0; i < lanes; i++) if (home[i] == group) return i;
        return -1;
    }

    Claim next(int lane) { return next(lane, false); }

    Claim next(int lane, boolean measuredSlow) { return next(lane, measuredSlow, null); }

    Claim next(int lane, boolean measuredSlow, BitSet explicitVisible) {
        if (start < 0 || active[lane] != null) return null;
        if (seekAnchor >= 0) return ready(seekAnchor, lane) ? claim(seekAnchor, lane, false) : null;
        for (int i = viewFirst; i < viewFirst + viewCount && i < count; i++) {
            if (ready(i, lane)) return claim(i, lane, false);
        }
        if (explicitVisible != null) {
            for (int i = explicitVisible.nextSetBit(0); i >= 0 && i < count; i = explicitVisible.nextSetBit(i+1))
                if (ready(i, lane)) return claim(i, lane, false);
        }
        for (int page : handoffs.keySet()) if (ready(page, lane)) return claim(page, lane, true);
        for (int i : urgent) if (ready(i, lane)) return claim(i, lane, false);
        if (seekOrigin >= 0) {
            for (int i = Math.max(0, seekOrigin - SEEK_LOOKBACK); i < seekOrigin; i++) {
                if (ready(i, lane)) return claim(i, lane, false);
            }
        }
        if (reservations != null) return nextReserved(lane, measuredSlow);
        started[lane] = true;
        if (measuredSlow && (!PageGroupLimits.NEARBY_AFTER_SCROLL || home[lane] != NO_HOME)) {
            // Move measured slow workers farther back only when no visible/waiting page needs this line.
            for (int g = start + WINDOW - 1; g > Math.max(start, home[lane]); g--) {
                if (owner(g) >= 0) continue;
                int far = pending(g, lane);
                if (far >= 0) { home[lane] = g; return claim(far, lane, false); }
            }
        }
        int next = pending(home[lane], lane);
        if (next >= 0) return claim(next, lane, false);
        // Only a truly stolen group gets the original back-of-window reassignment. A lane
        // released by normal scrolling should help with the closest unfinished group instead.
        if (home[lane] == STOLEN_HOME || (!PageGroupLimits.NEARBY_AFTER_SCROLL && home[lane] < 0)) {
            for (int g = start; g < start + WINDOW; g++) {
                if (owner(g) < 0 && (next = pending(g, lane)) >= 0) {
                    home[lane] = g;
                    return claim(next, lane, false);
                }
            }
        }
        for (int g = start; g < start + WINDOW; g++) {
            int previous = owner(g);
            if (previous >= 0 && !started[previous] && pending(g, previous) >= 0) continue;
            next = pending(g, lane);
            if (next < 0) continue;
            if (previous >= 0) home[previous] = STOLEN_HOME;
            home[lane] = g;
            return claim(next, lane, previous >= 0 && previous != lane);
        }
        return null;
    }

    Claim nextDeferred(int lane) {
        if (start < 0 || active[lane] != null) return null;
        for (int group = openEnd() - 1; group >= start; --group) {
            int begin = group * SIZE;
            for (int page = Math.max(prefetchFloor, begin); page < count && page - begin < SIZE; ++page) {
                if (ready(page, lane) && !(handoffs.containsKey(page) && handoffs.get(page) == lane)) {
                    return claim(page, lane, false);
                }
            }
        }
        return null;
    }

    private Claim nextReserved(int lane, boolean measuredSlow) {
        final int end = openEnd(), later = reservations.later(lane);
        if (!started[lane]) {
            for (int group = start; group < end; ++group) {
                if (reservations.owner(group) != lane) continue;
                int page = pending(group, lane);
                if (page >= 0) { home[lane] = group; return claim(page, lane, false); }
            }
        }
        started[lane] = true;
        if (later >= start && later < end && reservations.owner(later) == lane) {
            int page = pending(later, lane);
            reservations.clearLater(lane);
            if (page >= 0) return claim(page, lane, false);
        }
        if (measuredSlow) {
            // Give initial groups a chance to start before using the more distant ready groups.
            for (int group = end - 1; group >= start + lanes; --group) {
                if (reservations.owner(group) == lane && home[lane] != NO_HOME) {
                    int page = pending(group, lane);
                    if (page >= 0) { home[lane] = group; return claim(page, lane, false); }
                }
            }
        }
        for (int group = start; group < end; ++group) {
            int page = pending(group, lane);
            if (page < 0) continue;
            int previous = reservations.owner(group);
            if (previous == lane) { home[lane] = group; return claim(page, lane, false); }
            if (previous < 0 || !started[previous] || (active[previous] == null && pending(group, previous) >= 0))
                continue;
            int donor = laterGroupForSwap(lane, group, end);
            if (donor >= 0) reservations.trade(group, donor, lane, previous);
            home[lane] = group;
            return claim(page, lane, true);
        }
        return null;
    }

    private int laterGroupForSwap(int fast, int near, int end) {
        // First exchange an opened future group, so the slow owner immediately has later
        // work after finishing its current page. Otherwise exchange a still-closed group.
        for (int pass = 0; pass < 2; ++pass) {
            int first = pass == 0 ? near + 1 : end;
            int last = pass == 0 ? end : reservations.end();
            for (int group = last - 1; group >= first; --group) {
                if (reservations.owner(group) != fast || pending(group, fast) < 0) continue;
                boolean inFlight = false;
                int begin = group * SIZE;
                for (int page = begin; page < count && page - begin < SIZE; ++page) {
                    if (running.containsKey(page)) { inFlight = true; break; }
                }
                if (!inFlight) return group;
            }
        }
        return -1;
    }
}
