package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.entity.Player;
import com.ycom.resource.AssetManager;
import com.ycom.world.GameWorld;
import com.ycom.render.Camera;
import com.ycom.render.Projector;
import com.ycom.render.Projection;
import com.ycom.render.ObstacleRenderer;
import com.ycom.render.RenderFrame;
import com.ycom.render.RenderSnapshot;
import com.ycom.entity.GameObject;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import com.ycom.state.UIUtils;

/**
 * Draws a complete frame of the running game onto the JavaFX canvas.
 *
 * <p>Renders in painter order: sky/scene backdrop, track, world objects
 * sorted far-to-near through the {@link com.ycom.render.Projector}, the
 * player (with the account-selected skin, falling back to the classic
 * sprite sheets), particles, then the HUD overlay. Stateless between
 * frames apart from the projector and the chosen skin.
 */
public class RenderSystem {
    private final Canvas canvas;
    private final double cx;
    private final double horizonY;
    private final Projector projector;
    private final ObstacleRenderer obstacleRenderer;
    private com.ycom.render.HudRenderer hudRenderer;
    private com.ycom.theme.TrackTheme theme;
    private com.ycom.theme.ThemeDefinition def;
    private final Camera camera = new Camera(0.0, 0.0, 0.0);
    private final List<RenderSnapshot> objectBuffer = new ArrayList<>();
    private final com.ycom.render.RendererRegistry registry = new com.ycom.render.RendererRegistry();
    private final com.ycom.account.PlayerSkin skin;
    private WritableImage backgroundCache;
    private double transitionAlpha = 0.0;
    private String zoneBannerText = null;
    private double zoneBannerTimer = 0.0;
    private long lastRenderNanos = 0L;

    public RenderSystem(Canvas canvas) {
        this(canvas, com.ycom.account.PlayerSkin.CLASSIC);
    }

    public RenderSystem(Canvas canvas, com.ycom.account.PlayerSkin skin) {
        this(canvas, skin, com.ycom.theme.TrackTheme.CLASSIC_UKIYO_E);
    }

    public RenderSystem(Canvas canvas, com.ycom.account.PlayerSkin skin, com.ycom.theme.TrackTheme theme) {
        this.skin = skin == null ? com.ycom.account.PlayerSkin.CLASSIC : skin;
        this.theme = theme == null ? com.ycom.theme.TrackTheme.CLASSIC_UKIYO_E : theme;
        this.def = this.theme.definition();
        this.hudRenderer = new com.ycom.render.HudRenderer(def.hudAccent());
        this.canvas = canvas;
        this.cx = Config.LOGICAL_WIDTH / 2.0;
        this.horizonY = Config.LOGICAL_HEIGHT * 0.38;
        this.projector = new Projector(this.cx, this.horizonY);
        this.obstacleRenderer = new ObstacleRenderer(this.projector, this.horizonY);
        
        registry.register(GameObject.ObjectKind.PLAYER, (gc, obj, p, cam) -> drawPlayer(gc, obj, p));
        registry.register(GameObject.ObjectKind.COIN, (gc, obj, p, cam) -> drawCoin(gc, p));
        registry.register(GameObject.ObjectKind.MAGNET, (gc, obj, p, cam) -> {
            double phase = obj.animationTime() * 4.0;
            drawCoinFlipIcon(gc, p, AssetManager.magnetIcon(), Color.MEDIUMPURPLE, "M", phase);
        });
        registry.register(GameObject.ObjectKind.ENERGY_DRINK, (gc, obj, p, cam) -> {
            double phase = obj.animationTime() * 4.0;
            drawCoinFlipIcon(gc, p, AssetManager.spriteIcon(), Color.MEDIUMPURPLE, "S", phase);
        });
        registry.register(GameObject.ObjectKind.REVIVAL_CAPSULE, (gc, obj, p, cam) -> {
            double phase = obj.animationTime() * 6.0;
            drawBobbingIcon(gc, p, "revival", Color.CRIMSON, "+", phase);
        });
        registry.register(GameObject.ObjectKind.TREADMILL, (gc, obj, p, cam) -> {
            double phase = obj.animationTime() * 4.0;
            drawCoinFlipIcon(gc, p, AssetManager.treadmillIcon(), Color.DARKORANGE, "x2", phase);
        });
        registry.register(GameObject.ObjectKind.RANDOM_ITEM, (gc, obj, p, cam) -> {
            double phase = obj.animationTime() * 6.0;
            drawBobbingIcon(gc, p, "random", Color.DARKSLATEGRAY, "?", phase);
        });
        registry.register(GameObject.ObjectKind.OBSTACLE, (gc, obj, p, cam) -> {
            obstacleRenderer.render(gc, obj, p, cam);
            if (def.obstacleTint() != null) {
                gc.setFill(def.obstacleTint());
                gc.fillRect(p.x() - p.width() / 2.0, p.y() - p.height() / 2.0, p.width(), p.height());
            }
        });
    }

