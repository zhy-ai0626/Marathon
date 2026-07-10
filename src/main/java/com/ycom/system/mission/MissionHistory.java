package com.ycom.system.mission;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Remembers which mission templates the last few runs used so consecutive
 * runs feel fresh. {@link MissionService} prefers templates absent from the
 * window; when the pool is smaller than the window can hold, the least
 * recently used templates are preferred as a fallback, so picking never
 * fails regardless of pool size.
 *
 * <p>Synchronized because runs are created from the FX thread while tests
 * may drive it directly; the window is tiny so contention is irrelevant.
 */
public final class MissionHistory {

    public static final int WINDOW_RUNS = 5;

    /** Oldest run first, newest last. */
    private final Deque<List<Integer>> recentRuns = new ArrayDeque<>();

    /**
     * How recently a template was used: 0 = not in the window, higher =
     * more recent. Sorting templates ascending by this rank yields
     * "never used first, then least recently used".
     */
    public synchronized int recencyRank(int templateId) {
        int rank = 0;
        int index = 1;
        for (List<Integer> run : recentRuns) {
            if (run.contains(templateId)) {
                rank = index;
            }
            index++;
        }
        return rank;
    }

    public synchronized void record(List<Integer> templateIds) {
        recentRuns.addLast(List.copyOf(templateIds));
        while (recentRuns.size() > WINDOW_RUNS) {
            recentRuns.removeFirst();
        }
    }
}
