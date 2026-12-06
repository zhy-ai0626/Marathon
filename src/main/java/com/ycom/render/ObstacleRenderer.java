package com.ycom.render;

import com.ycom.entity.Obstacle;
import com.ycom.resource.AssetManager;
import com.ycom.theme.ObstacleKit;
import com.ycom.theme.ThemeDefinition;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;

public class ObstacleRenderer implements ObjectRenderer {
    private final Projector projector;
    private final double horizonY;
    private static final javafx.scene.effect.PerspectiveTransform PT = new javafx.scene.effect.PerspectiveTransform();

    private ObstacleKit kit = ObstacleKit.JAPANESE;
    private Color accent = Color.web("#FFD700");

    public ObstacleRenderer(Projector projector, double horizonY) {
        this.projector = projector;
        this.horizonY = horizonY;
    }

    /** Adopts the active map's obstacle language and accent colour. */
    public void setTheme(ThemeDefinition def) {
        if (def == null) {
            this.kit = ObstacleKit.JAPANESE;
            this.accent = Color.web("#FFD700");
            return;
        }
        this.kit = def.obstacleKit();
        this.accent = def.hudAccent();
    }

    public ObstacleKit kit() {
        return kit;
    }

    public void drawPerspectiveImage(GraphicsContext gc, String img, 
                                     double ulx, double uly, 
                                     double urx, double ury, 
                                     double lrx, double lry, 
                                     double llx, double lly) {
        if (img == null || !com.ycom.resource.AssetManager.exists(img)) return;
        
        double minX = Math.min(Math.min(ulx, urx), Math.min(llx, lrx));
        double maxX = Math.max(Math.max(ulx, urx), Math.max(llx, lrx));
        double minY = Math.min(Math.min(uly, ury), Math.min(lly, lry));
        double maxY = Math.max(Math.max(uly, ury), Math.max(lly, lry));
        
        if (maxX < 0 || minX > 1920.0 || maxY < 0 || minY > 1080.0) {
            return;
        }
        
        // Near-plane hardware culling: prevents 16384 texture allocation crashes
        if (maxX - minX > 15000.0 || maxY - minY > 15000.0) {
            return;
        }

        PT.setUlx(ulx); PT.setUly(uly);
        PT.setUrx(urx); PT.setUry(ury);
        PT.setLrx(lrx); PT.setLry(lry);
        PT.setLlx(llx); PT.setLly(lly);
        
        gc.setEffect(PT);
        com.ycom.resource.TextureRegion r = com.ycom.resource.AssetManager.getRegion(img);
            if (r != null) com.ycom.resource.AssetManager.draw(gc, img, 0, 0, r.sw(), r.sh());
        gc.setEffect(null);
    }

    @Override
    public void render(GraphicsContext gc, RenderSnapshot obstacle, Projection p, Camera cam) {
        if (obstacle.avoidMethod() == Obstacle.AvoidMethod.CONTAINER) {
            drawTrainObstacleBody(gc, obstacle, p, cam);
            return;
        } else if (obstacle.avoidMethod() == Obstacle.AvoidMethod.RAMP) {
            drawRamp(gc, obstacle, p, cam);
            return;
        }

        if (obstacle.variant() != null && obstacle.variant() != Obstacle.Variant.NONE) {
            drawSignature(gc, obstacle, p);
            return;
        }

        if (kit != ObstacleKit.JAPANESE && kit != ObstacleKit.URBAN && kit != ObstacleKit.TUNNEL) {
            drawThemedBlock(gc, obstacle, p);
            return;
        }

        String obstacleImage = switch (obstacle.avoidMethod()) {
            case CHANGE_LANE -> "obs_train";
            case SLIDE -> "obs_slide";
            case JUMP -> "obs_jump";
            default -> null;
        };

        if (obstacleImage != null) {
            double drawHeight = p.height();
            if (obstacle.avoidMethod() == Obstacle.AvoidMethod.SLIDE) {
                drawHeight = p.height() * 2.5;
            }
            double groundY = horizonY - (-cam.y) * p.scale();
            com.ycom.resource.AssetManager.draw(gc, obstacleImage, p.x() - p.width() / 2.0, groundY - drawHeight, p.width(), drawHeight);
        }
    }

