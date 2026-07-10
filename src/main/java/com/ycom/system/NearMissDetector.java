package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.entity.GameObject;
import com.ycom.entity.Obstacle;
import com.ycom.entity.Player;
import com.ycom.event.EventBus;
import com.ycom.event.NearMissEvent;
import com.ycom.world.GameWorld;

import java.util.HashSet;
import java.util.Set;

/**
 * Publishes {@link NearMissEvent} when a jump/slide obstacle passes fully
 * behind the player in the player's own lane. Running the check after
 * collision resolution means a same-lane pass can only happen because the
 * player actually dodged (jumped over / slid under) — a hit would have fired
 * PlayerHitEvent instead. Each obstacle counts at most once.
 */
public class NearMissDetector {

    private final GameWorld world;
    private final EventBus eventBus;
    private final Set<Long> counted = new HashSet<>();
    private final Set<Long> seen = new HashSet<>();

    public NearMissDetector(GameWorld world, EventBus eventBus) {
        this.world = world;
        this.eventBus = eventBus;
    }

    public void update() {
        Player player = world.getPlayer();
        double playerBackZ = player.getZ() - player.getDepth() / 2.0;
        seen.clear();
        for (GameObject obj : world.getObjects()) {
            if (!(obj instanceof Obstacle obs) || !obj.isActive()) {
                continue;
            }
            Obstacle.AvoidMethod m = obs.avoidMethod();
            if (m != Obstacle.AvoidMethod.JUMP && m != Obstacle.AvoidMethod.SLIDE) {
                continue;
            }
            seen.add(obj.id);
            boolean sameLane = Math.abs(obs.getX() - player.getX()) < Config.LANE_WIDTH / 2.0;
            boolean passed = obs.getZ() + obs.getDepth() / 2.0 < playerBackZ;
            if (passed && sameLane && counted.add(obj.id)) {
                eventBus.publish(new NearMissEvent(obj.id, m.name()));
            }
        }
        counted.retainAll(seen);
    }
}