    /** Switches the active visual biome on the FX thread with a brief veil and zone banner. */
    public void transitionToTheme(com.ycom.theme.TrackTheme nextTheme, int zoneNumber) {
        if (nextTheme == null || nextTheme == this.theme) {
            return;
        }
        this.theme = nextTheme;
        this.def = nextTheme.definition();
        this.hudRenderer = new com.ycom.render.HudRenderer(this.def.hudAccent());
        this.backgroundCache = null;
        this.transitionAlpha = 0.65;
        this.zoneBannerText = "区域 " + zoneNumber + " · " + nextTheme.label();
        this.zoneBannerTimer = 2.6;
    }

    public void render(com.ycom.core.PhysicsSnapshot snap, com.ycom.system.ParticleSystem particles) {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        RenderFrame frame = snap.renderFrame();
        if (frame == null) return;
        long now = System.nanoTime();
        double renderDt = lastRenderNanos == 0L ? 0.0 : Math.min(0.1, (now - lastRenderNanos) / 1_000_000_000.0);
        lastRenderNanos = now;
        if (transitionAlpha > 0.0) {
            transitionAlpha = Math.max(0.0, transitionAlpha - renderDt * 1.0);
        }
        if (zoneBannerTimer > 0.0) {
            zoneBannerTimer = Math.max(0.0, zoneBannerTimer - renderDt);
        }
        double alpha = frame.alpha(now);
        RenderSnapshot playerSnapshot = frame.player(alpha);

        double camX = playerSnapshot.x();
        double camY = Config.CAMERA_Y + playerSnapshot.y();
        double camZ = playerSnapshot.z() + Config.CAMERA_OFFSET_Z;
        camera.x = camX;
        camera.y = camY;
        camera.z = camZ;

        drawBackground(gc);
        drawMidground(gc, camera);
        drawTrack(gc, camera);
        if (def.tunnelRibs()) {
            drawTunnelRibs(gc, camera);
        }
        if (theme == com.ycom.theme.TrackTheme.CYBER_HIGHWAY) {
            drawHighwayPylons(gc, camera);
        }
        if (def.drawScenery()) {
            drawScenery(gc, camera);
        }
        drawFog(gc);
        drawObjects(gc, frame, alpha, playerSnapshot, camera);
        drawGhost(gc, snap.ghost(), camera);
        particles.draw(gc, camX, camY, camZ, snap.particles());
        if (transitionAlpha > 0.001) {
            Color veil = def.hudAccent();
            gc.setFill(Color.color(veil.getRed(), veil.getGreen(), veil.getBlue(), transitionAlpha * 0.30));
            gc.fillRect(0.0, 0.0, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);
        }
        hudRenderer.draw(gc, snap, theme.label());
        if (zoneBannerTimer > 0.0 && zoneBannerText != null) {
            drawZoneBanner(gc);
        }
    }

    private void drawBackground(GraphicsContext gc) {
        if (backgroundCache == null) {
            backgroundCache = createBackgroundCache();
        }
        gc.drawImage(backgroundCache, 0.0, 0.0);
    }

    private WritableImage createBackgroundCache() {
        Canvas bgCanvas = new Canvas(Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);
        GraphicsContext gc = bgCanvas.getGraphicsContext2D();
        drawBackgroundLayer(gc);
        return bgCanvas.snapshot(null, null);
    }

