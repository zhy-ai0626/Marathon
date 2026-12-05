package com.ycom.account;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A registered player's persistent progress: wallet (coins, revival
 * capsules, head starts), high score, owned skins and the selected skin.
 *
 * <p>Pure in-memory model — reading and writing {@code accounts.dat} is
 * {@link AccountStore}'s job. The classic skin is always considered
 * owned; mutators enforce simple invariants (non-negative amounts, only
 * owned skins selectable) so persisted state stays consistent.
 */
public class Account {
    private String username;
    private String passwordHash;
    private int coins;
    private int capsules;
    private int highScore;
    private int endlessHighScore;
    private int endlessBestDistance;
    private int endlessBestTimeSeconds;
    private final Set<String> ownedSkins = new LinkedHashSet<>();
    private String selectedSkinId = PlayerSkin.CLASSIC.id();
    private int headStarts;

    public Account(String username, String passwordHash, int coins, int capsules, int highScore) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.coins = coins;
        this.capsules = capsules;
        this.highScore = highScore;
    }

    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public int getCoins() { return coins; }
    public int getCapsules() { return capsules; }
    public int getHighScore() { return highScore; }
    public int getEndlessHighScore() { return endlessHighScore; }
    public int getEndlessBestDistance() { return endlessBestDistance; }
    public int getEndlessBestTimeSeconds() { return endlessBestTimeSeconds; }

    public void addCoins(int amount) {
        if (amount > 0) this.coins += amount;
    }

    public boolean trySpendCoins(int amount) {
        if (amount > 0 && this.coins >= amount) {
            this.coins -= amount;
            return true;
        }
        return false;
    }

    public void addCapsules(int amount) {
        if (amount > 0) this.capsules += amount;
    }

    public boolean trySpendCapsule() {
        if (this.capsules > 0) {
            this.capsules--;
            return true;
        }
        return false;
    }

    void syncBalances(int coins, int capsules) {
        this.coins = Math.max(0, coins);
        this.capsules = Math.max(0, capsules);
    }

    public boolean ownsSkin(String skinId) {
        return PlayerSkin.CLASSIC.id().equals(skinId) || ownedSkins.contains(skinId);
    }

    public void unlockSkin(String skinId) {
        if (skinId != null && !skinId.isBlank() && !PlayerSkin.CLASSIC.id().equals(skinId)) {
            ownedSkins.add(skinId);
        }
    }

    public String getSelectedSkinId() { return selectedSkinId; }

    public void setSelectedSkinId(String skinId) {
        if (ownsSkin(skinId)) {
            this.selectedSkinId = skinId;
        }
    }

    /** Owned skins (excluding the always-owned classic) as a comma-separated list. */
    public String ownedSkinsCsv() {
        return String.join(",", ownedSkins);
    }

    public int getHeadStarts() { return headStarts; }

    public void addHeadStarts(int amount) {
        if (amount > 0) this.headStarts += amount;
    }

    public boolean tryConsumeHeadStart() {
        if (this.headStarts > 0) {
            this.headStarts--;
            return true;
        }
        return false;
    }

    /** Restores fields 6-8 of a persisted record; used only by {@link AccountStore#load()}. */
    void restoreExtras(String skinsCsv, String selectedSkinId, int headStarts) {
        ownedSkins.clear();
        if (skinsCsv != null && !skinsCsv.isBlank()) {
            for (String id : skinsCsv.split(",")) {
                unlockSkin(id.trim());
            }
        }
        this.selectedSkinId = ownsSkin(selectedSkinId) ? selectedSkinId : PlayerSkin.CLASSIC.id();
        this.headStarts = Math.max(0, headStarts);
    }

    public void tryUpdateHighScore(int score) {
        if (score > this.highScore) {
            this.highScore = score;
        }
    }

    public boolean tryUpdateEndlessHighScore(int score) {
        if (score > this.endlessHighScore) {
            this.endlessHighScore = score;
            return true;
        }
        return false;
    }

    public boolean tryUpdateEndlessBestDistance(int distanceMeters) {
        if (distanceMeters > this.endlessBestDistance) {
            this.endlessBestDistance = distanceMeters;
            return true;
        }
        return false;
    }

    public boolean tryUpdateEndlessBestTimeSeconds(int survivalSeconds) {
        if (survivalSeconds > this.endlessBestTimeSeconds) {
            this.endlessBestTimeSeconds = survivalSeconds;
            return true;
        }
        return false;
    }

    /** Restores endless-mode personal records; used only by persistence loading. */
    void restoreEndlessStats(int score, int distanceMeters, int survivalSeconds) {
        this.endlessHighScore = Math.max(0, score);
        this.endlessBestDistance = Math.max(0, distanceMeters);
        this.endlessBestTimeSeconds = Math.max(0, survivalSeconds);
    }

    public boolean checkPassword(String password) {
        if (PasswordHasher.isHashed(passwordHash)) {
            return PasswordHasher.verify(password, passwordHash);
        }
        // Legacy record written before hashing was introduced.
        return passwordHash.equals(password);
    }

    boolean hasLegacyPassword() {
        return !PasswordHasher.isHashed(passwordHash);
    }

    void upgradePasswordHash(String newHash) {
        this.passwordHash = newHash;
    }

}
