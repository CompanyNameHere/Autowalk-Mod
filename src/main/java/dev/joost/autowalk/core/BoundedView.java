package dev.joost.autowalk.core;

/** Treats everything outside an inclusive box as solid wall. Used to close test arenas off from the world around them. */
public final class BoundedView implements WorldView {
    private final WorldView inner;
    private final int minX, minY, minZ, maxX, maxY, maxZ;

    public BoundedView(WorldView inner, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.inner = inner;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    @Override
    public Cell at(int x, int y, int z) {
        if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) return Cell.SOLID; // the arena edge is a wall, not unexplored world
        return inner.at(x, y, z);
    }

    @Override
    public double floorFactor(int x, int y, int z) {
        return inner.floorFactor(x, y, z);
    }

    @Override
    public boolean prefersRoads() {
        return inner.prefersRoads();
    }
}