    // ---------------------------------------------------------------- themed

    /** Procedural, map-specific hazards for the non-Japanese obstacle kits. */
    private void drawThemedBlock(GraphicsContext gc, RenderSnapshot obstacle, Projection p) {
        double w = Math.max(2.0, p.width());
        double h = Math.max(2.0, p.height());
        double left = p.x() - w / 2.0;
        double top = p.y() - h / 2.0;
        switch (kit) {
            case CHINESE -> drawChinese(gc, obstacle.avoidMethod(), left, top, w, h);
            case AMERICAN -> drawAmerican(gc, obstacle.avoidMethod(), left, top, w, h);
            case DESERT -> drawDesert(gc, obstacle.avoidMethod(), left, top, w, h);
            case SNOW -> drawSnow(gc, obstacle.avoidMethod(), left, top, w, h);
            case LAVA -> drawLava(gc, obstacle.avoidMethod(), left, top, w, h);
            default -> { }
        }
    }

    private void drawChinese(GraphicsContext gc, Obstacle.AvoidMethod method, double x, double y, double w, double h) {
        Color red = Color.web("#c62828");
        Color gold = Color.web("#ffd166");
        Color stone = Color.web("#8d8d8d");
        switch (method) {
            case JUMP -> {
                gc.setFill(red);
                gc.fillRect(x, y + h * 0.55, w, h * 0.45);
                gc.setFill(gold);
                gc.fillRect(x - w * 0.06, y + h * 0.48, w * 1.12, h * 0.12);
                for (int i = 0; i < 3; i++) {
                    double cx = x + w * (0.2 + i * 0.3);
                    gc.setFill(Color.web("#e53935"));
                    gc.fillOval(cx - w * 0.09, y + h * 0.66, w * 0.18, h * 0.2);
                    gc.setFill(gold);
                    gc.fillRect(cx - w * 0.03, y + h * 0.62, w * 0.06, h * 0.05);
                }
            }
            case SLIDE -> {
                gc.setFill(red);
                gc.fillRect(x, y, w * 0.14, h);
                gc.fillRect(x + w * 0.86, y, w * 0.14, h);
                gc.setFill(gold);
                gc.fillRect(x - w * 0.05, y, w * 1.1, h * 0.22);
                gc.setFill(red);
                gc.fillRect(x + w * 0.18, y + h * 0.22, w * 0.64, h * 0.1);
            }
            case CHANGE_LANE -> {
                // 石灯笼: plinth -> pedestal -> glowing light box -> flared roof -> finial.
                gc.setFill(stone);
                gc.fillRect(x + w * 0.16, y + h * 0.86, w * 0.68, h * 0.14);
                gc.fillRect(x + w * 0.36, y + h * 0.68, w * 0.28, h * 0.18);
                gc.fillRect(x + w * 0.24, y + h * 0.42, w * 0.52, h * 0.26);
                gc.fillPolygon(new double[] { x + w * 0.08, x + w * 0.3, x + w * 0.7, x + w * 0.92 },
                        new double[] { y + h * 0.44, y + h * 0.22, y + h * 0.22, y + h * 0.44 }, 4);
                gc.setFill(gold);
                gc.fillRect(x + w * 0.32, y + h * 0.48, w * 0.36, h * 0.16);
                gc.setFill(Color.web("#6f6f6f"));
                gc.fillRect(x + w * 0.36, y + h * 0.44, w * 0.6, h * 0.03);
                gc.fillOval(x + w * 0.44, y + h * 0.12, w * 0.12, h * 0.1);
                gc.setFill(red);
                gc.fillRect(x + w * 0.46, y + h * 0.06, w * 0.08, h * 0.07);
            }
            default -> { }
        }
    }

