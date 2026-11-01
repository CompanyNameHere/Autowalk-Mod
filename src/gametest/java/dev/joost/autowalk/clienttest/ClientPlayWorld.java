package dev.joost.autowalk.clienttest;

import dev.joost.autowalk.Autowalk;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * The "try it yourself" launch (-Dautowalk.playworld=true, the clientPlay run): opens the saved play world, creating it the first
 * time (peaceful survival, cheats on, the seed used throughout testing), then greets you with a short cheat-sheet in chat.
 * Nothing is automated: you drive.
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT)
public final class ClientPlayWorld {
    static final boolean ENABLED = Boolean.getBoolean("autowalk.playworld");
    static final String NAME = "autowalk-play";
    static final long SEED = Long.getLong("autowalk.seed", 20261016L);

    private static boolean started, greeted, respawned;
    private static int greetDelay;

    private ClientPlayWorld() {}

    @SubscribeEvent
    static void onTick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        Minecraft mc = Minecraft.getInstance();
        if (!started && mc.screen instanceof TitleScreen && mc.getOverlay() == null) {
            started = true;
            if (Files.isDirectory(Path.of(mc.gameDirectory.getPath(), "saves", NAME))) {
                mc.createWorldOpenFlows().openWorld(NAME, () -> started = false);
            } else {
                LevelSettings settings = new LevelSettings(NAME, GameType.SURVIVAL, false, Difficulty.PEACEFUL, true,
                        new GameRules(), WorldDataConfiguration.DEFAULT);
                mc.createWorldOpenFlows().createFreshLevel(NAME, settings, new WorldOptions(SEED, true, false),
                        access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.NORMAL)
                                .value().createWorldDimensions(), new TitleScreen());
            }
        }
        // a world saved with the player dead opens on the death screen, where nothing ticks (and -Dautowalk.joincmd never runs): respawn.
        // Only then: a death while playing is the player's to see (respawning at once lost a walker its kit and put it among zombies at spawn).
        if (started && !greeted && mc.screen instanceof net.minecraft.client.gui.screens.DeathScreen && mc.player != null && !respawned) {
            respawned = true;
            mc.player.respawn();
            mc.setScreen(null);
        }
        if (started && !greeted && mc.player != null && mc.level != null && ++greetDelay > 60) {
            greeted = true;
            String[] lines = {
                    "=== Autowalk: try it ===",
                    "/autowalk goto ~500 ~       walk 500 blocks east of here (x z; ~ = relative; add a y to be exact)",
                    "/autowalk goto 1000 -30     walk to x=1000 z=-30",
                    "/autowalk stop              or just press W/A/S/D/Shift, or move the mouse a lot",
                    "/autowalk cinematic on      GTA-style cuts, ETA stays in the corner",
                    "/autowalk debug on          narrate what it is doing",
                    "/autowalk help is not a thing; tab-complete /autowalk to see everything (setting, backend, eta, cinematic...)"};
            for (String l : lines) mc.player.displayClientMessage(Component.literal(l), false);
        }
    }
}
