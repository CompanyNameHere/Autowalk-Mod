package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.*;

import dev.joost.autowalk.core.RoadBlocks.Kind;
import org.junit.jupiter.api.Test;

class RoadBlocksTest {
    @Test
    void roadsAreFloorsPeopleBuild() {
        for (String id : new String[] {"minecraft:dirt_path", "gravel", "cobblestone", "cobbled_deepslate", "oak_planks", "bamboo_planks",
                "stone_bricks", "cracked_stone_bricks", "mud_bricks", "bricks", "nether_bricks", "deepslate_tiles", "oak_slab", "stone_brick_stairs",
                "smooth_stone", "smooth_sandstone", "cut_sandstone", "polished_andesite", "polished_blackstone_bricks", "white_concrete", "quartz_block"}) {
            assertEquals(Kind.ROAD, RoadBlocks.classify(id), id);
        }
    }

    @Test
    void otherCraftedBlocksCountLess() {
        for (String id : new String[] {"white_wool", "red_carpet", "glass", "lime_stained_glass", "stripped_oak_log", "hay_block", "packed_mud",
                "orange_glazed_terracotta", "lime_concrete_powder", "mossy_cobblestone", "iron_block", "spruce_trapdoor"}) {
            assertEquals(Kind.CRAFTED, RoadBlocks.classify(id), id);
        }
    }

    @Test
    void naturalGroundIsNeutral() {
        for (String id : new String[] {"grass_block", "dirt", "coarse_dirt", "stone", "deepslate", "sand", "sandstone", "red_sand", "snow_block",
                "terracotta", "orange_terracotta", "oak_log", "oak_leaves", "andesite", "blackstone", "basalt", "smooth_basalt", "ice", "mud",
                "farmland", "infested_stone_bricks", "deepslate_iron_ore", "moss_block", "clay"}) {
            assertEquals(Kind.NONE, RoadBlocks.classify(id), id);
        }
    }

    @Test
    void factorsAreAModerateDiscount() {
        assertEquals(1.0, RoadBlocks.factor(Kind.NONE));
        assertTrue(RoadBlocks.factor(Kind.ROAD) < RoadBlocks.factor(Kind.CRAFTED));
        assertTrue(RoadBlocks.factor(Kind.CRAFTED) < 1.0);
        assertTrue(RoadBlocks.factor(Kind.ROAD) >= 0.6, "a deeper discount buys long detours");
    }

    /** Own planner: a road 3 blocks to the side of the straight line is taken; one 15 blocks off is not worth the detour. */
    @Test
    void ownPlannerTakesANearbyRoadButNoLongDetour() {
        Scenario s = Scenario.named("road").size(44, 6, 40).from(2, 1, 10).to(40, 1, 10).build();

        GridWorld near = new GridWorld(s).road(2, 0, 13, 41, 13, RoadBlocks.ROAD_FACTOR);
        var p = new Pathfinder(near, 200_000).find(s.start(), s.goal(), 0);
        assertTrue(p.complete());
        long onRoad = p.path().stream().filter(q -> q.z() == 13).count();
        assertTrue(onRoad > 25, "follows the near road: " + onRoad + " of " + p.path().size());

        GridWorld far = new GridWorld(s).road(2, 0, 25, 41, 25, RoadBlocks.ROAD_FACTOR);
        var q = new Pathfinder(far, 200_000).find(s.start(), s.goal(), 0);
        assertTrue(q.complete());
        assertTrue(q.path().stream().allMatch(r -> Math.abs(r.z() - 10) <= 2), "no 15-block detour for a road: " + q.path());
    }
}
