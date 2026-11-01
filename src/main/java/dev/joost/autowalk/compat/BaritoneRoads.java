package dev.joost.autowalk.compat;

import dev.joost.autowalk.mc.McRoads;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import net.minecraft.world.level.block.state.BlockState;

/**
 * "Take paths" inside Baritone's route search: every move's cost is scaled by the floor it ends on ({@link McRoads}: roads 0.75,
 * other crafted blocks 0.9). Applied by {@code BaritoneRoadsMixin} (unoptimized jar) and {@code BaritoneApiRoadsMixin} (the api jar
 * players install) at the one place A* asks a move for its cost. Only while an Autowalk walk with "Take paths" runs.
 */
public final class BaritoneRoads {
    private BaritoneRoads() {}

    /** Set per walk by {@code BaritoneSession}; off again when it stops (so Baritone used on its own is untouched). */
    public static volatile boolean active;
    /** Baritone's "impossible" cost: left alone. */
    private static final double COST_INF = 1000000;

    public static double scale(double cost, BlockState floor) {
        if (cost >= COST_INF) return cost;
        return cost * McRoads.factor(floor);
    }

    /**
     * The api jar's {@code MutableMoveResult} is {@code baritone.ga} with fields {@code a b c} (x y z, int) and {@code a} (cost, double):
     * two fields of one name, so they are reached by name AND type. Loaded only when the api-jar mixin runs.
     */
    public static final class Api {
        private Api() {}

        public static final VarHandle X, Y, Z, COST;
        /** {@code CalculationContext.get(x, y, z)}: {@code ca.a(III)} returning a BlockState (another {@code a(III)} returns something else). */
        public static final java.lang.invoke.MethodHandle GET;

        static {
            try {
                var l = MethodHandles.publicLookup();
                Class<?> res = Class.forName("baritone.ga");
                X = l.findVarHandle(res, "a", int.class);
                Y = l.findVarHandle(res, "b", int.class);
                Z = l.findVarHandle(res, "c", int.class);
                COST = l.findVarHandle(res, "a", double.class);
                GET = l.findVirtual(Class.forName("baritone.ca"), "a", java.lang.invoke.MethodType.methodType(BlockState.class, int.class, int.class, int.class));
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }
}
