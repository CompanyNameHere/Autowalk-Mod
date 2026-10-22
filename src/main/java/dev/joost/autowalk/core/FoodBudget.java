package dev.joost.autowalk.core;

/**
 * Whether sprinting is affordable. Sprinting costs 0.1 exhaustion per block (4 exhaustion = 1 hunger point, so ~1 point per 40 blocks; a
 * sprint-jump adds 0.2 per hop, ~0.047 per block), plain walking costs nothing. Healing needs a hunger bar of 18+ and burns it too. So on a long
 * walk with little food, sprinting all the way empties the pack halfway and from then on every hit is permanent (a 5000-block night walk with
 * 5 bread: out of food at ~2500 blocks, hunger 6, killed by arrows it could have healed from). Sprint only if the food carried covers the
 * rest of the way with a healing reserve left, or when a monster is close (getting away is worth the food). MC-free, unit-tested.
 */
public final class FoodBudget {
    private FoodBudget() {}

    /** Hunger points kept back for healing (about 8 hearts' worth of regeneration). */
    static final double RESERVE = 12;
    static final double SPRINT_PER_BLOCK = 0.1 / 4, JUMP_PER_BLOCK = 0.047 / 4;

    /**
     * @param hunger the food bar (0-20)
     * @param saturation hidden saturation (absorbs exhaustion first)
     * @param carried nutrition + saturation of the safe food in the inventory
     * @param remaining blocks still to go
     */
    public static boolean canSprint(int hunger, float saturation, double carried, double remaining, boolean threatNear, boolean fast) {
        if (threatNear) return true;
        double budget = hunger + saturation + carried - RESERVE;
        double cost = Math.max(0, remaining) * (SPRINT_PER_BLOCK + (fast ? JUMP_PER_BLOCK : 0));
        return budget >= cost;
    }
}
