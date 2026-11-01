package dev.joost.autowalk.cinematic;

/** The camera's only knowledge of the world: can it see through here, and where does it hit terrain? */
public interface Occlusion {
    /** True if terrain blocks the straight line from {@code a} to {@code b}. */
    boolean blocked(V3 a, V3 b);

    /**
     * As {@link #blocked(V3, V3)}, but a couple of leaf blocks are seen through (the user's rule: foliage has gaps and does not spoil a
     * shot); a canopy several leaves deep, logs, terrain and other solid blocks still block.
     */
    default boolean blockedSolid(V3 a, V3 b) {
        return blocked(a, b);
    }

    /** True if {@code p} is inside solid terrain. */
    boolean solidAt(V3 p);

    /**
     * Walk from {@code from} toward {@code to} and stop {@code margin} short of the first thing in the way.
     * Returns {@code to} itself when the way is clear.
     */
    V3 clearAlong(V3 from, V3 to, double margin);

    /** The terrain surface straight below {@code from} (searching {@code depth} blocks down), or null if there is none / unknown. */
    default V3 surfaceBelow(V3 from, double depth) {
        return null;
    }

    /** The solid floor straight below {@code from} (ignoring any water above it), or null. Used to place cameras underwater. */
    default V3 floorBelow(V3 from, double depth) {
        return null;
    }

    /** How far from the player the world is loaded and drawn (blocks). A far camera must stay inside it. */
    default double viewRange() {
        return 160;
    }

    /** True if {@code p} is inside water or lava (the camera would be underwater). */
    default boolean inFluid(V3 p) {
        return false;
    }

    /** An empty world: nothing is ever in the way. */
    Occlusion OPEN = new Occlusion() {
        @Override public boolean blocked(V3 a, V3 b) { return false; }
        @Override public boolean solidAt(V3 p) { return false; }
        @Override public V3 clearAlong(V3 from, V3 to, double margin) { return to; }
    };
}