    private void drawAmerican(GraphicsContext gc, Obstacle.AvoidMethod method, double x, double y, double w, double h) {
        Color steel = Color.web("#2f4a63");
        Color panel = Color.web("#e8e2d4");
        Color orange = Color.web("#ff7a1a");
        switch (method) {
            case JUMP -> {
                gc.setFill(steel);
                gc.fillRect(x, y + h * 0.35, w, h * 0.65);
                gc.setFill(Color.web("#8fb3cc"));
                gc.fillRect(x + w * 0.08, y + h * 0.18, w * 0.84, h * 0.22);
                gc.setFill(Color.BLACK);
                gc.fillOval(x + w * 0.08, y + h * 0.78, w * 0.24, h * 0.22);
                gc.fillOval(x + w * 0.68, y + h * 0.78, w * 0.24, h * 0.22);
            }
            case SLIDE -> {
                gc.setFill(Color.web("#5a4632"));
                gc.fillRect(x + w * 0.06, y + h * 0.3, w * 0.08, h * 0.7);
                gc.fillRect(x + w * 0.86, y + h * 0.3, w * 0.08, h * 0.7);
                gc.setFill(panel);
                gc.fillRect(x, y, w, h * 0.34);
                gc.setFill(orange);
                gc.fillRect(x, y, w, h * 0.07);
                gc.fillRect(x, y + h * 0.27, w, h * 0.07);
            }
            case CHANGE_LANE -> {
                gc.setFill(orange);
                gc.fillRect(x, y + h * 0.35, w, h * 0.4);
                gc.setFill(Color.WHITE);
                for (int i = 0; i < 4; i++) {
                    double sx = x + w * (0.08 + i * 0.23);
                    gc.fillPolygon(new double[] { sx, sx + w * 0.09, sx + w * 0.09, sx },
                            new double[] { y + h * 0.75, y + h * 0.35, y + h * 0.42, y + h * 0.82 }, 4);
                }
                gc.setFill(Color.web("#3b3b3b"));
                gc.fillRect(x + w * 0.12, y + h * 0.75, w * 0.08, h * 0.25);
                gc.fillRect(x + w * 0.8, y + h * 0.75, w * 0.08, h * 0.25);
            }
            default -> { }
        }
    }

    private void drawDesert(GraphicsContext gc, Obstacle.AvoidMethod method, double x, double y, double w, double h) {
        Color sand = Color.web("#c9a227");
        Color shade = Color.web("#9c7a1a");
        switch (method) {
            case JUMP -> {
                gc.setFill(sand);
                gc.fillRect(x + w * 0.1, y + h * 0.3, w * 0.8, h * 0.7);
                gc.setFill(shade);
                gc.fillRect(x + w * 0.1, y + h * 0.3, w * 0.8, h * 0.1);
                gc.fillRect(x + w * 0.1, y + h * 0.55, w * 0.8, h * 0.06);
            }
            case SLIDE -> {
                gc.setFill(sand);
                gc.fillRect(x, y + h * 0.2, w * 0.16, h * 0.8);
                gc.fillRect(x + w * 0.84, y + h * 0.2, w * 0.16, h * 0.8);
                gc.fillRect(x - w * 0.04, y, w * 1.08, h * 0.26);
                gc.setFill(shade);
                gc.fillRect(x - w * 0.04, y + h * 0.2, w * 1.08, h * 0.06);
            }
            case CHANGE_LANE -> {
                // Wind-carved sandstone outcrop: flat base so it sits on the road.
                gc.setFill(shade);
                gc.fillPolygon(new double[] { x + w * 0.02, x + w * 0.14, x + w * 0.38, x + w * 0.56,
                        x + w * 0.78, x + w * 0.98, x + w * 0.98, x + w * 0.02 },
                        new double[] { y + h, y + h * 0.46, y + h * 0.2, y + h * 0.42,
                                y + h * 0.24, y + h * 0.52, y + h, y + h }, 8);
                gc.setFill(sand);
                gc.fillPolygon(new double[] { x + w * 0.02, x + w * 0.14, x + w * 0.38, x + w * 0.56,
                        x + w * 0.7, x + w * 0.7, x + w * 0.02 },
                        new double[] { y + h, y + h * 0.46, y + h * 0.2, y + h * 0.42,
                                y + h * 0.34, y + h, y + h }, 7);
            }
            default -> { }
        }
    }

