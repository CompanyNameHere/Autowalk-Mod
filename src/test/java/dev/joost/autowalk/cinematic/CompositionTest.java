package dev.joost.autowalk.cinematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class CompositionTest {
    @Test
    void aimPutsTheSubjectWhereTheCompositionWantsIt() {
        Random rng = new Random(4);
        for (int i = 0; i < 400; i++) {
            V3 cam = new V3(rng.nextDouble() * 20 - 10, rng.nextDouble() * 6, rng.nextDouble() * 20 - 10);
            V3 subj = new V3(rng.nextDouble() * 60 - 30, rng.nextDouble() * 4, rng.nextDouble() * 60 - 30);
            if (cam.dist(subj) < 8) continue;
            double fov = 20 + rng.nextDouble() * 60, sx = (rng.nextDouble() - 0.5) * 1.2, sy = (rng.nextDouble() - 0.5) * 0.8;
            double[] a = Composition.aim(cam, subj, sx, sy, fov, 16.0 / 9.0);
            double[] s = Composition.project(cam, a[0], a[1], fov, 16.0 / 9.0, subj);
            assertTrue(s[2] > 0, "subject in front of the camera");
            assertEquals(sx, s[0], 0.02, "x for fov " + fov);
            assertEquals(sy, s[1], 0.02, "y for fov " + fov);
        }
    }

    @Test
    void screenDirectionsFollowMinecraftConventions() {
        // Facing +Z (yaw 0): a point to -X is on the right of the frame, a point above is above centre.
        V3 cam = V3.ZERO;
        assertTrue(Composition.project(cam, 0, 0, 70, 16.0 / 9.0, new V3(-3, 0, 10))[0] > 0.1, "-X is right of a camera facing +Z");
        assertTrue(Composition.project(cam, 0, 0, 70, 16.0 / 9.0, new V3(3, 0, 10))[0] < -0.1);
        assertTrue(Composition.project(cam, 0, 0, 70, 16.0 / 9.0, new V3(0, 3, 10))[1] > 0.1);
        assertTrue(Composition.project(cam, 0, 20, 70, 16.0 / 9.0, new V3(0, 0, 10))[1] > 0, "looking down puts a level point above centre");
    }
}
