package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Sprint only when the food carried pays for it, keeping a healing reserve; always when a monster is close. */
class FoodBudgetTest {
    private static final double BREAD = 5 + 6; // nutrition + saturation

    @Test
    void fiveBreadDoNotPayForFiveThousandBlocks() {
        assertFalse(FoodBudget.canSprint(20, 5, 5 * BREAD, 5000, false, false));
        assertTrue(FoodBudget.canSprint(20, 5, 5 * BREAD, 1000, false, false), "1000 blocks: 25 points, affordable");
    }

    @Test
    void aFullPackSprintsAllTheWay() {
        assertTrue(FoodBudget.canSprint(20, 5, 64 * BREAD, 5000, false, true));
    }

    @Test
    void monstersCloseAlwaysSprint() {
        assertTrue(FoodBudget.canSprint(6, 0, 0, 5000, true, false));
    }

    @Test
    void nearTheEndItSprintsAgain() {
        assertTrue(FoodBudget.canSprint(18, 0, 0, 200, false, false));
        assertFalse(FoodBudget.canSprint(14, 0, 0, 200, false, false), "the reserve is for healing");
    }
}
