package dev.joost.autowalk.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Auto-boat geometry, Minecraft-free: how much water lies ahead on the route, and a water-only route for the boat.
 * Everything works on one water level (the surface), seen from above as a 2D map of {@link Kind}.
 */
public final class WaterCrossing {
    private WaterCrossing() {}

    public enum Kind { WATER, LAND, UNKNOWN }

    /** The water surface at one level: open water (with room above for a boat), land/obstacle, or not loaded yet. */
    @FunctionalInterface
    public interface WaterMap {
        Kind at(int x, int z);
    }

    /**
     * A stretch of water on the route. {@code length} is measured along the route (a river counts its full length).
     * {@code shoreFound} is false when the water runs into unloaded terrain: then (exitX, exitZ) is the furthest known water.
     */
    public record Crossing(int entryX, int entryZ, int exitX, int exitZ, double length, boolean shoreFound) {}

    /**
     * Measures the water run that starts at {@code path[entry]}: follow the route while it stays on water; if the route ends
     * on water (planners only plan so far), keep going in a straight line toward the goal until land or unloaded terrain.
     */
    public static Crossing measure(List<int[]> path, int entry, WaterMap map, double goalX, double goalZ, int maxMarch) {
        int[] start = path.get(entry);
        double length = 0;
        int i = entry;
        while (i + 1 < path.size() && map.at(path.get(i + 1)[0], path.get(i + 1)[1]) == Kind.WATER) {
            length += dist(path.get(i), path.get(i + 1));
            i++;
        }
        int[] last = path.get(i);
        if (i + 1 < path.size()) { // the route itself reaches land
            int[] land = path.get(i + 1);
            return new Crossing(start[0], start[1], land[0], land[1], length + dist(last, land), map.at(land[0], land[1]) == Kind.LAND);
        }
        // The route ends on water: march on toward the goal (or straight on, if the goal is right here).
        double dx = goalX - (last[0] + 0.5), dz = goalZ - (last[1] + 0.5), d = Math.hypot(dx, dz);
        if (d < 1 && i > entry) {
            dx = last[0] - path.get(i - 1)[0];
            dz = last[1] - path.get(i - 1)[1];
            d = Math.hypot(dx, dz);
        }
        if (d < 1e-6) return new Crossing(start[0], start[1], last[0], last[1], length, false);
        dx /= d;
        dz /= d;
        int px = last[0], pz = last[1];
        for (int s = 1; s <= maxMarch; s++) {
            int x = (int) Math.floor(last[0] + 0.5 + dx * s), z = (int) Math.floor(last[1] + 0.5 + dz * s);
            if (x == px && z == pz) continue;
            Kind k = map.at(x, z);
            if (k == Kind.LAND) return new Crossing(start[0], start[1], x, z, length + s, true);
            if (k == Kind.UNKNOWN) return new Crossing(start[0], start[1], px, pz, length + s - 1, false);
            px = x;
            pz = z;
        }
        return new Crossing(start[0], start[1], px, pz, length + maxMarch, false);
    }

    /**
     * Whether the shore at (x, z) is only a small island on the way: march on over land toward the goal; if water comes again within
     * {@code maxLand} blocks, return that water cell (where the crossing goes on), else null (real land: go ashore).
     */
    public static int[] islandBeyond(WaterMap map, int x, int z, double goalX, double goalZ, int maxLand) {
        double dx = goalX - (x + 0.5), dz = goalZ - (z + 0.5), d = Math.hypot(dx, dz);
        if (d < 2) return null; // the goal is on this shore
        dx /= d;
        dz /= d;
        for (int s = 1; s <= Math.min(maxLand, (int) d); s++) {
            int cx = (int) Math.floor(x + 0.5 + dx * s), cz = (int) Math.floor(z + 0.5 + dz * s);
            Kind k = map.at(cx, cz);
            if (k == Kind.UNKNOWN) return null;
            if (k == Kind.WATER) { // a couple of cells into the water, so a boat can get there
                int wx = (int) Math.floor(x + 0.5 + dx * (s + 2)), wz = (int) Math.floor(z + 0.5 + dz * (s + 2));
                return map.at(wx, wz) == Kind.WATER ? new int[] {wx, wz} : new int[] {cx, cz};
            }
        }
        return null;
    }

    private static double dist(int[] a, int[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    /**
     * A water-only route for the boat (8-connected, no corner cutting, keeps a little off the banks), from (sx, sz) to
     * any water cell within 1.5 blocks of (tx, tz). The target itself may be land (the shore to land on). Null if none is
     * found within {@code maxNodes} expansions.
     */
    public static List<int[]> route(WaterMap map, int sx, int sz, int tx, int tz, int maxNodes) {
        record Node(int x, int z, double g, double f, Node parent) {}
        java.util.PriorityQueue<Node> open = new java.util.PriorityQueue<>(java.util.Comparator.comparingDouble(Node::f));
        java.util.HashMap<Long, Double> best = new java.util.HashMap<>();
        open.add(new Node(sx, sz, 0, Math.hypot(tx - sx, tz - sz), null));
        best.put(key(sx, sz), 0.0);
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < maxNodes) {
            Node n = open.poll();
            if (n.g > best.getOrDefault(key(n.x, n.z), Double.MAX_VALUE)) continue;
            if (Math.hypot(n.x - tx, n.z - tz) <= 1.5) {
                List<int[]> out = new ArrayList<>();
                for (Node c = n; c != null; c = c.parent) out.add(0, new int[] {c.x, c.z});
                return out;
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int x = n.x + dx, z = n.z + dz;
                    if (map.at(x, z) != Kind.WATER) continue;
                    if (dx != 0 && dz != 0 && (map.at(n.x + dx, n.z) != Kind.WATER || map.at(n.x, n.z + dz) != Kind.WATER)) continue;
                    double g = n.g + (dx != 0 && dz != 0 ? 1.4142 : 1) + (nearBank(map, x, z) ? 1.5 : 0);
                    if (g >= best.getOrDefault(key(x, z), Double.MAX_VALUE)) continue;
                    best.put(key(x, z), g);
                    open.add(new Node(x, z, g, g + Math.hypot(tx - x, tz - z), n));
                }
            }
        }
        return null;
    }

    private static boolean nearBank(WaterMap map, int x, int z) {
        return map.at(x + 1, z) != Kind.WATER || map.at(x - 1, z) != Kind.WATER || map.at(x, z + 1) != Kind.WATER || map.at(x, z - 1) != Kind.WATER;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }
}
