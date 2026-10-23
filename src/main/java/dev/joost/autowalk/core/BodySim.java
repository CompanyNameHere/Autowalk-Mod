package dev.joost.autowalk.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The player's movement, tick for tick, as vanilla 1.21.1 does it (LocalPlayer.aiStep sprint rules, LivingEntity.aiStep/travel, Entity.move/collide),
 * against the real collision boxes of the blocks around: fence posts 1.5 high and 0.25 wide, ladders (a thin plate you climb inside), slabs,
 * stairs, ceilings. MC-free, so the parkour planner can try a jump before making it ({@link MovePlanner}). Ground and air acceleration and drag,
 * sprinting and the sprint-jump boost, the 10-tick jump delay while jump is held, step-up of 0.6, ladders and vines. Not modelled: water, sneaking's
 * edge guard, potion effects, entity collisions.
 */
public final class BodySim {
    /** What the simulation needs to know about the world. */
    public interface World {
        /** Appends the collision boxes of block (x, y, z), in world coordinates, as {minX, minY, minZ, maxX, maxY, maxZ}. */
        void boxes(int x, int y, int z, List<double[]> out);

        /** The boxes of block (x, y, z) as an array (a world that caches them returns the same array every time: no allocation per tick). */
        default double[][] boxesAt(int x, int y, int z) {
            List<double[]> l = new ArrayList<>(2);
            boxes(x, y, z, l);
            return l.toArray(new double[0][]);
        }

        /** A ladder, vine or other climbable block at (x, y, z). */
        boolean climbable(int x, int y, int z);

        /** The block's slipperiness: 0.6 for most, 0.98 ice, 0.8 slime. */
        default float friction(int x, int y, int z) {
            return 0.6f;
        }

        /** The body touches something that hurts (cactus, berry bush, magma underfoot, lava, fire). */
        default boolean hurts(BodySim body) {
            return false;
        }

        /** Block (x, y, z) hurts to touch or stand in (cactus, berry bush, magma, fire, lava...). */
        default boolean harmful(int x, int y, int z) {
            return false;
        }

        /** Water or another liquid at (x, y, z) (the simulation does not swim: a river bed is no landing). */
        default boolean liquid(int x, int y, int z) {
            return false;
        }
    }

    public static final double HALF = 0.3, HEIGHT = 1.8;
    static final float STEP = 0.6f;
    static final double EPS = 1.0E-7;

    public double x, y, z, vx, vy, vz;
    public float yaw;
    public boolean onGround, horizontalCollision, sprinting;
    int noJumpDelay;
    /** Vanilla's fall distance: summed while airborne (not the landing tick's own drop), cleared on a ladder; {@link #landedFall} = it at the last landing. */
    public double fallDistance, landedFall;

