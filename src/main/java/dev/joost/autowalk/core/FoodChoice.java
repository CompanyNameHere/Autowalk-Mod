package dev.joost.autowalk.core;

import java.util.List;
import java.util.Optional;

/**
 * Auto-eat decisions, Minecraft-free: when to eat, and which food from the inventory. Never eats anything that harms
 * (rotten flesh, spider eyes, raw chicken, pufferfish, suspicious stew, chorus fruit...) or anything precious (golden apples), except
 * rotten flesh / raw chicken as a last resort when starving with nothing else left.
 */
public final class FoodChoice {
    private FoodChoice() {}

    public static final int FULL = 20;
    /** Vanilla only regenerates health from food at 18 or more. */
    public static final int REGEN_LEVEL = 18;

    /** Hunger at or below which last-resort food is eaten when nothing else is left (no sprinting below 6, starving at 0). */
    public static final int LAST_RESORT_LEVEL = 6;

    /**
     * One stack of something edible. {@code slot} is whatever the caller uses to find it again. {@code lastResort}: harmful, but only by the
     * hunger effect (rotten flesh, raw chicken): 4 hunger for the ~1 the effect takes back, so a starving walker is better off eating it.
     */
    public record Food(int slot, String name, int nutrition, float saturation, boolean harmful, boolean precious, boolean lastResort) {
        public Food(int slot, String name, int nutrition, float saturation, boolean harmful, boolean precious) {
            this(slot, name, nutrition, saturation, harmful, precious, false);
        }
    }

    /**
     * Eat when the hunger bar is at or below {@code eatAt} (0-20), or when hurt and too hungry to heal (below 18) and a
     * food fits without waste.
     */
    public static boolean shouldEat(int foodLevel, float health, float maxHealth, int eatAt) {
        if (foodLevel >= FULL) return false;
        if (foodLevel <= eatAt) return true;
        return health < maxHealth && foodLevel < REGEN_LEVEL;
    }

    /**
     * The best food for {@code foodLevel}: safe, ordinary, and filling the missing hunger with as little waste as possible
     * (a steak is wasted on a nearly full bar; a cookie is silly on an empty one). Ties go to the higher saturation.
     */
    public static Optional<Food> pick(List<Food> foods, int foodLevel, boolean hurt) {
        return pick(foods, foodLevel, hurt, hurt);
    }

    /** As above; {@code wounded}: health below max (then last-resort food is eaten below the regeneration line, so healing can go on). */
    public static Optional<Food> pick(List<Food> foods, int foodLevel, boolean hurt, boolean wounded) {
        int missing = FULL - foodLevel;
        Food best = null;
        double bestScore = -1e9;
        for (Food f : foods) {
            if (f.harmful() || f.precious() || f.nutrition() <= 0) continue;
            int waste = Math.max(0, f.nutrition() - missing);
            // Only "top up" (eating above the eatAt line) with food that does not waste: the hurt case.
            if (hurt && foodLevel > 14 && waste > 1) continue;
            double score = Math.min(f.nutrition(), missing) - 1.5 * waste + 0.1 * f.saturation();
            if (score > bestScore) {
                bestScore = score;
                best = f;
            }
        }
        // Nothing ordinary left and starving, or hurt below the regeneration line: rotten flesh beats starving, and beats not healing (4 hunger
        // for the ~0.75 the hunger effect takes back; a walker at 13 health sat at hunger 15 -> 7 for 10,000 ticks with flesh in the pack and died).
        if (best == null && (foodLevel <= LAST_RESORT_LEVEL || (wounded && foodLevel < REGEN_LEVEL))) {
            for (Food f : foods) {
                if (!f.lastResort() || f.nutrition() <= 0) continue;
                if (best == null || f.nutrition() > best.nutrition()) best = f;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Readable label for a hunger threshold, in half-shanks (the bar has 10 drumsticks for 20 points). */
    public static String describeLevel(int eatAt) {
        double shanks = eatAt / 2.0;
        return (shanks == Math.floor(shanks) ? String.valueOf((int) shanks) : String.valueOf(shanks)) + " of 10 drumsticks";
    }
}
