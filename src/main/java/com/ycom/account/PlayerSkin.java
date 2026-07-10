package com.ycom.account;

/**
 * Purchasable runner appearances sold in the shop.
 *
 * <p>Each skin's {@link #id()} doubles as the persistence token in
 * {@code accounts.dat} and as the texture-atlas key prefix for its two
 * run frames ({@code <id>_run_1} / {@code <id>_run_2}). {@link #CLASSIC}
 * is always owned and uses the default animation sheets instead.</p>
 */
public enum PlayerSkin {
    CLASSIC("classic", "CLASSIC", 0),
    CHERYL("cheryl", "CHERYL", 500),
    DAVE("dave", "DAVE", 500),
    MATT("matt", "MATT", 500),
    MAZZ("mazz", "MAZZ", 500);

    private final String id;
    private final String displayName;
    private final int price;

    PlayerSkin(String id, String displayName, int price) {
        this.id = id;
        this.displayName = displayName;
        this.price = price;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public int price() { return price; }

    /** Resolves a persisted id back to a skin; unknown ids fall back to CLASSIC. */
    public static PlayerSkin fromId(String id) {
        if (id != null) {
            for (PlayerSkin skin : values()) {
                if (skin.id.equals(id)) return skin;
            }
        }
        return CLASSIC;
    }
}
