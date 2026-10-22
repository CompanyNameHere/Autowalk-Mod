package dev.joost.autowalk.cinematic;

/**
 * Framing maths: where a world point lands on screen, and how to aim a camera so a subject lands where the composition
 * wants it (a rule-of-thirds line, dead centre, low in the frame for negative space...). Screen coordinates are
 * normalised: x and y in [-1, 1], x to the right, y up, (0,0) the centre of the frame.
 */
public final class Composition {
    private Composition() {}

    /** The classic thirds line, as a fraction of the half-width/half-height from the centre. */
    public static final double THIRD = 1.0 / 3.0;

    /** Camera forward vector for Minecraft yaw/pitch degrees (positive pitch looks down). */
    public static V3 forward(double yaw, double pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        return new V3(-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p));
    }

    /** Camera right vector (horizontal). */
    public static V3 right(double yaw) {
        return V3.right(yaw);
    }

    private static V3 cross(V3 a, V3 b) {
        return new V3(a.y() * b.z() - a.z() * b.y(), a.z() * b.x() - a.x() * b.z(), a.x() * b.y() - a.y() * b.x());
    }

    /**
     * Where {@code p} appears for a camera at {@code cam} looking along yaw/pitch with vertical field of view {@code fov}.
     * Returns {x, y, depth}; depth &lt;= 0 means the point is behind the camera.
     */
    public static double[] project(V3 cam, double yaw, double pitch, double fov, double aspect, V3 p) {
        V3 f = forward(yaw, pitch), r = right(yaw), u = cross(r, f);
        V3 d = p.sub(cam);
        double depth = d.dot(f);
        if (depth <= 1e-6) return new double[] {0, 0, depth};
        double tv = Math.tan(Math.toRadians(fov / 2)), th = tv * aspect;
        return new double[] {d.dot(r) / depth / th, d.dot(u) / depth / tv, depth};
    }

    /**
     * Yaw/pitch that put {@code subject} at screen position (sx, sy). Starts from "look straight at it" and corrects the
     * remaining error a few times, which converges quickly for any sensible field of view.
     */
    public static double[] aim(V3 cam, V3 subject, double sx, double sy, double fov, double aspect) {
        V3 d = subject.sub(cam);
        double yaw = Math.toDegrees(Math.atan2(-d.x(), d.z()));
        double pitch = -Math.toDegrees(Math.atan2(d.y(), Math.max(1e-6, d.horizontal())));
        double tv = Math.tan(Math.toRadians(fov / 2)), th = tv * aspect;
        for (int i = 0; i < 6; i++) {
            double[] s = project(cam, yaw, pitch, fov, aspect, subject);
            if (s[2] <= 0) break;
            // Subject too far right on screen -> turn right (+yaw). Subject too high -> look up (smaller pitch).
            yaw += Math.toDegrees(Math.atan((s[0] - sx) * th));
            pitch -= Math.toDegrees(Math.atan((s[1] - sy) * tv));
        }
        return new double[] {yaw, Math.max(-89, Math.min(89, pitch))};
    }

    /** Distance from {@code x} to the nearest of the two vertical thirds lines (0 = exactly on one). */
    public static double thirdsError(double x) {
        return Math.abs(Math.abs(x) - THIRD);
    }
}
