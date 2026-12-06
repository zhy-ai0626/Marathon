package com.ycom.theme;

/**
 * Per-map obstacle language. A kit decides how the three base hazards
 * (jump / slide / lane block) look, and which signature hazard may replace
 * a fraction of lane blocks.
 *
 * <p>Signature hazards are deliberately <em>no harder</em> than the static
 * lane block they replace, so {@code ChunkValidator}'s conservative lane
 * model stays valid: swinging and vertical gates leave the lane free for
 * part of their cycle, and the rolling hazard starts further ahead than a
 * static block while clearing behind the player.</p>
 */
public enum ObstacleKit {

    /** Ukiyo-e Japan: wooden hurdles, shrine beams, stone guardians. */
    JAPANESE(Signature.NONE),
    /** Neon city: construction barriers, gantries, parked cars. */
    URBAN(Signature.NONE),
    /** Subway tunnel: luggage stacks, hanging signs, maintenance carts. */
    TUNNEL(Signature.NONE),
    /** Chinese lantern festival: lantern racks, paifang beams, stone lions, swinging lantern strings. */
    CHINESE(Signature.SWINGING),
    /** American highway: pickup beds, billboards, striped barricades, rolling oil drums. */
    AMERICAN(Signature.ROLLING),
    /** Desert ruins: broken columns, sandstone lintels, boulders, rising obelisks. */
    DESERT(Signature.RISING),
    /** Snow pass: snowdrifts, ice eaves, ice walls, falling icicles. */
    SNOW(Signature.FALLING),
    /** Lava cavern: basalt stumps, rock lintels, magma boulders. */
    LAVA(Signature.NONE);

    /** The extra hazard family a kit may spawn in place of a lane block. */
    public enum Signature { NONE, SWINGING, ROLLING, RISING, FALLING }

    private final Signature signature;

    ObstacleKit(Signature signature) {
        this.signature = signature;
    }

    public Signature signature() {
        return signature;
    }

    public boolean hasSignature() {
        return signature != Signature.NONE;
    }
}
