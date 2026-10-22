package dev.joost.autowalk.client;

import dev.joost.autowalk.core.Homes;
import dev.joost.autowalk.core.Pos;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.fml.loading.FMLPaths;

/**
 * The player's homes, saved in {@code config/autowalk-homes.tsv}. Everything the GUI does goes through here and through the same
 * methods the {@code /autowalk home ...} commands use, so a command can always do what the screen can.
 */
public final class HomeBook {
    private static Homes homes;
    private static Path fileOverride;

    private HomeBook() {}

    private static Path file() {
        return fileOverride != null ? fileOverride : FMLPaths.CONFIGDIR.get().resolve("autowalk-homes.tsv");
    }

    public static synchronized Homes homes() {
        if (homes == null) homes = Homes.load(file());
        return homes;
    }

    private static void save() {
        try {
            homes().save(file());
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("could not save homes: {}", e.toString());
        }
    }

    static String dimension() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? "minecraft:overworld" : mc.level.dimension().location().toString();
    }

    /** Sets a home. Returns an error message, or null on success (message of success via {@link #lastReplaced}). */
    public static synchronized String set(String name, Integer x, Integer y, Integer z) {
        String bad = Homes.checkName(name);
        if (bad != null) return bad;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null && x == null) return "not in a world";
        int hx = x != null ? x : p.getBlockX(), hz = z != null ? z : p.getBlockZ();
        int hy = y != null ? y : p != null ? p.getBlockY() : 64;
        lastReplaced = homes().set(name, dimension(), hx, hy, hz);
        save();
        return null;
    }

    static boolean lastReplaced;

    public static synchronized boolean remove(String name) {
        boolean gone = homes().remove(name);
        if (gone) save();
        return gone;
    }

    public static synchronized String rename(String from, String to) {
        String bad = Homes.checkName(to);
        if (bad != null) return bad;
        if (!homes().rename(from, to)) return homes().get(from).isEmpty() ? "no home called " + from : "there already is a home called " + to;
        save();
        return null;
    }

    public static synchronized void clear() {
        homes().clear();
        save();
    }

    /** Starts a walk to the named home. Returns an error message, or null when the walk has begun. */
    public static String go(String name) {
        var h = homes().get(name);
        if (h.isEmpty()) return "no home called " + name;
        if (!h.get().dimension().equals(dimension())) return h.get().name() + " is in " + h.get().dimension() + ", not here";
        AutowalkClient.start(h.get().pos(), 1);
        return null;
    }

    /** Test seam. */
    public static void useFile(Path p) {
        fileOverride = p;
        homes = null;
    }

    static String describe(Homes.Home h) {
        return h.name() + "  " + h.x() + ", " + h.y() + ", " + h.z() + (h.dimension().equals(dimension()) ? "" : "  (" + shortDim(h.dimension()) + ")");
    }

    static String shortDim(String d) {
        return d.startsWith("minecraft:") ? d.substring(10) : d;
    }

    /** Distance in blocks from the player to a home, or -1 when it's in another dimension / no player. */
    static int distance(Homes.Home h) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !h.dimension().equals(dimension())) return -1;
        return (int) Math.round(Math.hypot(p.getX() - h.x() - 0.5, p.getZ() - h.z() - 0.5));
    }

    static Pos pos(Homes.Home h) {
        return h.pos();
    }
}