    private void drawSnow(GraphicsContext gc, Obstacle.AvoidMethod method, double x, double y, double w, double h) {
        Color ice = Color.web("#bfe6f5");
        Color deep = Color.web("#5c8fa8");
        switch (method) {
            case JUMP -> {
                gc.setFill(Color.WHITE);
                gc.fillOval(x - w * 0.06, y + h * 0.32, w * 1.12, h * 0.72);
                gc.setFill(ice);
                gc.fillOval(x + w * 0.1, y + h * 0.6, w * 0.8, h * 0.4);
            }
            case SLIDE -> {
                gc.setFill(ice);
                gc.fillRect(x - w * 0.04, y, w * 1.08, h * 0.26);
                gc.setFill(Color.WHITE);
                for (int i = 0; i < 5; i++) {
                    double sx = x + w * (0.08 + i * 0.2);
                    gc.fillPolygon(new double[] { sx, sx + w * 0.08, sx + w * 0.16 },
                            new double[] { y + h * 0.24, y + h * 0.56, y + h * 0.24 }, 3);
                }
            }
            case CHANGE_LANE -> {
                // Jagged ice shard: uneven crest so it never reads as a plain box.
                gc.setFill(ice);
                gc.fillPolygon(new double[] { x + w * 0.02, x + w * 0.16, x + w * 0.34, x + w * 0.52,
                        x + w * 0.72, x + w * 0.9, x + w * 0.98, x + w * 0.98, x + w * 0.02 },
                        new double[] { y + h, y + h * 0.18, y + h * 0.34, y + h * 0.06,
                                y + h * 0.26, y + h * 0.1, y + h * 0.36, y + h, y + h }, 9);
                gc.setFill(Color.WHITE);
                gc.fillPolygon(new double[] { x + w * 0.18, x + w * 0.34, x + w * 0.34, x + w * 0.22 },
                        new double[] { y + h * 0.26, y + h * 0.36, y + h * 0.52, y + h * 0.42 }, 4);
                gc.setStroke(deep);
                gc.setLineWidth(Math.max(1.0, w * 0.04));
                gc.strokeLine(x + w * 0.3, y + h * 0.4, x + w * 0.5, y + h * 0.8);
                gc.strokeLine(x + w * 0.7, y + h * 0.34, x + w * 0.62, y + h * 0.66);
            }
            default -> { }
        }
    }

    private void drawLava(GraphicsContext gc, Obstacle.AvoidMethod method, double x, double y, double w, double h) {
        Color rock = Color.web("#3b2420");
        Color glow = Color.web("#ff7a2f");
        switch (method) {
            case JUMP -> {
                gc.setFill(rock);
                gc.fillRect(x + w * 0.06, y + h * 0.28, w * 0.88, h * 0.72);
                gc.setFill(glow);
                gc.fillRect(x + w * 0.06, y + h * 0.28, w * 0.88, h * 0.07);
            }
            case SLIDE -> {
                gc.setFill(rock);
                gc.fillRect(x - w * 0.04, y, w * 1.08, h * 0.3);
                gc.setFill(glow);
                gc.fillRect(x - w * 0.04, y + h * 0.26, w * 1.08, h * 0.05);
            }
            case CHANGE_LANE -> {
                // Jagged basalt block with a glowing fissure, flat on the road.
                gc.setFill(rock);
                gc.fillPolygon(new double[] { x + w * 0.02, x + w * 0.16, x + w * 0.4, x + w * 0.58,
                        x + w * 0.8, x + w * 0.98, x + w * 0.98, x + w * 0.02 },
                        new double[] { y + h, y + h * 0.44, y + h * 0.16, y + h * 0.38,
                                y + h * 0.22, y + h * 0.5, y + h, y + h }, 8);
                gc.setStroke(glow);
                gc.setLineWidth(Math.max(1.0, w * 0.05));
                gc.strokeLine(x + w * 0.3, y + h * 0.92, x + w * 0.48, y + h * 0.5);
                gc.strokeLine(x + w * 0.48, y + h * 0.5, x + w * 0.72, y + h * 0.62);
            }
            default -> { }
        }
    }

