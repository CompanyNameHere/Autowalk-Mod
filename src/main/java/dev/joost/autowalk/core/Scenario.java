package dev.joost.autowalk.core;

import java.util.ArrayList;
import java.util.List;

/**
 * A walking test, described without any Minecraft types so the exact same description can be
 * run by the pure-Java unit layer, the server GameTest layer and the real-client layer.
 * Coordinates are local to the arena origin; y=0 is the floor layer; y in [-below, -1] is foundation (pits live here).
 *
 * @param chunkRadius if &gt; 0, the unit/gametest layers only let the planner see chunks this close to the player
 *                    (simulated client chunk loading). The client layer uses the real client's loaded chunks.
 */
public record Scenario(String name, int sizeX, int sizeY, int sizeZ, Pos start, Pos goal, int timeoutTicks,
                       List<Fill> fills, boolean expectArrival, int chunkRadius, int below) {

    public record Fill(int x1, int y1, int z1, int x2, int y2, int z2, Cell cell) {}

    public static Builder named(String name) {
        return new Builder(name);
    }

    public static final class Builder {
        private final String name;
        private int sx = 24;
        private int sy = 10;
        private int sz = 24;
        private Pos start = new Pos(2, 1, 2);
        private Pos goal = new Pos(20, 1, 2);
        private int timeout = 400;
        private boolean expectArrival = true;
        private int chunkRadius = 0;
        private int below = 1;
        private final List<Fill> fills = new ArrayList<>();

        private Builder(String name) {
            this.name = name;
        }

        public Builder size(int x, int y, int z) { sx = x; sy = y; sz = z; return this; }
        public Builder from(int x, int y, int z) { start = new Pos(x, y, z); return this; }
        public Builder to(int x, int y, int z) { goal = new Pos(x, y, z); return this; }
        public Builder toAnyY(int x, int z) { goal = Pos.anyY(x, z); return this; }
        public Builder timeout(int ticks) { timeout = ticks; return this; }
        public Builder expectNoPath() { expectArrival = false; return this; }
        public Builder loadRadius(int chunks) { chunkRadius = chunks; return this; }
        /** Rows of foundation under the floor (max 4: flat world bottoms out at bedrock). */
        public Builder below(int rows) { below = rows; return this; }

        public Builder fill(int x1, int y1, int z1, int x2, int y2, int z2, Cell cell) {
            fills.add(new Fill(x1, y1, z1, x2, y2, z2, cell));
            return this;
        }

        /** Carve an air box (for caves: fill solid first, then carve). */
        public Builder carve(int x1, int y1, int z1, int x2, int y2, int z2) {
            return fill(x1, y1, z1, x2, y2, z2, Cell.AIR);
        }

        public Scenario build() {
            List<Fill> all = new ArrayList<>();
            all.add(new Fill(0, -below, 0, sx - 1, 0, sz - 1, Cell.SOLID)); // floor + foundation, always first
            all.addAll(fills);
            return new Scenario(name, sx, sy, sz, start, goal, timeout, List.copyOf(all), expectArrival, chunkRadius, below);
        }
    }
}
