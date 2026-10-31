package dev.joost.autowalk.core;

/** A scenario materialised as an in-memory voxel grid. Out-of-bounds is UNKNOWN. */
public final class GridWorld implements WorldView {
    private final Cell[][][] cells;
    private final int sx, sy, sz, below;

    public GridWorld(Scenario s) {
        this.sx = s.sizeX();
        this.sy = s.sizeY();
        this.sz = s.sizeZ();
        this.below = s.below();
        this.cells = new Cell[sx][sy + below][sz];
        for (Cell[][] plane : cells) for (Cell[] row : plane) java.util.Arrays.fill(row, Cell.AIR);
        for (Scenario.Fill f : s.fills()) {
            for (int x = f.x1(); x <= f.x2(); x++)
                for (int y = f.y1(); y <= f.y2(); y++)
                    for (int z = f.z1(); z <= f.z2(); z++)
                        cells[x][y + below][z] = f.cell();
        }
    }

    private final java.util.Set<Long> roads = new java.util.HashSet<>();
    private double roadFactor = 1.0;

    /** Marks the floor blocks x1..x2, y, z1..z2 as road (tests of "Take paths"); a step onto them costs {@code factor}. */
    public GridWorld road(int x1, int y, int z1, int x2, int z2, double factor) {
        roadFactor = factor;
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) roads.add(key(x, y, z));
        return this;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0xfffff) << 40) | ((long) (y & 0xfffff) << 20) | (z & 0xfffff);
    }

    @Override
    public boolean prefersRoads() {
        return !roads.isEmpty() && roadFactor < 1;
    }

    @Override
    public double floorFactor(int x, int y, int z) {
        return !roads.isEmpty() && roads.contains(key(x, y, z)) ? roadFactor : 1.0;
    }

    @Override
    public Cell at(int x, int y, int z) {
        if (x < 0 || y < -below || z < 0 || x >= sx || y >= sy || z >= sz) return Cell.UNKNOWN;
        return cells[x][y + below][z];
    }
}