    private void drawBackgroundLayer(GraphicsContext gc) {
        String background = def.backgroundAsset();
        if (background != null && com.ycom.resource.AssetManager.exists(background)) {
            com.ycom.resource.AssetManager.draw(gc, background, 0.0, 0.0, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);
        } else {
            // Missing optional asset: fall back to the theme sky gradient.
            gc.setFill(new LinearGradient(0.0, 0.0, 0.0, 1.0, true, CycleMethod.NO_CYCLE,
                    new Stop(0.0, def.skyTop()), new Stop(1.0, def.skyHorizon())));
            gc.fillRect(0.0, 0.0, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);
        }
    }

    /** Parallax silhouettes plus the themed ground plane, drawn every frame. */
    private void drawMidground(GraphicsContext gc, Camera cam) {
        double dx = -cam.x * 6.0;
        switch (def.silhouette()) {
            case PEAKS -> drawPeaks(gc, dx);
            case SKYLINE -> drawSkyline(gc, dx);
            case TUNNEL -> drawTunnelBack(gc, dx);
        }

        gc.setFill(def.ground());
        gc.fillRect(0.0, horizonY, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT - horizonY);

        gc.setLineWidth(8.0);
        gc.setStroke(UIUtils.BORDER);
        gc.strokeLine(0.0, horizonY, Config.LOGICAL_WIDTH, horizonY);
    }

    /** The classic ukiyo-e snow peaks (Neo-Brutalist style), now with parallax. */
    private void drawPeaks(GraphicsContext gc, double dx) {
        gc.setLineWidth(5.0);
        gc.setStroke(UIUtils.BORDER);

        gc.setFill(def.nearPeak());
        double[] xPoints = { -50 + dx, Config.LOGICAL_WIDTH * 0.25 + dx, Config.LOGICAL_WIDTH * 0.6 + dx };
        double[] yPoints = { horizonY, horizonY - 120, horizonY };
        gc.fillPolygon(xPoints, yPoints, 3);
        gc.strokePolygon(xPoints, yPoints, 3);

        double far = dx * 0.6;
        gc.setFill(def.farPeak());
        double[] xPoints2 = { Config.LOGICAL_WIDTH * 0.35 + far, Config.LOGICAL_WIDTH * 0.75 + far, Config.LOGICAL_WIDTH + 100 + far };
        double[] yPoints2 = { horizonY, horizonY - 180, horizonY };
        gc.fillPolygon(xPoints2, yPoints2, 3);
        gc.strokePolygon(xPoints2, yPoints2, 3);
    }

    /** Deterministic two-layer city skyline with sparse lit windows. */
    private void drawSkyline(GraphicsContext gc, double dx) {
        double w = 90.0;
        int count = (int) (Config.LOGICAL_WIDTH / w) + 3;

        gc.setFill(def.farPeak());
        for (int i = -1; i < count; i++) {
            double h = 40 + ((i * 53) % 71 + 71) % 71;
            gc.fillRect(i * w + dx * 0.5, horizonY - h - 40.0, w - 6.0, h + 40.0);
        }

        for (int i = -1; i < count; i++) {
            double h = 60 + ((i * 37) % 97 + 97) % 97;
            double x = i * w + dx;
            gc.setFill(def.nearPeak());
            gc.fillRect(x, horizonY - h, w - 10.0, h);
            gc.setFill(def.laneLine());
            for (int wy = 0; wy < 3; wy++) {
                if (26.0 + wy * 26.0 > h) break;
                for (int wx = 0; wx < 3; wx++) {
                    if (((i * 7 + wx * 3 + wy * 5) & 3) == 0) {
                        gc.fillRect(x + 12.0 + wx * 24.0, horizonY - h + 14.0 + wy * 26.0, 10.0, 12.0);
                    }
                }
            }
        }
    }

    /** Tunnel backdrop: solid ceiling mass with support pillars down to the horizon. */
    private void drawTunnelBack(GraphicsContext gc, double dx) {
        double ceilingBottom = horizonY - 150.0;
        gc.setFill(def.nearPeak());
        gc.fillRect(0.0, 0.0, Config.LOGICAL_WIDTH, ceilingBottom);

        gc.setFill(def.farPeak());
        double spacing = 170.0;
        for (double x = positiveMod(dx, spacing) - spacing; x < Config.LOGICAL_WIDTH + spacing; x += spacing) {
            gc.fillRect(x, ceilingBottom, 26.0, 150.0);
        }
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(5.0);
        gc.strokeLine(0.0, ceilingBottom, Config.LOGICAL_WIDTH, ceilingBottom);
    }

