package dev.joost.autowalk.core;

/** Minecraft-free classification of a block position, as far as walking is concerned. */
public enum Cell {
    AIR,
    /** Has collision (full block or anything the player cannot walk through). */
    SOLID,
    WATER,
    /** Walkable like SOLID but ice: momentum carries you, so stay off its edges and don't sprint on it. */
    SLIPPERY,
    /** Lava, fire: hurts when the body is in it. */
    HAZARD,
    /** Cactus, berry bush, magma, cobweb...: hurts (or traps) on touch, so keep a block of clearance. */
    CONTACT,
    /** Chunk not loaded / outside known world. Treated as impassable. */
    UNKNOWN;

    public boolean passable() {
        return this == AIR;
    }
}
