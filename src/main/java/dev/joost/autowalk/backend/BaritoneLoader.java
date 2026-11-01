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

    /** The jar players should install: Baritone's own name for "other mods may use it" (only the internals are obfuscated). */
    public static final String API_JAR = "baritone-api-neoforge-1.11.3.jar";

    private static Boolean usable;

    /** Baritone is installed AND its API can be used. */
    public static boolean available() {
        if (usable == null) usable = installed() && apiVisible();
        return usable;
    }

    /** Baritone is loaded at all (any of its jars). */
    public static boolean installed() {
        return ModList.get().isLoaded(MOD_ID);
    }

    /**
     * Installed but unusable: the "standalone" jar (the one Baritone's own instructions point most players to) obfuscates
     * {@code baritone.api} too, so no other mod can call it. Touching {@link BaritoneSession} then would throw NoClassDefFoundError.
     */
    public static boolean wrongJar() {
        return installed() && !available();
    }

    private static boolean apiVisible() {
        try {
            Class.forName("baritone.api.BaritoneAPI", false, BaritoneLoader.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("Baritone is installed but its API is not visible (standalone jar?): install {}", API_JAR);
            return false;
        }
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
