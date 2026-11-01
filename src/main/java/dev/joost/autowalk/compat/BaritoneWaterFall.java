package dev.joost.autowalk.compat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Baritone takes a fall of any height as long as it lands in water. As a walker (no breaking, no placing) that drops it into canyon pools and
 * ravines it cannot climb out of: every failed 5000-block night run fell 12 blocks from a ridge into the same canyon pool and stayed there
 * (drowned, or "no path" until killed), while the runs that kept to the ridge got through. A careful player does not jump 12 blocks into
 * unknown water either. Falls of more than {@link #MAX_WATER_FALL} blocks into water are ruled out; Baritone walks down instead.
 *
 * <p>Hooked into Baritone's {@code MovementDescend.dynamicFallCost} by two mixins, one per kind of Baritone jar: {@code BaritoneWaterFallMixin}
 * (readable names: the unoptimized jar) and {@code BaritoneApiWaterFallMixin} (the api jar players install, obfuscated outside
 * {@code baritone.api}: there MovementDescend is {@code baritone.dd}, its result {@code baritone.ga}, its context {@code baritone.ca}). The api
 * jar's names hold for its 1.11.3 release only (the build is deterministic); with any other version that hook stays off.
 */
public final class BaritoneWaterFall {
    public static final int MAX_WATER_FALL = 5;
    public static final double COST_INF = 1000000;
    /** -Dautowalk.waterfall=false: the rule off (to see a test go red). */
    private static final boolean ON = !"false".equals(System.getProperty("autowalk.waterfall"));

    private BaritoneWaterFall() {}

    /** Which hook ran ("named", "api"), null before Baritone first priced a fall. Logged once. */
    private static volatile String hooked;

    public static String hooked() {
        return hooked;
    }

    /** The cheap part, first: a priced fall from {@code y} to {@code landY} deeper than the limit. {@code which} names the hook, for the log. */
    public static boolean deepFall(String which, int y, int landY, double cost) {
        if (hooked == null) {
            hooked = which;
            org.slf4j.LoggerFactory.getLogger("autowalk").info("Baritone water-fall rule active ({} jar)", which);
        }
        return ON && cost < COST_INF && y - landY > MAX_WATER_FALL;
    }

    /** ...that lands in water: the block landed in or the one below it holds a fluid. */
    public static boolean intoWater(BlockState at, BlockState below) {
        return !at.getFluidState().isEmpty() || !below.getFluidState().isEmpty();
    }

    // api jar 1.11.3: MutableMoveResult = baritone.ga {int a (x), int b (y), int c (z), double a (cost)}; CalculationContext = baritone.ca,
    // get(x, y, z) = a(III); dynamicFallCost = baritone.dd.a(ca, III, D, BlockState, ga). Field names repeat with different types, so they are
    // looked up by name AND type.
    private static final String FALL_CLASS = "baritone.dd";
    private static MethodHandle fallCost, resY, resCost, setCost, ctxGet;
    /** 0 = not looked up yet, 1 = rule on, -1 = rule off (another Baritone build): Baritone's own fall cost still runs. */
    private static volatile int api;

    /**
     * From the mixin on the api jar, in place of Baritone's call to its fall cost: runs that call ({@code ctx} and {@code res} are its obfuscated
     * CalculationContext and MutableMoveResult), then the rule. Baritone's own result is returned unchanged in every case.
     */
    public static boolean apiFall(Object ctx, int y, int destX, int destZ, double frontBreak, BlockState below, Object res) {
        if (api == 0) resolve(ctx, res);
        boolean result;
        try {
            result = (boolean) fallCost.invokeExact(ctx, y, destX, destZ, frontBreak, below, res);
        } catch (Throwable t) { // Baritone's own exception: let it through as before
            if (t instanceof RuntimeException r) throw r;
            if (t instanceof Error e) throw e;
            throw new IllegalStateException(t);
        }
        if (api < 0) return result;
        try {
            double cost = (double) resCost.invokeExact(res);
            int landY = (int) resY.invokeExact(res);
            if (!deepFall("api", y, landY, cost)) return result;
            var at = (BlockState) ctxGet.invokeExact(ctx, destX, landY, destZ);
            var under = (BlockState) ctxGet.invokeExact(ctx, destX, landY - 1, destZ);
            if (intoWater(at, under)) setCost.invokeExact(res, COST_INF);
        } catch (Throwable t) {
            api = -1;
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("Baritone water-fall rule off: {}", t.toString());
        }
        return result;
    }

    private static synchronized void resolve(Object ctx, Object res) {
        if (api != 0) return;
        var l = MethodHandles.publicLookup();
        Class<?> r = res.getClass(), c = ctx.getClass();
        while (c.getSuperclass() != Object.class) c = c.getSuperclass(); // a subclass's handle would refuse the plain context
        try { // the original call must always be possible: the redirect only matched because this method exists
            fallCost = l.findStatic(Class.forName(FALL_CLASS, false, r.getClassLoader()), "a",
                    MethodType.methodType(boolean.class, c, int.class, int.class, int.class, double.class, BlockState.class, r))
                    .asType(MethodType.methodType(boolean.class, Object.class, int.class, int.class, int.class, double.class, BlockState.class, Object.class));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Baritone's fall cost not found", e);
        }
        String version = net.neoforged.fml.ModList.get().getModContainerById(dev.joost.autowalk.backend.BaritoneLoader.MOD_ID)
                .map(m -> m.getModInfo().getVersion().toString()).orElse("?");
        if (!"1.11.3".equals(version)) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("Baritone water-fall rule off: obfuscated names are known for 1.11.3, not {}", version);
            api = -1;
            return;
        }
        try {
            resY = l.findGetter(r, "b", int.class).asType(MethodType.methodType(int.class, Object.class));
            resCost = l.findGetter(r, "a", double.class).asType(MethodType.methodType(double.class, Object.class));
            setCost = l.findSetter(r, "a", double.class).asType(MethodType.methodType(void.class, Object.class, double.class));
            ctxGet = l.findVirtual(c, "a", MethodType.methodType(BlockState.class, int.class, int.class, int.class))
                    .asType(MethodType.methodType(BlockState.class, Object.class, int.class, int.class, int.class));
            api = 1;
        } catch (ReflectiveOperationException | RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("Baritone water-fall rule off: {}", e.toString());
            api = -1;
        }
    }
}
