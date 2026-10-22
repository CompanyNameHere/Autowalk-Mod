package dev.joost.autowalk.cinematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class BiomeMixTest {
    @Test
    void classifiesBiomeNames() {
        assertEquals(BiomeKind.PLAINS, BiomeKind.fromName("plains"));
        assertEquals(BiomeKind.SNOWY, BiomeKind.fromName("snowy_plains"));
        assertEquals(BiomeKind.OCEAN, BiomeKind.fromName("frozen_ocean"));
        assertEquals(BiomeKind.FOREST, BiomeKind.fromName("dark_forest"));
        assertEquals(BiomeKind.MOUNTAIN, BiomeKind.fromName("jagged_peaks"));
        assertEquals(BiomeKind.OTHER, BiomeKind.fromName("nether_wastes"));
    }

    @Test
    void legShotOnlyOnPlains() {
        for (BiomeKind b : BiomeKind.values()) assertEquals(b == BiomeKind.PLAINS ? 1 : 0, ShotType.LEG_TRACK.factor(b));
    }

    @Test
    void plantedStaysTheMainLookEverywhere() {
        for (BiomeKind b : BiomeKind.values()) {
            double planted = 0, all = 0;
            for (ShotType t : ShotType.values()) {
                double p = ShotType.percent(t, b);
                all += p;
                if (t.fixed) planted += p;
            }
            assertEquals(100, all, 0.01, b.name());
            assertTrue(planted > 70, b + " planted share " + planted);
        }
    }
}