    /** Signature hazards: swinging lanterns, rolling drums, rising obelisks, falling icicles. */
    private void drawSignature(GraphicsContext gc, RenderSnapshot obstacle, Projection p) {
        double w = Math.max(2.0, p.width());
        double h = Math.max(2.0, p.height());
        double left = p.x() - w / 2.0;
        double top = p.y() - h / 2.0;
        switch (obstacle.variant()) {
            case SWINGING -> {
                gc.setStroke(Color.web("#8d6e63"));
                gc.setLineWidth(Math.max(1.0, h * 0.03));
                gc.strokeLine(left - w * 0.3, top + h * 0.06, left + w * 1.3, top + h * 0.06);
                for (int i = 0; i < 3; i++) {
                    double cx = left + w * (0.15 + i * 0.35);
                    gc.setFill(Color.web("#e53935"));
                    gc.fillOval(cx - w * 0.12, top + h * 0.12, w * 0.24, h * 0.3);
                    gc.setFill(Color.web("#ffd166"));
                    gc.fillRect(cx - w * 0.05, top + h * 0.08, w * 0.1, h * 0.05);
                }
            }
            case ROLLING -> {
                gc.setFill(Color.web("#c25a1c"));
                gc.fillOval(left, top, w, h);
                gc.setFill(Color.web("#7a3410"));
                gc.fillRect(left + w * 0.12, top, w * 0.1, h);
                gc.fillRect(left + w * 0.62, top, w * 0.1, h);
                gc.setStroke(Color.web("#f2b06a"));
                gc.setLineWidth(Math.max(1.0, w * 0.05));
                gc.strokeOval(left, top, w, h);
            }
            case RISING -> {
                // Sandstone stele: wide plinth at the base tapering to a pyramidion,
                // so the silhouette reads as "rising out of the ground".
                double capTop = top + h * 0.12;
                gc.setFill(Color.web("#a8842a"));
                gc.fillPolygon(new double[] { left + w * 0.62, left + w * 0.76, left + w * 0.62 },
                        new double[] { capTop, top + h, top + h }, 3);
                gc.setFill(Color.web("#d9b44a"));
                gc.fillPolygon(new double[] { left + w * 0.38, left + w * 0.62, left + w * 0.76, left + w * 0.24 },
                        new double[] { capTop, capTop, top + h, top + h }, 4);
                gc.fillPolygon(new double[] { left + w * 0.34, left + w * 0.5, left + w * 0.66 },
                        new double[] { capTop, top, capTop }, 3);
                gc.setFill(Color.web("#a8842a"));
                gc.fillRect(left + w * 0.28, top + h * 0.58, w * 0.46, h * 0.055);
                gc.fillRect(left + w * 0.26, top + h * 0.76, w * 0.5, h * 0.055);
            }
            case FALLING -> {
                gc.setFill(Color.web("#bfe6f5"));
                gc.fillPolygon(new double[] { left + w * 0.5, left + w * 0.82, left + w * 0.18 },
                        new double[] { top + h, top, top }, 3);
                gc.setFill(Color.WHITE);
                gc.fillPolygon(new double[] { left + w * 0.5, left + w * 0.66, left + w * 0.44 },
                        new double[] { top + h * 0.92, top + h * 0.3, top + h * 0.3 }, 3);
            }
            default -> { }
        }
    }