    private void drawObjects(GraphicsContext gc, RenderFrame frame, double alpha, RenderSnapshot player, Camera cam) {
        objectBuffer.clear();
        frame.writeObjects(objectBuffer, alpha);
        objectBuffer.removeIf(snapshot -> snapshot.z() < cam.z + 0.8);
        objectBuffer.add(player);
        objectBuffer.sort((a, b) -> Double.compare(b.z(), a.z()));

        for (RenderSnapshot obj : objectBuffer) {
            Projection p = projector.project(obj.x(), obj.y(), obj.z(), obj.width(), obj.height(), cam);
            if (p.scale() <= 0.0 || p.x() + p.width() < -200.0 || p.x() - p.width() > Config.LOGICAL_WIDTH + 200.0) {
                continue;
            }

            com.ycom.render.ObjectRenderer renderer = registry.getRenderer(obj.kind());
            if (renderer != null) {
                renderer.render(gc, obj, p, cam);
            }
        }
    }
    
    /** Translucent ghost runner overlay — pure rendering, never part of the world. */
    private void drawGhost(GraphicsContext gc, com.ycom.replay.GhostTrace.Sample ghost, Camera cam) {
        if (ghost == null || ghost.z() < cam.z + 0.8) {
            return;
        }
        Projection p = projector.project(ghost.x(), ghost.y(), ghost.z(), Config.PLAYER_WIDTH, ghost.height(), cam);
        if (p.scale() <= 0.0) {
            return;
        }
        String sheet = switch (ghost.pose()) {
            case BOOSTED_INVINCIBLE -> "boost";
            case JUMPING -> "jump";
            case SLIDING -> "slide";
            default -> "run";
        };
        int frame = currentFrame(ghost.animationTime(), AssetManager.frameCount(sheet), 12.0);
        gc.setGlobalAlpha(0.45);
        com.ycom.resource.AssetManager.drawSpriteFrame(gc, sheet, frame,
                p.x() - p.width() / 2.0, p.y() - p.height() / 2.0, p.width(), p.height());
        gc.setGlobalAlpha(1.0);
    }

    private void drawPlayer(GraphicsContext gc, RenderSnapshot player, Projection p) {
        if (player.reviveInvincible()) {
            gc.setFill(Color.rgb(255, 200, 50, 0.32));
            gc.fillOval(p.x() - p.width() * 0.95, p.y() - p.height() * 0.9, p.width() * 1.9, p.height() * 1.8);
        } else if (player.boosted()) {
            gc.setFill(Color.rgb(155, 89, 182, 0.25));
            gc.fillOval(p.x() - p.width() * 0.95, p.y() - p.height() * 0.9, p.width() * 1.9, p.height() * 1.8);
        }

        // 根据玩家状态选择精灵图
        String sheet = null;
        int frameCount = 1;
        switch (player.playerState()) {
            case BOOSTED_INVINCIBLE -> {
                sheet = "boost";
                frameCount = AssetManager.frameCount("boost");
            }
            case JUMPING -> {
                sheet = "jump";
                frameCount = AssetManager.frameCount("jump");
            }
            case SLIDING -> {
                sheet = "slide";
                frameCount = AssetManager.frameCount("slide");
            }
            default -> {
                // Purchased skins only restyle the plain running pose; the
                // jump/slide/boost sheets stay shared across all skins.
                if (skin != com.ycom.account.PlayerSkin.CLASSIC) {
                    int parity = currentFrame(player.animationTime(), 2, 8.0);
                    String frameKey = AssetManager.runnerFrame(skin.id(), parity + 1);
                    if (AssetManager.exists(frameKey)) {
                        com.ycom.resource.AssetManager.draw(gc, frameKey, p.x() - p.width() / 2.0, p.y() - p.height() / 2.0, p.width(), p.height());
                        return;
                    }
                }
                sheet = "run";
                frameCount = AssetManager.frameCount("run");
            }
        }

        if (sheet != null) {
            int frame = currentFrame(player.animationTime(), frameCount, 12.0);
            com.ycom.resource.AssetManager.drawSpriteFrame(gc, sheet, frame, p.x() - p.width() / 2.0, p.y() - p.height() / 2.0, p.width(), p.height());
            return;
        }

        com.ycom.resource.AssetManager.draw(gc, "player", p.x() - p.width() / 2.0, p.y() - p.height() / 2.0, p.width(), p.height());
    }