    public BodySim(double x, double y, double z, float yaw) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
    }

    /** Ticks left before a held jump can jump again (vanilla's noJumpDelay). */
    public void setNoJumpDelay(int ticks) {
        noJumpDelay = ticks;
    }

    public int noJumpDelay() {
        return noJumpDelay;
    }

    public BodySim copy() {
        BodySim b = new BodySim(x, y, z, yaw);
        b.vx = vx;
        b.vy = vy;
        b.vz = vz;
        b.onGround = onGround;
        b.horizontalCollision = horizontalCollision;
        b.sprinting = sprinting;
        b.noJumpDelay = noJumpDelay;
        b.fallDistance = fallDistance;
        b.landedFall = landedFall;
        return b;
    }

    /**
     * One tick with these keys held: {@code forward}/{@code strafe} -1..1 (a keyboard gives -1, 0, 1; strafe + = left), jump, and the sprint key.
     * {@code yaw} is where the view points this tick (movement is relative to it).
     */
    public void tick(World w, float forward, float strafe, boolean jump, boolean sprintKey, float yaw) {
        this.yaw = yaw;
        // LocalPlayer.aiStep: sprint starts with forward >= 0.8 and the key; stops without forward or on running into something
        if (!sprinting && sprintKey && forward >= 0.8f && !horizontalCollision) sprinting = true;
        if (sprinting && (forward <= 1.0E-5f || horizontalCollision)) sprinting = false;
        float speed = sprinting ? 0.13f : 0.1f;
        // LivingEntity.aiStep
        if (noJumpDelay > 0) noJumpDelay--;
        if (Math.abs(vx) < 0.003) vx = 0;
        if (Math.abs(vy) < 0.003) vy = 0;
        if (Math.abs(vz) < 0.003) vz = 0;
        if (jump) {
            if (onGround && noJumpDelay == 0) {
                vy = 0.42;
                if (sprinting) {
                    double r = yaw * (Math.PI / 180.0);
                    vx += -Math.sin(r) * 0.2;
                    vz += Math.cos(r) * 0.2;
                }
                noJumpDelay = 10;
            }
        } else {
            noJumpDelay = 0;
        }
        double xxa = strafe * 0.98f, zza = forward * 0.98f;
        // travel
        float f2 = w.friction((int) Math.floor(x), (int) Math.floor(y - 0.500001), (int) Math.floor(z));
        float f3 = onGround ? f2 * 0.91f : 0.91f;
        float sp = onGround ? speed * (0.21600002f / (f2 * f2 * f2)) : sprinting ? 0.026f : 0.02f;
        double len2 = xxa * xxa + zza * zza;
        if (len2 >= 1.0E-7) {
            double sx = xxa, sz = zza;
            if (len2 > 1.0) {
                double l = Math.sqrt(len2);
                sx /= l;
                sz /= l;
            }
            sx *= sp;
            sz *= sp;
            double r = yaw * (Math.PI / 180.0), sin = Math.sin(r), cos = Math.cos(r);
            vx += sx * cos - sz * sin;
            vz += sz * cos + sx * sin;
        }
        if (climbing(w)) {
            fallDistance = 0;
            vx = clamp(vx, -0.15, 0.15);
            vz = clamp(vz, -0.15, 0.15);
            vy = Math.max(vy, -0.15);
        }
        move(w, vx, vy, vz);
        if ((horizontalCollision || jump) && climbing(w)) vy = 0.2;
        vy -= 0.08;
        vx *= f3;
        vy *= 0.98f;
        vz *= f3;
    }

    /** Feet in a climbable block (a ladder's whole block counts, not just its plate). */
    public boolean climbing(World w) {
        return w.climbable((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    private final List<double[]> boxes = new ArrayList<>();

    /** Entity.move: collide, step up, set position, collision flags and the velocity cut on the axes that hit something. */
    private void move(World w, double mx, double my, double mz) {
        double[] bb = {x - HALF, y, z - HALF, x + HALF, y + HEIGHT, z + HALF};
        collect(w, expand(bb, mx, my, mz), boxes);
        double[] r = collideWithShapes(mx, my, mz, bb, boxes);
        boolean fx = mx != r[0], fy = my != r[1], fz = mz != r[2];
        boolean fell = fy && my < 0.0;
        if ((fell || onGround) && (fx || fz)) { // step up (vanilla 1.21: candidate heights from the boxes' own tops, lowest first)
            double[] bb1 = fell ? move(bb, 0, r[1], 0) : bb;
            double[] bb2 = expand(bb1, mx, STEP, mz);
            if (!fell) bb2 = expand(bb2, 0, -1.0E-5f, 0);
            List<double[]> list1 = new ArrayList<>();
            collect(w, bb2, list1);
            float f = (float) r[1];
            List<Float> heights = new ArrayList<>();
            for (double[] b : list1)
                for (double c : new double[] {b[1], b[4]}) {
                    float h = (float) (c - bb1[1]);
                    if (h >= 0.0f && h != f && h <= STEP && !heights.contains(h)) heights.add(h);
                }
            heights.sort(null);
            for (float h : heights) {
                double[] r2 = collideWithShapes(mx, h, mz, bb1, list1);
                if (r2[0] * r2[0] + r2[2] * r2[2] > r[0] * r[0] + r[2] * r[2]) {
                    double d0 = bb[1] - bb1[1];
                    r = new double[] {r2[0], r2[1] - d0, r2[2]};
                    break;
                }
            }
        }
        if (r[0] * r[0] + r[1] * r[1] + r[2] * r[2] > 1.0E-7) {
            x += r[0];
            y += r[1];
            z += r[2];
        }
        boolean hx = Math.abs(mx - r[0]) >= 1.0E-5, hz = Math.abs(mz - r[2]) >= 1.0E-5;
        horizontalCollision = hx || hz;
        boolean vertical = my != r[1];
        onGround = vertical && my < 0.0;
        if (onGround) { // Entity.checkFallDamage: what was summed so far counts, this tick's drop does not
            landedFall = fallDistance;
            fallDistance = 0;
        } else if (r[1] < 0) fallDistance -= r[1];
        if (hx) vx = 0;
        if (hz) vz = 0;
        if (vertical) vy = 0; // Block.updateEntityAfterFallOn (and a head bump)
    }

    private static double[] expand(double[] b, double dx, double dy, double dz) {
        return new double[] {b[0] + Math.min(0, dx), b[1] + Math.min(0, dy), b[2] + Math.min(0, dz), b[3] + Math.max(0, dx), b[4] + Math.max(0, dy),
                b[5] + Math.max(0, dz)};
    }

    private static double[] move(double[] b, double dx, double dy, double dz) {
        return new double[] {b[0] + dx, b[1] + dy, b[2] + dz, b[3] + dx, b[4] + dy, b[5] + dz};
    }

    /**
     * All block boxes touching {@code region}: the blocks it covers, and one more below (a fence's or wall's box reaches 0.5 into the block above
     * it; no block's box reaches out sideways).
     */
    static void collect(World w, double[] region, List<double[]> out) {
        out.clear();
        int x0 = (int) Math.floor(region[0] - EPS), x1 = (int) Math.floor(region[3] + EPS);
        int y0 = (int) Math.floor(region[1] - EPS) - 1, y1 = (int) Math.floor(region[4] + EPS);
        int z0 = (int) Math.floor(region[2] - EPS), z1 = (int) Math.floor(region[5] + EPS);
        for (int bx = x0; bx <= x1; bx++)
            for (int by = y0; by <= y1; by++)
                for (int bz = z0; bz <= z1; bz++)
                    for (double[] b : w.boxesAt(bx, by, bz))
                        if (b[3] > region[0] && b[0] < region[3] && b[4] > region[1] && b[1] < region[4] && b[5] > region[2] && b[2] < region[5]) out.add(b);
    }

    /** Entity.collideWithShapes: Y first, then X and Z (Z before X only when |x| < |z|), as vanilla. */
    static double[] collideWithShapes(double dx, double dy, double dz, double[] bb, List<double[]> boxes) {
        if (boxes.isEmpty()) return new double[] {dx, dy, dz};
        double[] b = bb.clone();
        if (dy != 0) {
            dy = collide(1, b, boxes, dy);
            if (dy != 0) b = move(b, 0, dy, 0);
        }
        boolean zFirst = Math.abs(dx) < Math.abs(dz);
        if (zFirst && dz != 0) {
            dz = collide(2, b, boxes, dz);
            if (dz != 0) b = move(b, 0, 0, dz);
        }
        if (dx != 0) {
            dx = collide(0, b, boxes, dx);
            if (!zFirst && dx != 0) b = move(b, dx, 0, 0);
        }
        if (!zFirst && dz != 0) dz = collide(2, b, boxes, dz);
        return new double[] {dx, dy, dz};
    }

    /** How far the box can move along {@code axis} (0 x, 1 y, 2 z) by up to {@code d} before touching any of {@code boxes}. */
    static double collide(int axis, double[] bb, List<double[]> boxes, double d) {
        if (Math.abs(d) < EPS) return 0;
        int a1 = (axis + 1) % 3, a2 = (axis + 2) % 3;
        for (double[] s : boxes) {
            if (s[a1 + 3] - EPS <= bb[a1] || s[a1] + EPS >= bb[a1 + 3] || s[a2 + 3] - EPS <= bb[a2] || s[a2] + EPS >= bb[a2 + 3]) continue;
            if (d > 0 && s[axis] >= bb[axis + 3] - EPS) d = Math.min(d, s[axis] - bb[axis + 3]);
            else if (d < 0 && s[axis + 3] <= bb[axis] + EPS) d = Math.max(d, s[axis + 3] - bb[axis]);
            if (Math.abs(d) < EPS) return 0;
        }
        return d;
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "%.3f,%.3f,%.3f v%.3f,%.3f,%.3f %s%s", x, y, z, vx, vy, vz, onGround ? "G" : "", sprinting ? "S" : "");
    }
}