    private void drawTrainObstacleBody(GraphicsContext gc, RenderSnapshot obstacle, Projection dummyFront, Camera cam) {
        double fZ = obstacle.z() - obstacle.depth() / 2.0;
        double bZ = obstacle.z() + obstacle.depth() / 2.0;
        
        Projection front = projector.project(obstacle.x(), obstacle.y(), fZ, obstacle.width() * 0.95, obstacle.height() * 0.95, cam);
        Projection back = projector.project(obstacle.x(), obstacle.y() + 0.12, bZ, obstacle.width() * 0.95, obstacle.height() * 0.95, cam);

        double frontLeft = front.x() - front.width() * 0.45;
        double frontRight = front.x() + front.width() * 0.45;
        double frontTop = front.y() - front.height() * 0.48;
        double frontBottom = front.y() + front.height() * 0.32;

        double backLeft = back.x() - back.width() * 0.45;
        double backRight = back.x() + back.width() * 0.45;
        double backTop = back.y() - back.height() * 0.48;
        double backBottom = back.y() + back.height() * 0.32;

        String topImg, sideImg, frontImg;
        boolean isFar = (obstacle.z() - cam.z) > 80.0;
        if (obstacle.avoidMethod() == Obstacle.AvoidMethod.CONTAINER) {
            topImg = isFar ? null : AssetManager.containerTop();
            sideImg = isFar ? null : AssetManager.containerSide();
            frontImg = AssetManager.containerFront();
        } else {
            topImg = isFar ? null : AssetManager.obstacleTrainSideIcon();
            sideImg = isFar ? null : AssetManager.obstacleTrainSideIcon();
            frontImg = AssetManager.obstacleTrainIcon();
        }

        if (frontTop > backTop) {
            double[] xPoints = {frontLeft, backLeft, backRight, frontRight};
            double[] yPoints = {frontTop, backTop, backTop, frontTop};
            if (topImg != null) {
                drawPerspectiveImage(gc, topImg, backLeft, backTop, backRight, backTop, frontRight, frontTop, frontLeft, frontTop);
            } else {
                gc.setFill(Color.rgb(23, 104, 160));
                gc.fillPolygon(xPoints, yPoints, 4);
            }
        }

        if (frontLeft > backLeft) {
            double[] xPoints = {frontLeft, backLeft, backLeft, frontLeft};
            double[] yPoints = {frontTop, backTop, backBottom, frontBottom};
            if (sideImg != null) {
                drawPerspectiveImage(gc, sideImg, backLeft, backTop, frontLeft, frontTop, frontLeft, frontBottom, backLeft, backBottom);
            } else {
                gc.setFill(Color.rgb(31, 136, 198));
                gc.fillPolygon(xPoints, yPoints, 4);
            }
        }

        if (frontRight < backRight) {
            double[] xPoints = {frontRight, backRight, backRight, frontRight};
            double[] yPoints = {frontTop, backTop, backBottom, frontBottom};
            if (sideImg != null) {
                drawPerspectiveImage(gc, sideImg, frontRight, frontTop, backRight, backTop, backRight, backBottom, frontRight, frontBottom);
            } else {
                gc.setFill(Color.rgb(18, 92, 142));
                gc.fillPolygon(xPoints, yPoints, 4);
            }
        }

        if (frontBottom < backBottom) {
            gc.setFill(Color.rgb(18, 74, 117));
            gc.fillPolygon(
                    new double[] {frontLeft, backLeft, backRight, frontRight},
                    new double[] {frontBottom, backBottom, backBottom, frontBottom},
                    4
            );
        }

        double[] frontX = {frontLeft, frontRight, frontRight, frontLeft};
        double[] frontY = {frontTop, frontTop, frontBottom, frontBottom};
        if (frontImg != null) {
            com.ycom.resource.AssetManager.draw(gc, frontImg, frontLeft, frontTop, frontRight - frontLeft, frontBottom - frontTop);
        } else {
            gc.setFill(Color.rgb(31, 136, 198));
            gc.fillRect(frontLeft, frontTop, frontRight - frontLeft, frontBottom - frontTop);
        }
    }

