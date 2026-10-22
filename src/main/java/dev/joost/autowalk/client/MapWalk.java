package dev.joost.autowalk.client;

import dev.joost.autowalk.core.Pos;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * "Autowalk here" from a world map's right-click menu (Xaero's World Map, JourneyMap). The maps give a block x/z (a y only if the map
 * knows the surface), so the goal is any height; a point in another dimension than the player's is refused with a notice.
 */
public final class MapWalk {
    private MapWalk() {}

    /** Menu label key (lang file). */
    public static final String LABEL = "autowalk.map.walk_here";
    /** How many map menus got our item, and what choosing the last one would do (tests: proves the hook ran inside the real map screen). */
    public static int offered;
    public static java.util.function.Consumer<net.minecraft.core.BlockPos> lastOffered;

    public static String label() {
        return Component.translatable(LABEL).getString();
    }

    /** Walk to block (x, z) seen on a map of {@code dim} (null = assume the player's dimension). Called from the map's menu on the render thread. */
    public static void walkTo(int x, int z, ResourceKey<Level> dim, String map) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (dim != null && !dim.equals(mc.level.dimension())) {
            AutowalkClient.notice("That spot is in another dimension");
            return;
        }
        mc.setScreen(null); // close the map: the walk (and its camera) should be visible
        AutowalkClient.start(Pos.anyY(x, z), 1);
        AutowalkClient.notice("Walking to " + x + ", " + z);
        org.slf4j.LoggerFactory.getLogger("autowalk").info("map walk ({}): {}, {}", map, x, z);
    }
}
