package dev.joost.autowalk.core;

/**
 * "Take paths": which floors people put down, judged by the block alone (nobody can tell who placed a block). Walking a step onto
 * such a floor costs {@link #factor} of a normal step, so routes follow roads and village paths where they lead roughly the right way.
 * <ul>
 *   <li>{@link Kind#ROAD}: floors that are almost never natural: dirt path (village streets), gravel, cobblestone, bricks of all kinds,
 *       planks, slabs and stairs, polished/smooth/cut stone, concrete.</li>
 *   <li>{@link Kind#CRAFTED}: other things people make and sometimes stand on (wool, glazed terracotta, glass, stripped logs, hay...),
 *       and the rare natural cousins of roads (mossy cobblestone: boulders in old taiga).</li>
 *   <li>Everything else, and blocks a walker should not be steered onto (farmland tramples crops), is {@link Kind#NONE}.</li>
 * </ul>
 * The discount is moderate on purpose: a route that keeps to a road may be at most ~1/{@code factor} as long as the way straight there,
 * and getting onto the road costs normal steps, so a long way round just to stay on a path is never worth it.
 */
public final class RoadBlocks {
    private RoadBlocks() {}

    public enum Kind { NONE, CRAFTED, ROAD }

    /** Cost of a step onto a road, relative to a normal step (A/B: {@code -Dautowalk.paths.road}). */
    public static final double ROAD_FACTOR = Double.parseDouble(System.getProperty("autowalk.paths.road", "0.75"));
    /** Cost of a step onto another crafted block ({@code -Dautowalk.paths.crafted}). */
    public static final double CRAFTED_FACTOR = Double.parseDouble(System.getProperty("autowalk.paths.crafted", "0.9"));

    /**
     * Distance estimates are scaled by this while roads are preferred. A* with the full estimate (one normal step per block) never even
     * looks at a road off the straight line, because the road's discount only shows once it is walked. With 0.9 a road whose way on and
     * off costs less than about a fifth of the distance gets tried; searches grow somewhat (a weaker estimate explores wider).
     */
    public static final double HEURISTIC_WEIGHT = Double.parseDouble(System.getProperty("autowalk.paths.heuristic", "0.9"));

    public static double factor(Kind kind) {
        return switch (kind) {
            case ROAD -> ROAD_FACTOR;
            case CRAFTED -> CRAFTED_FACTOR;
            case NONE -> 1.0;
        };
    }

    /** Classifies a block by its registry path ("dirt_path", "oak_planks"; a "minecraft:" or other namespace prefix is ignored). */
    public static Kind classify(String id) {
        int colon = id.indexOf(':');
        String n = colon >= 0 ? id.substring(colon + 1) : id;

        // Natural look-alikes first (they share suffixes with crafted blocks).
        if (n.equals("farmland") || n.startsWith("infested_") || n.contains("_ore")) return Kind.NONE;
        if (n.equals("mossy_cobblestone") || n.startsWith("mossy_cobblestone_")) return Kind.CRAFTED; // also jungle temples and taiga boulders
        if (n.endsWith("terracotta")) return n.endsWith("glazed_terracotta") ? Kind.CRAFTED : Kind.NONE; // badlands are made of it

        if (n.equals("dirt_path") || n.equals("gravel") || n.equals("cobblestone") || n.equals("cobbled_deepslate")) return Kind.ROAD;
        if (n.endsWith("_planks") || n.endsWith("_slab") || n.endsWith("_stairs")) return Kind.ROAD;
        if (n.endsWith("bricks") || n.endsWith("_tiles")) return Kind.ROAD; // stone/deepslate/mud/nether/end/prismarine bricks, deepslate tiles
        if (n.endsWith("_concrete")) return Kind.ROAD;
        if (n.startsWith("polished_") || n.startsWith("smooth_") || n.startsWith("cut_") || n.startsWith("chiseled_")) {
            // smooth_basalt sits in amethyst geodes, i.e. underground and natural
            return n.equals("smooth_basalt") ? Kind.NONE : Kind.ROAD;
        }
        if (n.equals("quartz_block") || n.equals("quartz_pillar") || n.equals("purpur_block") || n.equals("purpur_pillar")
                || n.equals("bamboo_mosaic")) {
            return Kind.ROAD;
        }

        if (n.endsWith("_wool") || n.endsWith("_carpet") || n.endsWith("_concrete_powder") || n.endsWith("glass") || n.startsWith("stripped_")
                || n.equals("hay_block") || n.equals("packed_mud") || n.equals("bookshelf") || n.equals("crafting_table")
                || n.endsWith("_block") && isMetalOrMineralBlock(n) || n.equals("bamboo_block") || n.endsWith("_trapdoor")) {
            return Kind.CRAFTED;
        }
        return Kind.NONE;
    }

    private static boolean isMetalOrMineralBlock(String n) {
        return switch (n) {
            case "iron_block", "gold_block", "diamond_block", "emerald_block", "lapis_block", "redstone_block", "netherite_block", "coal_block",
                    "copper_block", "waxed_copper_block", "dried_kelp_block", "honeycomb_block" -> true;
            default -> false;
        };
    }
}
