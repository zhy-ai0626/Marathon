package com.ycom.account;

/**
 * Facade over the current player's account for the game states.
 *
 * <p>States read wallet/high-score values and commit run results through this
 * class instead of touching {@link Session} and {@link AccountStore} statics
 * directly. Guests are handled transparently: reads return the in-memory guest
 * balances and writes are never persisted for them.</p>
 */
public class PlayerProfile {

    /** Result of committing a finished run to the account. */
    public record RunSettlement(boolean newHighScore, boolean newDistanceRecord, boolean newTimeRecord) {
        public RunSettlement(boolean newHighScore) {
            this(newHighScore, false, false);
        }
    }

    public boolean isLoggedIn() {
        return Session.isLoggedIn();
    }

    public boolean isGuest() {
        return Session.isGuest();
    }

    public String username() {
        Account acc = Session.current();
        return acc == null ? "" : acc.getUsername();
    }

    public int coins() {
        Account acc = Session.current();
        return acc == null ? 0 : acc.getCoins();
    }

    public int capsules() {
        Account acc = Session.current();
        return acc == null ? 0 : acc.getCapsules();
    }

    public int highScore() {
        Account acc = Session.current();
        return acc == null ? 0 : acc.getHighScore();
    }

    public int endlessHighScore() {
        Account acc = Session.current();
        return acc == null ? 0 : acc.getEndlessHighScore();
    }

    public int endlessBestDistance() {
        Account acc = Session.current();
        return acc == null ? 0 : acc.getEndlessBestDistance();
    }

    public int endlessBestTimeSeconds() {
        Account acc = Session.current();
        return acc == null ? 0 : acc.getEndlessBestTimeSeconds();
    }

    /**
     * Buys one revival capsule for {@code price} coins.
     *
     * @return true if the purchase succeeded and was persisted
     */
    public boolean buyCapsule(int price) {
        Account acc = Session.current();
        if (acc == null || !Session.isLoggedIn()) {
            return false;
        }
        if (!acc.trySpendCoins(price)) {
            return false;
        }
        acc.addCapsules(1);
        AccountStore.save();
        return true;
    }

    // ---------- skins ----------

    /** The skin the player currently runs with; guests always get CLASSIC. */
    public PlayerSkin selectedSkin() {
        Account acc = Session.current();
        return acc == null ? PlayerSkin.CLASSIC : PlayerSkin.fromId(acc.getSelectedSkinId());
    }

    public boolean ownsSkin(PlayerSkin skin) {
        if (skin == PlayerSkin.CLASSIC) return true;
        Account acc = Session.current();
        return acc != null && acc.ownsSkin(skin.id());
    }

    /**
     * Makes an already-owned skin the active one.
     *
     * @return true if the skin was owned and is now selected
     */
    public boolean selectSkin(PlayerSkin skin) {
        Account acc = Session.current();
        if (acc == null || !acc.ownsSkin(skin.id())) {
            return false;
        }
        acc.setSelectedSkinId(skin.id());
        if (Session.isLoggedIn()) {
            AccountStore.save();
        }
        return true;
    }

    /**
     * Buys a skin at its own price and selects it immediately.
     *
     * @return true if the purchase succeeded and was persisted
     */
    public boolean buySkin(PlayerSkin skin) {
        Account acc = Session.current();
        if (acc == null || !Session.isLoggedIn() || skin == PlayerSkin.CLASSIC || acc.ownsSkin(skin.id())) {
            return false;
        }
        if (!acc.trySpendCoins(skin.price())) {
            return false;
        }
        acc.unlockSkin(skin.id());
        acc.setSelectedSkinId(skin.id());
        AccountStore.save();
        return true;
    }

    // ---------- head starts ----------

    public int headStarts() {
        Account acc = Session.current();
        return acc == null ? 0 : acc.getHeadStarts();
    }

    /**
     * Buys one head-start consumable for {@code price} coins.
     *
     * @return true if the purchase succeeded and was persisted
     */
    public boolean buyHeadStart(int price) {
        Account acc = Session.current();
        if (acc == null || !Session.isLoggedIn()) {
            return false;
        }
        if (!acc.trySpendCoins(price)) {
            return false;
        }
        acc.addHeadStarts(1);
        AccountStore.save();
        return true;
    }

    /**
     * Consumes one head start at the beginning of a run.
     *
     * @return true if one was available (the run then starts boosted)
     */
    public boolean tryConsumeHeadStart() {
        Account acc = Session.current();
        if (acc == null || !acc.tryConsumeHeadStart()) {
            return false;
        }
        if (Session.isLoggedIn()) {
            AccountStore.save();
        }
        return true;
    }

    /**
     * Commits the final wallet balances and score of a finished run.
     *
     * <p>This is the single place where run results reach the account, so
     * coins spent on revives are deducted correctly (the old per-frame sync
     * silently dropped negative deltas). Persists only for logged-in users.</p>
     */
    public RunSettlement settleRun(int finalScore, int coins, int capsules) {
        Account acc = Session.current();
        if (acc == null) {
            return new RunSettlement(false);
        }
        int previousBest = acc.getHighScore();
        acc.syncBalances(coins, capsules);
        acc.tryUpdateHighScore(finalScore);
        boolean newBest = acc.getHighScore() > previousBest;
        if (Session.isLoggedIn()) {
            AccountStore.save();
        }
        return new RunSettlement(newBest);
    }

    /**
     * Commits an Endless-mode run: syncs wallet balances and updates independent
     * endless records (score, distance, survival time) without touching {@code highScore}.
     */
    public RunSettlement settleEndlessRun(int finalScore, int distanceMeters, int survivalSeconds,
                                          int coins, int capsules) {
        Account acc = Session.current();
        if (acc == null) {
            return new RunSettlement(false);
        }
        acc.syncBalances(coins, capsules);
        boolean newScore = acc.tryUpdateEndlessHighScore(finalScore);
        boolean newDistance = acc.tryUpdateEndlessBestDistance(distanceMeters);
        boolean newTime = acc.tryUpdateEndlessBestTimeSeconds(survivalSeconds);
        if (Session.isLoggedIn()) {
            AccountStore.save();
        }
        return new RunSettlement(newScore, newDistance, newTime);
    }
}
