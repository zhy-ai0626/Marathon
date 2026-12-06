package com.ycom.system;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Static safety checks for chunk layouts: geometry bounds plus a conservative
 * lane-walk reachability model. A chunk is valid only if a player entering
 * from ANY lane can survive every obstacle cluster — LANE_BLOCK is impassable,
 * action obstacles (jump/slide/sweeper/ramp) are survivable in-lane, and each
 * lane change needs at least {@link #MIN_Z_PER_LANE_STEP} of running room.
 * Used by tests and the seed stress profile; never runs in the game loop.
 */
public final class ChunkValidator {

    /** Minimum forward distance the model requires per single lane change. */
    public static final double MIN_Z_PER_LANE_STEP = 2.0;
    /** Hazards closer than this along z are treated as one simultaneous cluster. */
    public static final double CLUSTER_TOLERANCE = 1.0;
    /** Collectibles may overhang chunk bounds by this much (coin arcs do). */
    public static final double COLLECTIBLE_OVERHANG = 3.0;

    private ChunkValidator() {
    }

    public static boolean isHazard(EntityType type) {
        return switch (type) {
            case JUMP_OBSTACLE, SLIDE_OBSTACLE, LANE_BLOCK,
                 MOVING_OBSTACLE, CONTAINER_WITH_RAMP -> true;
            default -> false;
        };
    }

    /** Returns an empty list when the chunk is valid, else human-readable issues. */
    public static List<String> validate(Chunk chunk) {
        List<String> issues = new ArrayList<>();
        if (chunk.length <= 0.0) {
            issues.add("length must be positive, was " + chunk.length);
        }
        if (chunk.weight <= 0) {
            issues.add("weight must be positive, was " + chunk.weight);
        }
        for (EntitySpec spec : chunk.entities) {
            if (spec.lane < -1 || spec.lane > 1) {
                issues.add("lane out of range [-1,1]: " + spec.lane
                        + " (" + spec.type + " at z=" + spec.relZ + ")");
            }
            if (isHazard(spec.type)) {
                if (spec.relZ < 0.0 || spec.relZ > chunk.length) {
                    issues.add("hazard " + spec.type + " outside [0," + chunk.length
                            + "] at z=" + spec.relZ);
                }
            } else if (spec.relZ < -COLLECTIBLE_OVERHANG
                    || spec.relZ > chunk.length + COLLECTIBLE_OVERHANG) {
                issues.add("collectible " + spec.type + " far outside chunk at z=" + spec.relZ);
            }
        }
        issues.addAll(checkReachability(chunk));
        return issues;
    }

    /** Validates every chunk in the library; maps chunk name → issues (only offenders). */
    public static Map<String, List<String>> validateAll() {
        Map<String, List<String>> bad = new LinkedHashMap<>();
        for (Chunk c : ChunkLibrary.ALL) {
            List<String> issues = validate(c);
            if (!issues.isEmpty()) {
                bad.put(c.name, issues);
            }
        }
        return bad;
    }

    /**
     * Checks physical net clearance between consecutive {@code LANE_BLOCK} rows after
     * subtracting {@code Config.LANE_BLOCK_DEPTH}, ensuring forced lane switches have at
     * least {@link #MIN_Z_PER_LANE_STEP} metres of clear running room.
     */
    public static List<String> validateEndlessNetClearance(Chunk chunk) {
        List<String> issues = new ArrayList<>();
        List<EntitySpec> blocks = new ArrayList<>();
        for (EntitySpec spec : chunk.entities) {
            if (spec.type == EntityType.LANE_BLOCK && spec.lane >= -1 && spec.lane <= 1) {
                blocks.add(spec);
            }
        }
        if (blocks.size() < 2) {
            return issues;
        }
        blocks.sort((a, b) -> Double.compare(a.relZ, b.relZ));
        List<Double> clusterZ = new ArrayList<>();
        List<boolean[]> clusterBlocked = new ArrayList<>();
        double start = blocks.get(0).relZ;
        boolean[] blocked = new boolean[3];
        for (EntitySpec b : blocks) {
            if (b.relZ - start > CLUSTER_TOLERANCE) {
                clusterZ.add(start);
                clusterBlocked.add(blocked);
                start = b.relZ;
                blocked = new boolean[3];
            }
            blocked[b.lane + 1] = true;
        }
        clusterZ.add(start);
        clusterBlocked.add(blocked);

        double halfBlock = com.ycom.core.Config.LANE_BLOCK_DEPTH / 2.0;
        for (int i = 1; i < clusterZ.size(); i++) {
            boolean[] prev = clusterBlocked.get(i - 1);
            boolean[] cur = clusterBlocked.get(i);
            boolean hasSharedOpenLane = false;
            for (int l = 0; l < 3; l++) {
                if (!prev[l] && !cur[l]) {
                    hasSharedOpenLane = true;
                    break;
                }
            }
            if (!hasSharedOpenLane) {
                double netGap = (clusterZ.get(i) - halfBlock) - (clusterZ.get(i - 1) + halfBlock);
                if (netGap < MIN_Z_PER_LANE_STEP) {
                    issues.add("insufficient net clearance (" + String.format("%.2f", netGap)
                            + "m) between LANE_BLOCK rows at z=" + clusterZ.get(i - 1)
                            + " and z=" + clusterZ.get(i));
                }
            }
        }
        return issues;
    }

    private static List<String> checkReachability(Chunk chunk) {
        List<String> issues = new ArrayList<>();
        List<EntitySpec> hazards = new ArrayList<>();
        for (EntitySpec spec : chunk.entities) {
            if (isHazard(spec.type) && spec.lane >= -1 && spec.lane <= 1) {
                hazards.add(spec);
            }
        }
        if (hazards.isEmpty()) {
            return issues;
        }
        hazards.sort((a, b) -> Double.compare(a.relZ, b.relZ));

        List<Double> clusterZ = new ArrayList<>();
        List<boolean[]> clusterBlocked = new ArrayList<>();
        double start = hazards.get(0).relZ;
        boolean[] blocked = new boolean[3];
        for (EntitySpec h : hazards) {
            if (h.relZ - start > CLUSTER_TOLERANCE) {
                clusterZ.add(start);
                clusterBlocked.add(blocked);
                start = h.relZ;
                blocked = new boolean[3];
            }
            if (h.type == EntityType.LANE_BLOCK) {
                blocked[h.lane + 1] = true;
            }
        }
        clusterZ.add(start);
        clusterBlocked.add(blocked);

        for (int entryLane = -1; entryLane <= 1; entryLane++) {
            Set<Integer> reachable = new HashSet<>();
            reachable.add(entryLane);
            double prevZ = 0.0;
            for (int i = 0; i < clusterZ.size(); i++) {
                double z = clusterZ.get(i);
                int moves = (int) Math.floor(Math.max(0.0, z - prevZ) / MIN_Z_PER_LANE_STEP);
                reachable = expand(reachable, moves);
                boolean[] b = clusterBlocked.get(i);
                reachable.removeIf(lane -> b[lane + 1]);
                if (reachable.isEmpty()) {
                    issues.add("entry lane " + entryLane
                            + " cannot survive obstacle cluster at z=" + z);
                    break;
                }
                prevZ = z;
            }
        }
        return issues;
    }

    private static Set<Integer> expand(Set<Integer> lanes, int moves) {
        Set<Integer> out = new HashSet<>(lanes);
        for (int i = 0; i < moves; i++) {
            Set<Integer> next = new HashSet<>(out);
            for (int lane : out) {
                if (lane > -1) next.add(lane - 1);
                if (lane < 1) next.add(lane + 1);
            }
            if (next.size() == out.size()) break;
            out = next;
        }
        return out;
    }
}
