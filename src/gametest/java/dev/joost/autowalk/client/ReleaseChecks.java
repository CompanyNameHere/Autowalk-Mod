package dev.joost.autowalk.client;

import dev.joost.autowalk.core.Pos;
import dev.joost.autowalk.verify.VerifyReport;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Real-client release regressions, after the homes/UI checks; never included in the distribution jar. */
public final class ReleaseChecks {
    private record Toggle(String command, BooleanSupplier value) {}
    private static final List<Toggle> TOGGLES = List.of(
            new Toggle("autoeat", () -> AutowalkConfig.autoEat),
            new Toggle("autoboat", () -> AutowalkConfig.autoBoat),
            new Toggle("autobed", () -> AutowalkConfig.autoBed),
            new Toggle("autoarmor", () -> AutowalkConfig.autoArmor),
            new Toggle("avoid", () -> AutowalkConfig.avoidMonsters),
            new Toggle("fightback", () -> AutowalkConfig.fightBack),
            new Toggle("follow", () -> AutowalkConfig.follow),
            new Toggle("eta", () -> AutowalkConfig.eta),
            new Toggle("fast", () -> AutowalkConfig.fast),
            new Toggle("parkour", () -> AutowalkConfig.parkour),
            new Toggle("hunt", () -> AutowalkConfig.hunt),
            new Toggle("shield", () -> AutowalkConfig.autoShield),
            new Toggle("savefood", () -> AutowalkConfig.saveFood),
            new Toggle("route", () -> AutowalkConfig.showRoute),
            new Toggle("keycancel", () -> AutowalkConfig.keyCancel),
            new Toggle("debug", () -> AutowalkConfig.debug),
            new Toggle("cinematic", () -> AutowalkConfig.cinematic));
    private static int ticks, failures;
    private static CameraType camera;
    private static boolean bob, follow;
    private static boolean hunted;
    private static Pos relativeGoal;

    private ReleaseChecks() {}
    public static int failures() { return failures; }

    private static void check(String name, boolean ok) {
        if (!ok) failures++;
        VerifyReport.append("client", VerifyReport.json("client", "release:" + name, ok, ok ? "OK" : "FAILED",
                0, 0, 0, 0, 0, 0, 0, 0, ok ? "" : "release regression failed"));
    }

    private static void command(Minecraft mc, String command) {
        mc.player.connection.sendCommand("autowalk " + command);
    }

