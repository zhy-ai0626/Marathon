package com.ycom.core;

import java.util.Random;

/**
 * Per-run random source: one master seed, split into named independent
 * streams so every gameplay system draws from its own deterministic
 * {@link Random} and never perturbs another system's sequence.
 *
 * <p>Stream seeds are {@code masterSeed XOR fnv1a64(name)}. FNV-1a is
 * spec-stable (unlike identity hashes), so the same master seed and stream
 * name reproduce the same sequence across JVMs and restarts — the property
 * the daily challenge and replays depend on.
 */
public final class RunRng {

    private final long masterSeed;

    public RunRng(long masterSeed) {
        this.masterSeed = masterSeed;
    }

    public long masterSeed() {
        return masterSeed;
    }

    /** A deterministic, independent stream for the given subsystem name. */
    public Random stream(String name) {
        return new Random(masterSeed ^ fnv1a64(name));
    }

    static long fnv1a64(String s) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            hash ^= s.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }
}
