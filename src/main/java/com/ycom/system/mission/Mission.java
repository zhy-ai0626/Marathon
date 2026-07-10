package com.ycom.system.mission;

/**
 * One per-run goal ("collect 30 coins", "run 1500 m", ...) with a coin
 * reward paid at run settlement when the target is reached.
 *
 * <p>Progress is written on the physics thread and read on the render
 * thread (HUD / game-over screen), hence the volatile field. Progress is
 * monotonic and clamps at the target; a mission never un-completes.
 */
public final class Mission {

    private final String description;
    private final int target;
    private final int rewardCoins;
    private volatile int progress;

    public Mission(String description, int target, int rewardCoins) {
        this.description = description;
        this.target = target;
        this.rewardCoins = rewardCoins;
    }

    public String description() { return description; }
    public int target() { return target; }
    public int rewardCoins() { return rewardCoins; }
    public int progress() { return progress; }

    public boolean isCompleted() {
        return progress >= target;
    }

    /** Adds {@code amount} (ignored if non-positive), clamped at the target. */
    public void addProgress(int amount) {
        if (amount <= 0) return;
        progress = Math.min(target, progress + amount);
    }

    /** Raises progress to {@code value} if higher (for distance/score style goals). */
    public void raiseProgressTo(int value) {
        if (value > progress) {
            progress = Math.min(target, value);
        }
    }

    /** e.g. {@code "12 / 30"} for HUD and settlement display. */
    public String progressText() {
        return progress + " / " + target;
    }
}
