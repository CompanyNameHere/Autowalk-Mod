package dev.joost.autowalk.client;

import dev.joost.autowalk.Autowalk;
import dev.joost.autowalk.cinematic.ShotDirector;
import dev.joost.autowalk.cinematic.ShotType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

/**
 * Developer readout (Advanced > Developer mode > Shot readout, {@code /autowalk dev}): what the movie camera is doing right now, for tuning the
 * shot choice. Top-left, small: the shot and its share of cuts in this biome, how long it has been on and is meant to last, how it was chosen,
 * camera distance / lens / how much of the walker is in sight, why the last shot ended, and the running totals. Shown in every shot, the
 * clean first-person one included.
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DevHud {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Autowalk.MOD_ID, "dev");

    private DevHud() {}

    /** The readout is on screen (the movie camera keeps its layer and the GUI pass). */
    public static boolean shown() {
        return AutowalkConfig.devMode && AutowalkConfig.devOverlay;
    }

    @SubscribeEvent
    static void register(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ID, (g, d) -> {
            if (shown()) g.drawManaged(() -> render(g, d));
        });
    }

    private static void render(GuiGraphics g, DeltaTracker d) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui && !CinematicCamera.active()) return;
        List<String> lines = lines();
        int w = 0;
        for (String l : lines) w = Math.max(w, mc.font.width(l));
        int x = 4, y = 4, h = lines.size() * 10 + 4;
        g.fill(x - 2, y - 2, x + w + 4, y + h - 2, 0x90000000);
        for (int i = 0; i < lines.size(); i++) g.drawString(mc.font, lines.get(i), x + 1, y + 1 + i * 10, i == 0 ? 0xFFFFD55A : 0xFFE0E0E0, false);
    }

    static List<String> lines() {
        List<String> out = new ArrayList<>();
        ShotDirector dir = CinematicCamera.director();
        if (!CinematicCamera.active() || dir == null || CinematicCamera.pose() == null) {
            out.add("Movie camera: " + (AutowalkConfig.cinematic ? "waiting for a walk" : "off"));
            out.add("shot length x" + fmt(AutowalkConfig.shotLength, 1) + ", films " + AutowalkConfig.cinematicTarget.name().toLowerCase());
            return out;
        }
        ShotType shot = CinematicCamera.pose().shot();
        var biome = dir.biome();
        out.add(shot + "  " + (shot.fixed ? "planted" : "following") + "  " + fmt(ShotType.percent(shot, biome), 1) + "% of cuts here (weight "
                + fmt(shot.weight, 1) + ", x" + fmt(shot.factor(biome), 2) + " in " + biome + ")");
        out.add("on screen " + fmt(dir.shotElapsed(), 1) + " s of " + fmt(dir.shotDuration(), 1) + " s   cut #" + dir.cuts()
                + (dir.holding() ? "   HOLD (closing orbit)" : ""));
        out.add("chosen: " + (dir.pickNote().isEmpty() ? "-" : dir.pickNote()) + "  (" + dir.lastAttempts() + " tries)");
        out.add("camera " + fmt(dir.cameraDistance(), 0) + " blocks, lens " + fmt(dir.fov(), 0) + " deg, walker in sight "
                + fmt(100 * dir.walkerVisibility(), 0) + "%, sway " + fmt(shot.sway(), 2));
        out.add("last cut: " + (dir.lastCutWhy().isEmpty() ? "-" : dir.lastCutWhy()));
        double filmed = dir.plantedTime() + dir.followTime();
        if (filmed > 0) out.add(String.format(Locale.ROOT, "screen time: planted %.0f%%, B-roll %.0f%% (B-roll budget 25%%)",
                100 * dir.plantedTime() / filmed, 100 * dir.followTime() / filmed));
        var stats = CinematicCamera.stats();
        if (stats != null && stats.seconds() > 0) {
            out.add(String.format(Locale.ROOT, "so far: %.1f cuts/min, walker hidden %.0f%%, out of frame %.0f%%", dir.cuts() / (stats.seconds() / 60.0),
                    100 * stats.occludedFraction(), 100 * stats.offscreenFraction()));
        }
        var counts = new ArrayList<>(dir.shotCounts().entrySet());
        counts.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder used = new StringBuilder("used: ");
        for (int i = 0; i < Math.min(5, counts.size()); i++) used.append(i == 0 ? "" : ", ").append(counts.get(i).getKey()).append(' ').append(counts.get(i).getValue());
        if (!counts.isEmpty()) out.add(used.toString());
        return out;
    }

    private static String fmt(double v, int digits) {
        return String.format(Locale.ROOT, "%." + digits + "f", v);
    }
}
