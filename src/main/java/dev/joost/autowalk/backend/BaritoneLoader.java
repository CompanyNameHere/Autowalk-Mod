package dev.joost.autowalk.backend;

import net.neoforged.fml.ModList;

/**
 * Isolates every reference to Baritone classes: this class only touches {@link BaritoneSession} when Baritone is
 * actually installed, so the mod still loads (using its own planner) without it.
 */
public final class BaritoneLoader {
    /** Baritone's mod id (sic: the jar really says "baritoe"). */
    public static final String MOD_ID = "baritoe";
    private static Boolean apiAvailable;

    private BaritoneLoader() {}

    public static boolean available() {
        if (!ModList.get().isLoaded(MOD_ID)) return false;
        if (apiAvailable == null) {
            try {
                // The official standalone build has the same mod id but obfuscates away this API.
                Class.forName("baritone.api.BaritoneAPI", false, BaritoneLoader.class.getClassLoader());
                apiAvailable = true;
            } catch (ClassNotFoundException | LinkageError e) {
                apiAvailable = false;
                org.slf4j.LoggerFactory.getLogger("autowalk").warn("Baritone is installed without a compatible API; using the built-in pathfinder. Install the unoptimized NeoForge build for Baritone support.");
            }
        }
        return apiAvailable;
    }

    /** The /autowalk setting ... subcommand. Only call when {@link #available()}. */
    public static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack> settingsCommand() {
        return BaritoneSettingsCommand.build();
    }

    /** Baritone's path/goal overlays: shown normally, hidden while the cinematic camera is filming. */
    public static void setOverlays(boolean visible) {
        BaritoneSession.setOverlays(visible);
    }

    /** Whether Baritone may sprint (the food budget switches it off when food is short). */
    public static void setSprint(boolean allowed) {
        BaritoneSession.setSprint(allowed);
    }

    public static WalkSession create(dev.joost.autowalk.core.Pos goal, int radius) {
        return new BaritoneSession(goal, radius);
    }
}