    private int currentFrame(double animationTime, int frameCount, double framesPerSecond) {
        if (frameCount <= 1) {
            return 0;
        }
        return (int) Math.floor(animationTime * framesPerSecond) % frameCount;
    }

    private void drawCoin(GraphicsContext gc, Projection p) {
        double size = Math.max(6.0, Math.min(p.width(), p.height()));
        com.ycom.resource.AssetManager.draw(gc, "coin", p.x() - size / 2.0, p.y() - size / 2.0, size, size);
    }

    private static final double POWERUP_ICON_SCALE = 1.3;

    private void drawCoinFlipIcon(GraphicsContext gc, Projection p, String icon, Color color, String label, double phase) {
        if (!com.ycom.resource.AssetManager.exists(icon)) {
            drawPickup(gc, p, color, label);
            return;
        }
        double widthScale = Math.max(0.1, Math.abs(Math.cos(phase)));
        double h = Math.max(12.0, p.height()) * POWERUP_ICON_SCALE;
        double w = Math.max(12.0, p.width()) * POWERUP_ICON_SCALE * widthScale;
        com.ycom.resource.AssetManager.draw(gc, icon, p.x() - w / 2.0, p.y() - h / 2.0, w, h);
    }

    private void drawBobbingIcon(GraphicsContext gc, Projection p, String icon, Color color, String label, double phase) {
        double w = Math.max(12.0, p.width()) * POWERUP_ICON_SCALE;
        double h = Math.max(12.0, p.height()) * POWERUP_ICON_SCALE;
        double yOffset = -h * 0.45 + Math.sin(phase) * h * 0.22;
        if (icon != null) {
            com.ycom.resource.AssetManager.draw(gc, icon, p.x() - w / 2.0, p.y() - h / 2.0 + yOffset, w, h);
            return;
        }
        gc.setFill(color);
        gc.fillOval(p.x() - w / 2.0, p.y() - h / 2.0 + yOffset, w, h);
        gc.setFill(Color.WHITE);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial", FontWeight.BOLD, Math.max(10.0, h * 0.48)));
        gc.fillText(label, p.x(), p.y() + h * 0.16 + yOffset);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawIconOrPickup(GraphicsContext gc, Projection p, String icon, Color color, String label) {
        if (icon != null) {
            double w = Math.max(12.0, p.width());
            double h = Math.max(12.0, p.height());
            com.ycom.resource.AssetManager.draw(gc, icon, p.x() - w / 2.0, p.y() - h / 2.0, w, h);
            return;
        }
        drawPickup(gc, p, color, label);
    }

    private void drawPickup(GraphicsContext gc, Projection p, Color color, String label) {
        double w = Math.max(12.0, p.width());
        double h = Math.max(12.0, p.height());
        gc.setFill(color);
        gc.fillOval(p.x() - w / 2.0, p.y() - h / 2.0, w, h);
        gc.setFill(Color.WHITE);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial", FontWeight.BOLD, Math.max(10.0, h * 0.48)));
        gc.fillText(label, p.x(), p.y() + h * 0.16);
        gc.setTextAlign(TextAlignment.LEFT);
    }
    
    
    
    private static final javafx.scene.effect.PerspectiveTransform PT = new javafx.scene.effect.PerspectiveTransform();

    private void drawPerspectiveImage(GraphicsContext gc, String img, 
                                      double ulx, double uly, 
                                      double urx, double ury, 
                                      double lrx, double lry, 
                                      double llx, double lly) {
        if (img == null || !com.ycom.resource.AssetManager.exists(img)) return;
        
        double minX = Math.min(Math.min(ulx, urx), Math.min(llx, lrx));
        double maxX = Math.max(Math.max(ulx, urx), Math.max(llx, lrx));
        double minY = Math.min(Math.min(uly, ury), Math.min(lly, lry));
        double maxY = Math.max(Math.max(uly, ury), Math.max(lly, lry));
        
        if (maxX < 0 || minX > Config.LOGICAL_WIDTH || maxY < 0 || minY > Config.LOGICAL_HEIGHT) {
            return;
        }
        
        // Near-plane hardware culling
        if (maxX - minX > 15000.0 || maxY - minY > 15000.0) {
            return;
        }

        PT.setUlx(ulx); PT.setUly(uly);
        PT.setUrx(urx); PT.setUry(ury);
        PT.setLrx(lrx); PT.setLry(lry);
        PT.setLlx(llx); PT.setLly(lly);
        
        gc.setEffect(PT);
        com.ycom.resource.TextureRegion r = com.ycom.resource.AssetManager.getRegion(img);
        if (r != null) {
            com.ycom.resource.AssetManager.draw(gc, img, 0, 0, r.sw(), r.sh());
        }
        gc.setEffect(null);
    }

    private void drawTrack(GraphicsContext gc, Camera cam) {
        String roadTex = "road_texture";
        if (!def.useRoadTexture() || !com.ycom.resource.AssetManager.exists(roadTex)) {
            drawProceduralTrack(gc, cam);
            return;
        }
        
        double roadHalfWidth = Config.LANE_WIDTH * 1.6;
        double segmentLength = 40.0; // Optimized: doubled length halves Shader calls and adds speed blur
        double zOffset = positiveMod(cam.z, segmentLength);
        
        // Draw back to front to avoid bleeding
        for (double z = 220.0 - zOffset; z > 1.0; z -= segmentLength) {
            double farZ = z;
            double nearZ = Math.max(1.0, z - segmentLength);
            
            double farScale = Config.FOCAL_LENGTH / farZ;
            double nearScale = Config.FOCAL_LENGTH / nearZ;
            
            double farY = horizonY - (-cam.y) * farScale;
            double nearY = horizonY - (-cam.y) * nearScale;
            
            double farShiftX = cx + (0.0 - cam.x) * farScale;
            double nearShiftX = cx + (0.0 - cam.x) * nearScale;
            
            double farHalf = roadHalfWidth * farScale;
            double nearHalf = roadHalfWidth * nearScale;
            
            drawPerspectiveImage(gc, roadTex,
                farShiftX - farHalf, farY,
                farShiftX + farHalf, farY,
                nearShiftX + nearHalf, nearY,
                nearShiftX - nearHalf, nearY
            );
        }
    }

    /** Textureless themed track: filled road surface, edge + lane lines, optional chevrons. */
    private void drawProceduralTrack(GraphicsContext gc, Camera cam) {
        double roadHalfWidth = Config.LANE_WIDTH * 1.6;
        double nearZ = 1.0;
        double farZ = 220.0;
        double nearScale = Config.FOCAL_LENGTH / nearZ;
        double farScale = Config.FOCAL_LENGTH / farZ;
        double nearY = horizonY - (-cam.y) * nearScale;
        double farY = horizonY - (-cam.y) * farScale;
        double nearCx = cx + (0.0 - cam.x) * nearScale;
        double farCx = cx + (0.0 - cam.x) * farScale;

        double[] xs = {
                nearCx - roadHalfWidth * nearScale, nearCx + roadHalfWidth * nearScale,
                farCx + roadHalfWidth * farScale, farCx - roadHalfWidth * farScale };
        double[] ys = { nearY, nearY, farY, farY };
        gc.setFill(def.trackSurface());
        gc.fillPolygon(xs, ys, 4);

        gc.setStroke(def.laneLine());
        gc.setLineWidth(6.0);
        drawGroundLine(gc, -roadHalfWidth, cam.x, cam.y);
        drawGroundLine(gc, roadHalfWidth, cam.x, cam.y);
        gc.setLineWidth(3.0);
        drawGroundLine(gc, -Config.LANE_WIDTH / 2.0, cam.x, cam.y);
        drawGroundLine(gc, Config.LANE_WIDTH / 2.0, cam.x, cam.y);

        if (def.laneChevrons()) {
            drawChevrons(gc, cam);
        }
    }

    /** Forward-pointing chevrons scrolling with the track — direction cues for SUBWAY. */
    private void drawChevrons(GraphicsContext gc, Camera cam) {
        double spacing = 30.0;
        double zOffset = positiveMod(cam.z, spacing);
        gc.setFill(def.laneLine());
        for (double dZ = 220.0 - zOffset; dZ > 3.0; dZ -= spacing) {
            double sBase = Config.FOCAL_LENGTH / dZ;
            double sTip = Config.FOCAL_LENGTH / (dZ + 2.5);
            double yBase = horizonY - (-cam.y) * sBase;
            double yTip = horizonY - (-cam.y) * sTip;
            for (int lane = -1; lane <= 1; lane++) {
                double laneX = lane * Config.LANE_WIDTH;
                double xBase = cx + (laneX - cam.x) * sBase;
                double xTip = cx + (laneX - cam.x) * sTip;
                double halfW = 1.1 * sBase;
                gc.fillPolygon(
                        new double[] { xBase - halfW, xBase + halfW, xTip },
                        new double[] { yBase, yBase, yTip }, 3);
            }
        }
    }

    /** Tunnel cross-section ribs: wall-ceiling-wall strokes marching toward the horizon. */
    private void drawTunnelRibs(GraphicsContext gc, Camera cam) {
        double spacing = 40.0;
        double wallX = Config.LANE_WIDTH * 2.6;
        double ribTop = 9.0;
        double zOffset = positiveMod(cam.z, spacing);
        gc.setStroke(def.farPeak());
        gc.setLineWidth(4.0);
        for (double dZ = 220.0 - zOffset; dZ > 2.0; dZ -= spacing) {
            double scale = Config.FOCAL_LENGTH / dZ;
            double groundY = horizonY - (0.0 - cam.y) * scale;
            double topY = horizonY - (ribTop - cam.y) * scale;
            double leftX = cx + (-wallX - cam.x) * scale;
            double rightX = cx + (wallX - cam.x) * scale;
            gc.strokeLine(leftX, groundY, leftX, topY);
            gc.strokeLine(leftX, topY, rightX, topY);
            gc.strokeLine(rightX, topY, rightX, groundY);
        }
    }

    /** Horizon fog band that fades the distance into the theme's fog color. */
    private void drawFog(GraphicsContext gc) {
        Color fog = def.fog();
        if (fog == null || def.fogStrength() <= 0.0) {
            return;
        }
        gc.setFill(new LinearGradient(0.0, horizonY - 60.0, 0.0, horizonY + 120.0, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.color(fog.getRed(), fog.getGreen(), fog.getBlue(), def.fogStrength())),
                new Stop(1.0, Color.color(fog.getRed(), fog.getGreen(), fog.getBlue(), 0.0))));
        gc.fillRect(0.0, horizonY - 60.0, Config.LOGICAL_WIDTH, 180.0);
    }

