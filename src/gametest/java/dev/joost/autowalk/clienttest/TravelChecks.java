package dev.joost.autowalk.clienttest;

import dev.joost.autowalk.client.AutowalkClient;
import dev.joost.autowalk.verify.VerifyReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Auto-eat + auto-boat checks shared by the simulated (flat world) and the real-overworld runs: a hungry player with bread,
 * rotten flesh (must never be eaten) and one boat walks across water. Afterwards: ate bread, kept the flesh, hotbar as it was,
 * rode the boat, arrived, the boat is back in the inventory and none was left behind, no damage.
 */
final class TravelChecks {
    static final int BREAD = 5, FLESH = 4;

    private final String name;
    private final List<String> trace = new ArrayList<>(List.of("tick,x,y,z,riding,food,phase"));
    private int ticks, ridingTicks, firstRide = -1;
    private double damage;
    private float lastHealth = -1;
    private int boatEntitiesSeenMax;
    String screenshot;

    TravelChecks(String name) {
        this.name = name;
    }

    /** Server thread: the standard kit. Hotbar slot 0 = rotten flesh (selected), bread and the boat deep in the inventory. */
    static void kit(ServerPlayer sp, int food) {
        var inv = sp.getInventory();
        inv.clearContent();
        inv.setItem(0, new ItemStack(Items.ROTTEN_FLESH, FLESH));
        inv.setItem(20, new ItemStack(Items.BREAD, BREAD));
        inv.setItem(27, new ItemStack(Items.OAK_BOAT, 1));
        inv.selected = 0;
        sp.setHealth(sp.getMaxHealth());
        sp.getFoodData().setFoodLevel(food);
        sp.getFoodData().setSaturation(0);
    }

    /** Every client tick of the walk. */
    void tick(Minecraft mc) {
        var p = mc.player;
        ticks++;
        if (lastHealth < 0) lastHealth = p.getHealth();
        boolean riding = p.getVehicle() instanceof Boat;
        if (riding) {
            ridingTicks++;
            if (firstRide < 0) firstRide = ticks;
        }
        if (firstRide > 0 && ticks == firstRide + 60 && screenshot != null) {
            net.minecraft.client.Screenshot.grab(VerifyReport.dir().toFile(), screenshot, mc.getMainRenderTarget(), c -> { });
        }
        boatEntitiesSeenMax = Math.max(boatEntitiesSeenMax, mc.level.getEntitiesOfClass(Boat.class, p.getBoundingBox().inflate(64)).size());
        float hp = p.getHealth();
        if (hp < lastHealth - 1e-3f) damage += lastHealth - hp;
        lastHealth = hp;
        if (ticks % 5 == 0) {
            var s = AutowalkClient.session();
            trace.add(String.format(Locale.ROOT, "%d,%.2f,%.2f,%.2f,%b,%d,%s", ticks, p.getX(), p.getY(), p.getZ(), riding,
                    p.getFoodData().getFoodLevel(), AutowalkClient.boating() ? "boat" : s == null ? "-" : s.state().name()));
        }
    }

    int ticks() {
        return ticks;
    }

    /** Writes the checks; returns how many failed. {@code arrived} = the walk ended ARRIVED where it should. */
    int report(Minecraft mc, String layer, boolean arrived, String arrivalNote) {
        var p = mc.player;
        var inv = p.getInventory();
        int bread = 0, flesh = 0, boats = 0;
        for (int i = 0; i < 36; i++) {
            var st = inv.getItem(i);
            if (st.is(Items.BREAD)) bread += st.getCount();
            if (st.is(Items.ROTTEN_FLESH)) flesh += st.getCount();
            if (st.getItem() instanceof BoatItem) boats += st.getCount();
        }
        int leftBoats = mc.level.getEntitiesOfClass(Boat.class, p.getBoundingBox().inflate(300)).size();
        int failed = 0;
        failed += check(layer, "autoeat_ate_bread", bread < BREAD, "bread " + bread + ", food " + p.getFoodData().getFoodLevel());
        failed += check(layer, "autoeat_skips_rotten_flesh", flesh == FLESH, "rotten flesh " + flesh);
        failed += check(layer, "autoeat_restores_hotbar", inv.getItem(0).is(Items.ROTTEN_FLESH) && inv.selected == 0,
                "slot0 " + inv.getItem(0) + ", selected " + inv.selected);
        failed += check(layer, "autoboat_rowed", ridingTicks > 60, "rode a boat for " + ridingTicks + " ticks");
        failed += check(layer, "autoboat_arrived", arrived, arrivalNote);
        failed += check(layer, "autoboat_kept_boat", boats == 1 && leftBoats == 0 && boatEntitiesSeenMax <= 1,
                "boats in inventory " + boats + ", left in the world " + leftBoats + ", most boats out at once " + boatEntitiesSeenMax);
        failed += check(layer, "no_damage", damage == 0, String.format(Locale.ROOT, "damage %.1f", damage));
        VerifyReport.trace(layer, name, trace);
        System.out.println("[autowalk-travel] " + name + ": " + ticks + " ticks, rode " + ridingTicks + ", " + (failed == 0 ? "all ok" : failed + " failed"));
        return failed;
    }

    private int check(String layer, String what, boolean ok, String why) {
        VerifyReport.append(layer, VerifyReport.json(layer, name + ":" + what, ok, ok ? "OK" : "FAILED", ticks, 0, 0, 0, 0, damage, 0, 0, ok ? "" : why));
        return ok ? 0 : 1;
    }
}
