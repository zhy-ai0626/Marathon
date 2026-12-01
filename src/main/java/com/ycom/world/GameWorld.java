package com.ycom.world;

import java.util.ArrayList;
import java.util.List;
import com.ycom.entity.Coin;
import com.ycom.entity.EntityUpdateContext;
import com.ycom.entity.GameObject;
import com.ycom.entity.Player;
import com.ycom.render.RenderFrame;
import com.ycom.render.RenderSnapshot;
import com.ycom.system.ActionInput;
import com.ycom.core.Config;
import com.ycom.event.EventBus;

/**
 * The simulated 3D world of one run: the player plus all live objects.
 *
 * <p>Each {@link #update} tick merges newly spawned objects, updates the
 * player and every active object, applies magnet attraction to coins,
 * despawns objects left behind the player, and finally publishes an
 * immutable {@link RenderFrame} snapshot pair so the render thread can
 * interpolate positions without touching mutable entity state.
 * Objects spawned via {@link #addObject} become visible to gameplay on
 * the next update.
 */
public class GameWorld {
    private final Player player;
    private final List<GameObject> objects = new ArrayList<>();
    private final List<GameObject> newObjects = new ArrayList<>();
    private final boolean renderSnapshots;
    private volatile RenderFrame renderFrame;
    private EntityUpdateContext context;
    private java.util.Random gameplayRandom = new java.util.Random();

    public GameWorld() {
        this(true);
    }

    public GameWorld(boolean renderSnapshots) {
        this.renderSnapshots = renderSnapshots;
        player = new Player();
        renderFrame = RenderFrame.initial(RenderSnapshot.from(player));
    }

    /** Shared random stream for in-world gameplay rolls (e.g. random items). */
    public java.util.Random random() {
        return gameplayRandom;
    }

    /** Replaces the gameplay stream with a seeded one for deterministic runs. */
    public void setRandom(java.util.Random random) {
        if (random != null) {
            this.gameplayRandom = random;
        }
    }

    public void addObject(GameObject obj) {
        newObjects.add(obj);
    }

    public void update(double worldDt, double fixedDt, ActionInput input, EventBus eventBus) {
        context = new EntityUpdateContext(input, eventBus, player, fixedDt, this);
        objects.addAll(newObjects);
        newObjects.clear();

        player.update(worldDt, context);

        for (GameObject obj : objects) {
            if (obj.isActive()) {
                obj.update(worldDt, context);
                if (obj.getZ() < player.getZ() - Config.OBJECT_DESPAWN_BEHIND_DISTANCE) {
                    obj.deactivate();
                }

                if (obj.isActive() && obj instanceof Coin) {
                    Coin coin = (Coin) obj;
                    if (!coin.attracted && player.hasMagnet() && isInMagnetRange(coin)) {
                        coin.attracted = true;
                    }
                    if (coin.attracted) {
                        pullTowardPlayer(coin, worldDt);
                    }
                }
            }
        }
        objects.removeIf(obj -> !obj.isActive());
        if (renderSnapshots) {
            publishRenderFrame(fixedDt);
        }
    }

    private void publishRenderFrame(double fixedDt) {
        List<RenderSnapshot> currentObjects = new ArrayList<>(objects.size());
        for (GameObject obj : objects) {
            if (obj.isActive()) {
                currentObjects.add(RenderSnapshot.from(obj));
            }
        }
        RenderFrame previous = renderFrame;
        renderFrame = new RenderFrame(
                previous.currentPlayer(),
                RenderSnapshot.from(player),
                previous.currentObjects(),
                currentObjects,
                System.nanoTime(),
                Math.round(fixedDt * 1_000_000_000.0)
        );
    }

    private boolean isInMagnetRange(GameObject obj) {
        double dz = obj.getZ() - player.getZ();
        if (dz < -Config.MAGNET_RANGE_BEHIND_DISTANCE || dz > Config.MAGNET_RANGE_AHEAD_DISTANCE) {
            return false;
        }
        double dx = player.getX() - obj.getX();
        double dy = player.getY() + Config.MAGNET_TARGET_Y_OFFSET - obj.getY();
        double distSq = dx * dx + dy * dy + dz * dz;
        return distSq <= Config.MAGNET_ATTRACT_RADIUS * Config.MAGNET_ATTRACT_RADIUS;
    }

    private void pullTowardPlayer(GameObject obj, double worldDt) {
        double dx = player.getX() - obj.getX();
        double dy = player.getY() + Config.MAGNET_TARGET_Y_OFFSET - obj.getY();
        double dz = player.getZ() - obj.getZ();
        double dist = Math.max(0.001, Math.sqrt(dx * dx + dy * dy + dz * dz));
        double speed = Math.max(Config.MAGNET_PULL_MIN_SPEED, Config.BASE_SPEED * Config.MAGNET_PULL_SPEED_MULTIPLIER);
        obj.setX(obj.getX() + (dx / dist) * speed * worldDt);
        obj.setY(obj.getY() + (dy / dist) * speed * worldDt);
        obj.setZ(obj.getZ() + (dz / dist) * speed * worldDt);
    }

    public Player getPlayer() {
        return player;
    }

    public List<GameObject> getObjects() {
        return objects;
    }

    public RenderFrame renderFrame() {
        return renderFrame;
    }

    public EntityUpdateContext context() {
        return context;
    }
}
