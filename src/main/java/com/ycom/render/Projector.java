package com.ycom.render;

import com.ycom.core.Config;

/**
 * Perspective projection from 3D world space to 2D screen space.
 *
 * <p>Uses a simple pinhole model: screen scale is
 * {@code FOCAL_LENGTH / (z - camera.z)}, with the distance clamped to a
 * small positive minimum so objects at or behind the camera never produce
 * infinite or negative sizes. {@code cx} and {@code horizonY} anchor the
 * vanishing point on screen.
 */
public class Projector {
    private final double cx;
    private final double horizonY;

    public Projector(double cx, double horizonY) {
        this.cx = cx;
        this.horizonY = horizonY;
    }

    public Projection project(double x, double y, double z, double width, double height, Camera cam) {
        double distZ = Math.max(0.5, z - cam.z);
        double scale = Config.FOCAL_LENGTH / distZ;
        double screenX = cx + (x - cam.x) * scale;
        double screenY = horizonY - (y + height / 2.0 - cam.y) * scale;
        return new Projection(screenX, screenY, width * scale, height * scale, scale);
    }
}