    private static final String[] SCENERY_KEYS = {
        "pagoda", "sakura", "bldg_torii", "bldg_castle", "bldg_lantern", 
        "bldg_shop", "bldg_bamboo", "bldg_pine", "bldg_kitsune", "bldg_bell"
    };

    private static final String[] SHRINE_SCENERY_KEYS = {
        "bldg_torii", "sakura", "pagoda", "bldg_lantern",
        "bldg_kitsune", "bldg_bell", "bldg_pine"
    };

    private void drawHighwayPylons(GraphicsContext gc, Camera cam) {
        double spacing = 45.0;
        double wallX = Config.LANE_WIDTH * 2.3;
        double top = 8.0;
        double zOffset = positiveMod(cam.z, spacing);
        gc.setStroke(def.laneLine());
        gc.setLineWidth(4.5);
        for (double dZ = 220.0 - zOffset; dZ > 2.0; dZ -= spacing) {
            double scale = Config.FOCAL_LENGTH / dZ;
            double groundY = horizonY - (0.0 - cam.y) * scale;
            double topY = horizonY - (top - cam.y) * scale;
            double leftX = cx + (-wallX - cam.x) * scale;
            double rightX = cx + (wallX - cam.x) * scale;
            double arm = 1.8 * scale;
            gc.strokeLine(leftX, groundY, leftX, topY);
            gc.strokeLine(leftX, topY, leftX + arm, topY);
            gc.strokeLine(rightX, groundY, rightX, topY);
            gc.strokeLine(rightX, topY, rightX - arm, topY);
        }
    }