    private void drawRamp(GraphicsContext gc, RenderSnapshot obstacle, Projection front, Camera cam) {
        double fZ = obstacle.z() - obstacle.depth() / 2.0;
        double bZ = obstacle.z() + obstacle.depth() / 2.0;
        
        Projection pFrontBottomLeft = projector.project(obstacle.x() - obstacle.width() / 2.0, obstacle.y(), fZ, 0, 0, cam);
        Projection pFrontBottomRight = projector.project(obstacle.x() + obstacle.width() / 2.0, obstacle.y(), fZ, 0, 0, cam);
        
        Projection pBackTopLeft = projector.project(obstacle.x() - obstacle.width() / 2.0, obstacle.y() + obstacle.height(), bZ, 0, 0, cam);
        Projection pBackTopRight = projector.project(obstacle.x() + obstacle.width() / 2.0, obstacle.y() + obstacle.height(), bZ, 0, 0, cam);
        
        Projection pBackBottomLeft = projector.project(obstacle.x() - obstacle.width() / 2.0, obstacle.y(), bZ, 0, 0, cam);
        Projection pBackBottomRight = projector.project(obstacle.x() + obstacle.width() / 2.0, obstacle.y(), bZ, 0, 0, cam);
        
        boolean isFar = (obstacle.z() - cam.z) > 80.0;
        String rampTex = isFar ? null : "obs_ramp_tex";

        double[] slopeX = {pBackTopLeft.x(), pBackTopRight.x(), pFrontBottomRight.x(), pFrontBottomLeft.x()};
        double[] slopeY = {pBackTopLeft.y(), pBackTopRight.y(), pFrontBottomRight.y(), pFrontBottomLeft.y()};
        if (rampTex != null) {
            drawPerspectiveImage(gc, rampTex, 
                pBackTopLeft.x(), pBackTopLeft.y(), 
                pBackTopRight.x(), pBackTopRight.y(), 
                pFrontBottomRight.x(), pFrontBottomRight.y(), 
                pFrontBottomLeft.x(), pFrontBottomLeft.y());
        } else {
            gc.setFill(Color.rgb(150, 150, 150));
            gc.fillPolygon(slopeX, slopeY, 4);
        }

        if (pFrontBottomLeft.x() > pBackBottomLeft.x()) {
            double[] leftX = {pBackTopLeft.x(), pFrontBottomLeft.x(), pBackBottomLeft.x()};
            double[] leftY = {pBackTopLeft.y(), pFrontBottomLeft.y(), pBackBottomLeft.y()};
            if (rampTex != null) {
                gc.save();
                gc.beginPath();
                gc.moveTo(pBackTopLeft.x(), pBackTopLeft.y());
                gc.lineTo(pFrontBottomLeft.x(), pFrontBottomLeft.y());
                gc.lineTo(pBackBottomLeft.x(), pBackBottomLeft.y());
                gc.closePath();
                gc.clip();
                
                Projection pFrontTopLeft = projector.project(obstacle.x() - obstacle.width() / 2.0, obstacle.y() + obstacle.height(), fZ, 0, 0, cam);
                drawPerspectiveImage(gc, rampTex,
                    pBackTopLeft.x(), pBackTopLeft.y(),
                    pFrontTopLeft.x(), pFrontTopLeft.y(),
                    pFrontBottomLeft.x(), pFrontBottomLeft.y(),
                    pBackBottomLeft.x(), pBackBottomLeft.y()
                );
                gc.restore();
            } else {
                gc.setFill(Color.rgb(100, 100, 100));
                gc.fillPolygon(leftX, leftY, 3);
            }
        }
        
        if (pFrontBottomRight.x() < pBackBottomRight.x()) {
            double[] rightX = {pBackTopRight.x(), pFrontBottomRight.x(), pBackBottomRight.x()};
            double[] rightY = {pBackTopRight.y(), pFrontBottomRight.y(), pBackBottomRight.y()};
            if (rampTex != null) {
                gc.save();
                gc.beginPath();
                gc.moveTo(pBackTopRight.x(), pBackTopRight.y());
                gc.lineTo(pFrontBottomRight.x(), pFrontBottomRight.y());
                gc.lineTo(pBackBottomRight.x(), pBackBottomRight.y());
                gc.closePath();
                gc.clip();
                
                Projection pFrontTopRight = projector.project(obstacle.x() + obstacle.width() / 2.0, obstacle.y() + obstacle.height(), fZ, 0, 0, cam);
                drawPerspectiveImage(gc, rampTex,
                    pFrontTopRight.x(), pFrontTopRight.y(),
                    pBackTopRight.x(), pBackTopRight.y(),
                    pBackBottomRight.x(), pBackBottomRight.y(),
                    pFrontBottomRight.x(), pFrontBottomRight.y()
                );
                gc.restore();
            } else {
                gc.setFill(Color.rgb(100, 100, 100));
                gc.fillPolygon(rightX, rightY, 3);
            }
        }
    }
}