    public static boolean tick(Minecraft mc) {
        int t = ticks++;
        if (t < TOGGLES.size() * 12) {
            Toggle toggle = TOGGLES.get(t / 12);
            switch (t % 12) {
                case 0 -> command(mc, toggle.command + " on");
                case 3 -> check(toggle.command + "_on", toggle.value.getAsBoolean());
                case 4 -> command(mc, toggle.command + " off");
                case 7 -> check(toggle.command + "_off", !toggle.value.getAsBoolean());
                case 8 -> command(mc, toggle.command); // bare command also toggles
                case 11 -> check(toggle.command + "_toggle", toggle.value.getAsBoolean());
                default -> { }
            }
            return false;
        }
        t -= TOGGLES.size() * 12;
        if (t < 300) {
            if (t == 0) {
                AutowalkClient.stop();
                AutowalkConfig.cinematic = false;
                AutowalkConfig.hunt = true;
                AutowalkConfig.autoBed = false;
                AutowalkConfig.parkour = false;
                AutowalkConfig.backend = AutowalkConfig.Backend.OWN;
                mc.getSingleplayerServer().execute(() -> {
                    var server = mc.getSingleplayerServer();
                    var sp = server.getPlayerList().getPlayers().getFirst();
                    sp.getInventory().clearContent();
                    sp.getInventory().setItem(25, new ItemStack(Items.DIAMOND_SWORD));
                    var chicken = net.minecraft.world.entity.EntityType.CHICKEN.spawn(server.overworld(),
                            sp.blockPosition().offset(2, 0, 0), net.minecraft.world.entity.MobSpawnType.COMMAND);
                    if (chicken != null) {
                        chicken.setNoAi(true);
                        chicken.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(20);
                        chicken.setHealth(20);
                    }
                });
            }
            if (t == 25) AutowalkClient.start(Pos.anyY(mc.player.getBlockX() + 500, mc.player.getBlockZ()), 1);
            hunted |= AutoFight.hunting() || AutoFight.active();
            if (t == 40) AutowalkConfig.hunt = false;
            if (t == 45) {
                check("hunt_off_cancels_target", !AutoFight.hunting() && !AutoFight.active());
                AutowalkConfig.hunt = true;
            }
            if (t == 295) {
                check("hunt_engaged", hunted);
                check("hunt_collected_food", mc.player.getInventory().contains(new ItemStack(Items.CHICKEN)));
                AutowalkClient.stop();
                check("stop_clears_hunt", !AutoFight.hunting() && !AutoFight.collecting() && !AutoFight.active());
                AutowalkConfig.hunt = false;
            }
            return false;
        }
        t -= 300;
        switch (t) {
            case 0 -> {
                AutowalkClient.stop();
                command(mc, "debug off");
                command(mc, "cinematic off");
                command(mc, "autobed off");
                command(mc, "hunt off");
                command(mc, "parkour off");
                command(mc, "autoeat at 12");
                command(mc, "autoboat min 80");
                command(mc, "lookahead 16");
                command(mc, "mousecancel 600");
                command(mc, "shotlength 2");
                command(mc, "cinematic target nearby");
                command(mc, "animals ignore minecraft:cow");
                command(mc, "backend own");
                command(mc, "shots fixed_side 37");
                if (dev.joost.autowalk.backend.BaritoneLoader.available()) {
                    command(mc, "setting search sprint");
                    command(mc, "setting get allowSprint");
                    command(mc, "setting set allowSprint false");
                }
            }
            case 5 -> {
                check("numeric_commands", AutowalkConfig.autoEatAt == 12 && AutowalkConfig.autoBoatMin == 80
                        && AutowalkConfig.lookAheadNodes == 16 && AutowalkConfig.mouseCancelPx == 600 && AutowalkConfig.shotLength == 2);
                check("target_command", AutowalkConfig.cinematicTarget == AutowalkConfig.CinematicTarget.NEARBY);
                check("animals_ignore", AutowalkConfig.ignoredMobs.contains("minecraft:cow"));
                check("backend_command", AutowalkConfig.backend == AutowalkConfig.Backend.OWN);
                check("shot_weight_command", dev.joost.autowalk.cinematic.ShotType.FIXED_SIDE.weight == 37);
                command(mc, "shots reset");
                if (dev.joost.autowalk.backend.BaritoneLoader.available()) {
                    check("baritone_setting_set", !baritone.api.BaritoneAPI.getSettings().allowSprint.value);
                    command(mc, "setting reset allowSprint");
                }
                command(mc, "animals film minecraft:cow");
                mc.getSingleplayerServer().execute(() -> {
                    var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
                    sp.getInventory().clearContent();
                    sp.getInventory().setItem(20, new ItemStack(Items.IRON_CHESTPLATE));
                    sp.getInventory().setItem(21, new ItemStack(Items.DIAMOND_CHESTPLATE));
                    sp.getInventory().setItem(22, new ItemStack(Items.SHIELD));
                    sp.getInventory().setItem(0, new ItemStack(Items.STICK));
                    sp.getInventory().selected = 0;
                });
            }
            case 10 -> {
                check("shot_weight_reset", dev.joost.autowalk.cinematic.ShotType.FIXED_SIDE.weight == dev.joost.autowalk.cinematic.ShotType.FIXED_SIDE.defaultWeight);
                if (dev.joost.autowalk.backend.BaritoneLoader.available()) {
                    check("baritone_setting_reset", baritone.api.BaritoneAPI.getSettings().allowSprint.value);
                }
                command(mc, "goto 100 -30 70");
            }
            case 13 -> {
                check("goto_exact_y_last", AutowalkClient.session() != null && AutowalkClient.session().goal().equals(new Pos(100, 70, -30)));
                command(mc, "stop");
                relativeGoal = Pos.anyY(mc.player.getBlockX() + 40, mc.player.getBlockZ() - 20);
                command(mc, "goto ~40 ~-20");
            }
            case 15 -> {
                check("goto_relative_xz", AutowalkClient.session() != null && AutowalkClient.session().goal().equals(relativeGoal));
                check("animals_film", !AutowalkConfig.ignoredMobs.contains("minecraft:cow"));
                AutowalkClient.start(Pos.anyY(mc.player.getBlockX() + 500, mc.player.getBlockZ()), 1);
            }
            case 70 -> {
                check("armor_best_piece", mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE));
                check("shield_equipped", mc.player.getOffhandItem().is(Items.SHIELD));
                check("inventory_cursor_empty", mc.player.containerMenu.getCarried().isEmpty());
                mc.options.keyUp.setDown(true);
            }
            case 73 -> {
                check("manual_key_cancels", AutowalkClient.session() == null);
                mc.options.keyUp.setDown(false);
                camera = mc.options.getCameraType();
                bob = mc.options.bobView().get();
                follow = AutowalkConfig.follow;
                command(mc, "cinematic on");
                AutowalkClient.start(Pos.anyY(mc.player.getBlockX() + 500, mc.player.getBlockZ()), 1);
            }
            case 83 -> {
                check("cinematic_starts", CinematicCamera.active() && CinematicCamera.pose() != null);
                command(mc, "stop");
            }
            case 86 -> {
                check("stop_releases_all_effects", AutowalkClient.session() == null && !AutowalkClient.postWalkEffectsActive());
                check("camera_restored", mc.options.getCameraType() == camera && mc.options.bobView().get() == bob && AutowalkConfig.follow == follow);
                AutowalkClient.start(Pos.anyY(mc.player.getBlockX() + 500, mc.player.getBlockZ()), 1);
            }
            case 96 -> {
                // Post the same event used by portals, before the old client level is replaced.
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.level.LevelEvent.Unload(mc.level));
                check("level_unload_cancels", AutowalkClient.session() == null && !CinematicCamera.active());
                AutowalkClient.start(Pos.anyY(mc.player.getBlockX() + 500, mc.player.getBlockZ()), 1);
            }
            case 106 -> {
                mc.getSingleplayerServer().execute(() -> mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst().kill());
            }
            case 125 -> {
                check("death_cancels", AutowalkClient.session() == null && !CinematicCamera.active());
                mc.player.respawn();
            }
            case 155 -> {
                mc.setScreen(null);
                AutowalkClient.start(Pos.anyY(mc.player.getBlockX() + 500, mc.player.getBlockZ()), 1);
            }
            case 165 -> {
                mc.level.disconnect();
                mc.disconnect(new TitleScreen());
            }
            case 175 -> {
                check("disconnect_cancels", mc.level == null && AutowalkClient.session() == null && !AutowalkClient.postWalkEffectsActive());
                check("disconnect_restores_camera", mc.options.getCameraType() == camera && mc.options.bobView().get() == bob && AutowalkConfig.follow == follow);
                return true;
            }
            default -> { }
        }
        return false;
    }
}