    private void drawZoneBanner(GraphicsContext gc) {
        double alpha = zoneBannerTimer < 0.5 ? Math.max(0.0, zoneBannerTimer / 0.5) : 1.0;
        double w = 440.0;
        double h = 92.0;
        double x = (Config.LOGICAL_WIDTH - w) / 2.0;
        double y = 32.0;

        gc.save();
        gc.setGlobalAlpha(alpha);
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 6, y + 6, w, h);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(5.0);
        gc.strokeRect(x, y, w, h);

        gc.setFill(def.hudAccent());
        gc.fillRect(x, y, w, 34.0);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(3.0);
        gc.strokeRect(x, y, w, 34.0);

        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 18));
        gc.fillText("进入新区域", x + w / 2.0, y + 24.0);

        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 28));
        gc.fillText(zoneBannerText, x + w / 2.0, y + 73.0);
        gc.restore();
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawScenery(GraphicsContext gc, Camera cam) {
        double spacing = 50.0;
        double zOffset = positiveMod(cam.z, spacing);
        String[] keys = theme == com.ycom.theme.TrackTheme.SUNSET_SHRINE ? SHRINE_SCENERY_KEYS : SCENERY_KEYS;
        
        for (double dZ = 220.0 - zOffset; dZ > 1.0; dZ -= spacing) {
            double worldZ = cam.z + dZ;
            int absZ = (int) Math.round(worldZ / spacing);
            
            String keyLeft = keys[Math.abs(absZ * 7) % keys.length];
            String keyRight = keys[Math.abs(absZ * 11) % keys.length];
            
            String imgLeft = keyLeft;
            String imgRight = keyRight;
            
            // Keep sizes uniform for a neat row
            double wLeft = 45.0 + (Math.abs(absZ * 13) % 10);
            double hLeft = wLeft * 1.5; 
            
            double wRight = 45.0 + (Math.abs(absZ * 17) % 10);
            double hRight = wRight * 1.5;
            
            // Align perfectly with the road edge so they don't clip into the track
            double roadEdge = 35.0;
            double xLeft = -roadEdge - (wLeft / 2.0);
            double xRight = roadEdge + (wRight / 2.0);
            
            if (imgLeft != null) drawScenerySprite(gc, imgLeft, xLeft, worldZ, wLeft, hLeft, cam);
            if (imgRight != null) drawScenerySprite(gc, imgRight, xRight, worldZ, wRight, hRight, cam);
        }
    }

    private void drawScenerySprite(GraphicsContext gc, String img, double bX, double bZ, double bW, double bH, Camera cam) {
        if (bZ < cam.z + 1.0) return;
        Projection p = projector.project(bX, 0, bZ, bW, bH, cam);
        if (p.scale() <= 0.0) return;
        
        // Pin the bottom edge of the sprite exactly to the 3D ground level
        double groundY = horizonY - (-cam.y) * p.scale();
        com.ycom.resource.AssetManager.draw(gc, img, p.x() - p.width() / 2.0, groundY - p.height(), p.width(), p.height());
    }


    private void drawGroundLine(GraphicsContext gc, double lineX, double camX, double camY) {
        double nearZ = 1.0;
        double farZ = 220.0;
        double nearScale = Config.FOCAL_LENGTH / nearZ;
        double farScale = Config.FOCAL_LENGTH / farZ;
        double x1 = cx + (lineX - camX) * nearScale;
        double y1 = horizonY - (-camY) * nearScale;
        double x2 = cx + (lineX - camX) * farScale;
        double y2 = horizonY - (-camY) * farScale;
        gc.strokeLine(x1, y1, x2, y2);
    }


    private void drawCover(GraphicsContext gc, String image, double x, double y, double w, double h) {
        com.ycom.resource.TextureRegion r = com.ycom.resource.AssetManager.getRegion(image);
        if (r == null) return;
        double scale = Math.max(w / r.sw(), h / r.sh());
        double sw = w / scale;
        double sh = h / scale;
        double sx = (r.sw() - sw) / 2.0;
        double sy = (r.sh() - sh) / 2.0;
        gc.drawImage(com.ycom.resource.AssetManager.ATLAS, r.sx() + sx, r.sy() + sy, sw, sh, x, y, w, h);
    }

    private double positiveMod(double value, double mod) {
        double result = value % mod;
        return result < 0.0 ? result + mod : result;
    }
}
