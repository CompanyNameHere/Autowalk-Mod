package dev.joost.autowalk.core;

/**
 * Crude player physics for the fast unit layer: 0.6x1.8 AABB, per-axis collision against {@link Cell#SOLID},
 * walk speed ~0.216 b/tick, jump 0.42, gravity 0.08, drag 0.98. APPROXIMATE - the GameTest layer runs real
 * vanilla physics and is the source of truth. This exists so planner/follower logic iterates in milliseconds.
 */
public final class KinematicSim {
    private static final double HALF_W = 0.3;
    private static final double HEIGHT = 1.8;
    private static final double WALK = 0.2158;

    private final WorldView world;
    public double x, y, z, vy, vx, vz;
    /** The player's *view* yaw. Independent of travel; tests drive it (even wildly) to prove camera independence. */
    public float yaw;
    public boolean onGround;
    public int hazardTicks;
    /** Landings from more than 3 blocks up (each would cost health in vanilla). */
    public int fallDamage;
    private double peakY;

    public KinematicSim(WorldView world, Pos start) {
        this.world = world;
        this.x = start.centerX();
        this.y = start.y();
        this.z = start.centerZ();
    }

    public PlayerState state() {
        return new PlayerState(x, y, z, onGround, yaw, inWater());
    }

    private boolean inWater() {
        return world.at((int) Math.floor(x), (int) Math.floor(y + 0.2), (int) Math.floor(z)) == Cell.WATER;
    }

    public void tick(Controls c) {
        boolean wet = inWater();
        double ix = 0, iz = 0;
        if (c.move()) {
            double yr = Math.toRadians(c.heading());
            double speed = (c.sprint() ? WALK * 1.3 : WALK) * (wet ? 0.6 : 1.0);
            ix = -Math.sin(yr) * speed;
            iz = Math.cos(yr) * speed;
        }
        boolean onIce = onGround && world.at((int) Math.floor(x), (int) Math.floor(y - 0.1), (int) Math.floor(z)) == Cell.SLIPPERY;
        if (onIce) { // momentum: ice keeps ~89% of velocity per tick and grips weakly
            vx = vx * 0.892 + ix * 0.108;
            vz = vz * 0.892 + iz * 0.108;
        } else {
            vx = ix;
            vz = iz;
        }
        double dx = vx, dz = vz;
        if (wet) { // swimming: jump rises toward the surface, otherwise sink slowly; no fall damage
            vy = c.jump() ? Math.min(vy + 0.04, 0.1) : Math.max(vy - 0.01, -0.05);
            peakY = y;
        } else if (c.jump() && onGround) {
            vy = 0.42;
            onGround = false;
        }
        moveHorizontal(dx, 0);
        moveHorizontal(0, dz);
        double ny = y + vy;
        if (!onGround) peakY = Math.max(peakY, y);
        if (collides(x, ny, z)) {
            if (vy < 0 && peakY - Math.floor(ny) - 1 > 3.0 + 1e-6) fallDamage++;
            onGround = vy < 0;
            y = vy < 0 ? Math.floor(ny) + 1 : Math.floor(ny + HEIGHT) - HEIGHT;
            vy = 0;
            peakY = y;
        } else {
            onGround = false;
            y = ny;
        }
        if (!wet) vy = (vy - 0.08) * 0.98; // gravity applies after the move, like vanilla

        if (world.at((int) Math.floor(x), (int) Math.floor(y + 1e-4), (int) Math.floor(z)) == Cell.HAZARD || touchesContact()) hazardTicks++;
    }

    private void moveHorizontal(double dx, double dz) {
        if ((dx != 0 || dz != 0) && !collides(x + dx, y, z + dz)) {
            x += dx;
            z += dz;
        }
    }

    /** Player box inflated slightly overlaps a CONTACT cell (cactus etc.). */
    private boolean touchesContact() {
        int x0 = (int) Math.floor(x - HALF_W), x1 = (int) Math.floor(x + HALF_W);
        int y0 = (int) Math.floor(y), y1 = (int) Math.floor(y + HEIGHT);
        int z0 = (int) Math.floor(z - HALF_W), z1 = (int) Math.floor(z + HALF_W);
        for (int bx = x0; bx <= x1; bx++)
            for (int by = y0; by <= y1; by++)
                for (int bz = z0; bz <= z1; bz++)
                    if (world.at(bx, by, bz) == Cell.CONTACT) return true;
        return false;
    }

    private boolean collides(double px, double py, double pz) {
        int x0 = (int) Math.floor(px - HALF_W), x1 = (int) Math.floor(px + HALF_W - 1e-9);
        int y0 = (int) Math.floor(py), y1 = (int) Math.floor(py + HEIGHT - 1e-9);
        int z0 = (int) Math.floor(pz - HALF_W), z1 = (int) Math.floor(pz + HALF_W - 1e-9);
        for (int bx = x0; bx <= x1; bx++)
            for (int by = y0; by <= y1; by++)
                for (int bz = z0; bz <= z1; bz++) {
                    Cell c = world.at(bx, by, bz);
                    if (c == Cell.SOLID || c == Cell.SLIPPERY || c == Cell.UNKNOWN || c == Cell.CONTACT) return true;
                }
        return false;
    }
}
