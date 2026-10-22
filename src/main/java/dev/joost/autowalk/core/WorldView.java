package dev.joost.autowalk.core;

/** The only window the planner and follower have onto the world. */
public interface WorldView {
    Cell at(int x, int y, int z);

    default boolean solid(int x, int y, int z) {
        Cell c = at(x, y, z);
        return c == Cell.SOLID || c == Cell.SLIPPERY;
    }
}
