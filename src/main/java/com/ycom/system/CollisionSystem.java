package com.ycom.system;

import com.ycom.entity.CollisionEvent;
import com.ycom.world.GameWorld;
import com.ycom.entity.Player;
import com.ycom.entity.GameObject;
import com.ycom.event.EventBus;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Detects player-versus-object collisions each tick.
 *
 * <p>Tests the player's AABB against every active object in the
 * {@link GameWorld} and, on overlap, notifies both parties via their
 * {@code onCollision} callbacks (pickups collect themselves, obstacles
 * report a hit). Consequences such as game over are raised as events by
 * the entities, not decided here.
 */
public class CollisionSystem {
    private static final List<GameObject.ObjectKind> TRACKED_PICKUPS = List.of(
            GameObject.ObjectKind.MAGNET,
            GameObject.ObjectKind.ENERGY_DRINK,
            GameObject.ObjectKind.TREADMILL,
            GameObject.ObjectKind.REVIVAL_CAPSULE,
            GameObject.ObjectKind.RANDOM_ITEM
    );

    private final GameWorld world;
    private final EventBus eventBus;
    private final EnumMap<GameObject.ObjectKind, Integer> pickupCounts = new EnumMap<>(GameObject.ObjectKind.class);

    public CollisionSystem(GameWorld world, EventBus eventBus) {
        this.world = world;
        this.eventBus = eventBus;
        for (GameObject.ObjectKind kind : TRACKED_PICKUPS) {
            pickupCounts.put(kind, 0);
        }
    }

    public void update() {
        Player player = world.getPlayer();
        List<GameObject> objects = world.getObjects();

        for (GameObject obj : objects) {
            if (!obj.isActive()) {
                continue;
            }

            if (player.collidesWith(obj)) {
                boolean wasActive = obj.isActive();
                obj.onCollision(new CollisionEvent(obj, player), world.context());
                player.onCollision(new CollisionEvent(player, obj), world.context());
                if (wasActive && !obj.isActive() && pickupCounts.containsKey(obj.kind())) {
                    pickupCounts.merge(obj.kind(), 1, Integer::sum);
                }
            }
        }
    }

    public Map<String, Integer> pickupCounts() {
        Map<String, Integer> copy = new LinkedHashMap<>();
        for (GameObject.ObjectKind kind : TRACKED_PICKUPS) {
            copy.put(kind.name(), pickupCounts.getOrDefault(kind, 0));
        }
        return Collections.unmodifiableMap(copy);
    }
}
