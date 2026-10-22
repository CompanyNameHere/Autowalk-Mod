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

    @Override
    public Cell at(int x, int y, int z) {
        if (x < 0 || y < -below || z < 0 || x >= sx || y >= sy || z >= sz) return Cell.UNKNOWN;
        return cells[x][y + below][z];
    }
}
