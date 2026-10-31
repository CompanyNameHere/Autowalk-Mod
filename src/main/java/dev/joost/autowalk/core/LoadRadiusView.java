package dev.joost.autowalk.core;

/**
 * Simulates client chunk loading: only chunks within {@code chunkRadius} (square) of the player's chunk are
 * known, everything else is {@link Cell#UNKNOWN}. Call {@link #center} every tick. Used by the unit and
 * gametest layers; the client layer gets the real thing from the real client.
 */
public final class LoadRadiusView implements WorldView {
    private final WorldView inner;
    private final int chunkRadius;
    private int cx, cz;

    public LoadRadiusView(WorldView inner, int chunkRadius) {
        this.inner = inner;
        this.chunkRadius = chunkRadius;
    }

    public void center(double x, double z) {
        cx = (int) Math.floor(x) >> 4;
        cz = (int) Math.floor(z) >> 4;
    }

    @Override
    public Cell at(int x, int y, int z) {
        if (Math.abs((x >> 4) - cx) > chunkRadius || Math.abs((z >> 4) - cz) > chunkRadius) return Cell.UNKNOWN;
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
