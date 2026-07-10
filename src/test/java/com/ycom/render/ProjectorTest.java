package com.ycom.render;

import com.ycom.core.Config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectorTest {

    private static final double CX = 960.0;
    private static final double HORIZON_Y = 410.0;
    private static final double EPS = 1e-9;

    private final Projector projector = new Projector(CX, HORIZON_Y);
    private final Camera origin = new Camera(0, 0, 0);

    @Test
    void objectOnCameraAxisProjectsToScreenCenterline() {
        // Vertical center of the object (y + height/2) sits at camera height.
        Projection p = projector.project(0, -1, 10, 2, 2, origin);
        assertEquals(CX, p.x(), EPS);
        assertEquals(HORIZON_Y, p.y(), EPS);
    }

    @Test
    void scaleIsFocalLengthOverDistance() {
        Projection p = projector.project(1, 0, 20, 2, 2, origin);
        double expectedScale = Config.FOCAL_LENGTH / 20.0;
        assertEquals(expectedScale, p.scale(), EPS);
        assertEquals(2 * expectedScale, p.width(), EPS);
        assertEquals(2 * expectedScale, p.height(), EPS);
        assertEquals(CX + expectedScale, p.x(), EPS);
    }

    @Test
    void distanceIsClampedSoObjectsBehindCameraDoNotExplode() {
        Camera cam = new Camera(0, 0, 100);
        Projection atCamera = projector.project(0, 0, 100, 2, 2, cam);
        Projection behindCamera = projector.project(0, 0, 50, 2, 2, cam);
        double clampedScale = Config.FOCAL_LENGTH / 0.5;
        assertEquals(clampedScale, atCamera.scale(), EPS);
        assertEquals(clampedScale, behindCamera.scale(), EPS);
    }

    @Test
    void higherObjectsProjectAboveTheHorizon() {
        Projection high = projector.project(0, 5, 10, 2, 2, origin);
        Projection low = projector.project(0, 0, 10, 2, 2, origin);
        assertTrue(high.y() < low.y(), "larger world y must land higher on screen");
    }
}
