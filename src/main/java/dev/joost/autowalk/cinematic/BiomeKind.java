package dev.joost.autowalk.cinematic;

/** Broad terrain character of where the walker is, which decides how likely each shot is (see {@link ShotType#factor}). */
public enum BiomeKind {
    PLAINS, FOREST, JUNGLE, DESERT, SNOWY, MOUNTAIN, SWAMP, OCEAN, OTHER;

    /** Classifies a biome by its id path ("snowy_plains", "dark_forest", "frozen_ocean", ...); mod biomes by the same words. */
    public static BiomeKind fromName(String path) {
        String n = path == null ? "" : path.toLowerCase();
        if (has(n, "ocean", "river", "lake", "sea")) return OCEAN;
        if (has(n, "peaks", "slopes", "hills", "mountain", "grove", "stony_shore")) return MOUNTAIN;
        if (has(n, "snowy", "frozen", "ice")) return SNOWY;
        if (has(n, "desert", "badlands", "mesa")) return DESERT;
        if (has(n, "jungle", "bamboo")) return JUNGLE;
        if (has(n, "swamp", "mangrove")) return SWAMP;
        if (has(n, "forest", "taiga", "birch", "cherry")) return FOREST;
        if (has(n, "plains", "meadow", "savanna", "sunflower")) return PLAINS;
        return OTHER;
    }

    private static boolean has(String n, String... words) {
        for (String w : words) if (n.contains(w)) return true;
        return false;
    }
}
