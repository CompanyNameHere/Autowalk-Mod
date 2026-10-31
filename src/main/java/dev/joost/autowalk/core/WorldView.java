package dev.joost.autowalk.core;

/** The only window the planner and follower have onto the world. */
public interface WorldView {
    Cell at(int x, int y, int z);

    default boolean solid(int x, int y, int z) {
        Cell c = at(x, y, z);
        return c == Cell.SOLID || c == Cell.SLIPPERY;
    }

    /** Cost of a step onto the block at (x, y, z), relative to a normal step: below 1 for roads when "Take paths" is on ({@link RoadBlocks}). */
    default double floorFactor(int x, int y, int z) {
        return 1.0;
    }

    /** Whether {@link #floorFactor} ever goes below 1 (the planner then estimates distances a bit lower so it tries roads at all). */
    default boolean prefersRoads() {
        return false;
    }
}
