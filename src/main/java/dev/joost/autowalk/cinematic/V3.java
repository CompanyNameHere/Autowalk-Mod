package dev.joost.autowalk.cinematic;

/** Minimal immutable 3-vector so the camera maths needs no Minecraft types. */
public record V3(double x, double y, double z) {
    public static final V3 ZERO = new V3(0, 0, 0);

    public V3 add(V3 o) { return new V3(x + o.x, y + o.y, z + o.z); }
    public V3 sub(V3 o) { return new V3(x - o.x, y - o.y, z - o.z); }
    public V3 scale(double k) { return new V3(x * k, y * k, z * k); }
    public V3 up(double dy) { return new V3(x, y + dy, z); }
    public double dot(V3 o) { return x * o.x + y * o.y + z * o.z; }
    public double len() { return Math.sqrt(x * x + y * y + z * z); }
    public double dist(V3 o) { return sub(o).len(); }
    public double horizontal() { return Math.hypot(x, z); }

    public boolean finite() {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    /** Unit vector pointing along Minecraft yaw {@code deg} (0 = +Z, 90 = -X). */
    public static V3 forward(double deg) {
        double r = Math.toRadians(deg);
        return new V3(-Math.sin(r), 0, Math.cos(r));
    }

    /** Unit vector to the right of a traveller heading along yaw {@code deg}. */
    public static V3 right(double deg) {
        double r = Math.toRadians(deg);
        return new V3(-Math.cos(r), 0, -Math.sin(r));
    }
}
