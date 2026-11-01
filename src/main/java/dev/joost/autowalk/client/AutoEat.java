package dev.joost.autowalk.client;

import dev.joost.autowalk.core.FoodChoice;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Auto-eat while autowalking: when the hunger bar drops to {@link AutowalkConfig#autoEatAt} (or you are hurt and too hungry
 * to heal), it picks the best safe food from the inventory ({@link FoodChoice}), moves it into the hand, eats it, and
 * puts the hotbar back the way it was. Walking carries on meanwhile (slower, as in vanilla).
 */
final class AutoEat {
    private AutoEat() {}

    private static final int EAT_TIMEOUT = 80;
    /** At or below this many half-hearts (10 = five hearts) a golden apple is eaten if there is one. */
    private static final float EMERGENCY_HEALTH = 10f;

    private static boolean eating;
    private static int ticks;
    private static int prevSelected = -1;
    /** Inventory slot the food was swapped in from (it goes back there), or -1 if it was already on the hotbar. */
    private static int swappedFrom = -1;
    private static int swappedInto = -1;
    private static int cooldown;
    private static int lastHurtTick = -1000;
    private static boolean warnedNoFood;
    static String lastAte = "";

    /** True while we are eating (the boat pilot lets go meanwhile: vanilla refuses to eat with busy hands). */
    static boolean busy() {
        return eating;
    }

    /** Our own right-click hold; not user input. */
    static boolean holdingUse() {
        return eating;
    }

    static void tick(Minecraft mc, LocalPlayer p, boolean travelling) {
        if (eating) {
            ticks++;
            if (!travelling || mc.screen != null || (ticks > 4 && !p.isUsingItem()) || ticks > EAT_TIMEOUT) finish(mc, p);
            return;
        }
        if (cooldown > 0) cooldown--;
        if (!AutowalkConfig.autoEat || !travelling || cooldown > 0 || mc.screen != null || p.isUsingItem() || mc.gameMode == null) return;
        if (p.getAbilities().invulnerable) return; // creative / spectator never get hungry
        // Not while the boat is being put out or picked up (the hotbar is busy); rowing is fine, the pilot lets go meanwhile.
        if (AutoBoat.active() && AutoBoat.phase() != AutoBoat.Phase.ROW) return;
        if (AutoBed.active()) return;
        if (JumpAssist.committed()) return; // mid-jump: eating slows the body (a meal started in the air landed a jump a block short)
        if (p.getHealth() <= EMERGENCY_HEALTH) { // badly hurt: a golden apple heals fast (regeneration + absorption), hungry or not
            for (int pass = 0; pass < 2; pass++) {
                for (int slot = 0; slot < 36; slot++) {
                    ItemStack st = p.getInventory().getItem(slot);
                    if (!st.is(pass == 0 ? Items.GOLDEN_APPLE : Items.ENCHANTED_GOLDEN_APPLE)) continue;
                    FoodProperties fp = st.getFoodProperties(p);
                    if (fp == null) continue;
                    cooldown = 10;
                    AutowalkClient.debugLine(String.format("auto-eat: emergency, health %.0f", p.getHealth()));
                    start(mc, p, new FoodChoice.Food(slot, st.getHoverName().getString(), fp.nutrition(), fp.saturation(), false, true));
                    return;
                }
            }
        }
        if (AutoFight.active() || AutoShield.active() || JumpAssist.active()) return; // (only the emergency apple above may interrupt a fight; a raised shield needs the hand)
        if (p.hurtTime > 0 || p.tickCount - lastHurtTick < 60) { // being hit: a meal can wait, and the hands are needed
            if (p.hurtTime > 0) lastHurtTick = p.tickCount;
            return;
        }
        int food = p.getFoodData().getFoodLevel();
        if (!FoodChoice.shouldEat(food, p.getHealth(), p.getMaxHealth(), AutowalkConfig.autoEatAt)) {
            warnedNoFood = false;
            return;
        }
        cooldown = 10;
        var choice = FoodChoice.pick(foods(p), food, food > AutowalkConfig.autoEatAt, p.getHealth() < p.getMaxHealth());
        if (choice.isEmpty()) {
            if (!warnedNoFood && food <= AutowalkConfig.autoEatAt) {
                warnedNoFood = true;
                AutowalkClient.notice("Hungry, but no safe food in your inventory");
            }
            return;
        }
        start(mc, p, choice.get());
    }

    /** Nutrition + saturation of the safe, everyday food carried (what auto-eat would eat), for the sprint budget. */
    static double carriedFood(LocalPlayer p) {
        double sum = 0;
        for (var f : foods(p)) {
            if (f.harmful() || f.precious()) continue;
            sum += (f.nutrition() + f.saturation()) * p.getInventory().getItem(f.slot()).getCount();
        }
        return sum;
    }

    /** Everything edible in the main inventory and hotbar. */
    private static List<FoodChoice.Food> foods(LocalPlayer p) {
        var inv = p.getInventory();
        List<FoodChoice.Food> out = new ArrayList<>();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack st = inv.getItem(slot);
            if (st.isEmpty()) continue;
            FoodProperties fp = st.getFoodProperties(p);
            if (fp == null) continue;
            boolean harmful = st.is(Items.CHORUS_FRUIT) || st.is(Items.SUSPICIOUS_STEW) // teleports / unknown effects
                    || fp.effects().stream().anyMatch(e -> e.probability() > 0 && e.effect().getEffect().value().getCategory() == MobEffectCategory.HARMFUL);
            boolean precious = st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE);
            boolean lastResort = st.is(Items.ROTTEN_FLESH) || st.is(Items.CHICKEN); // only the hunger effect, no damage
            out.add(new FoodChoice.Food(slot, st.getHoverName().getString(), fp.nutrition(), fp.saturation(), harmful, precious, lastResort));
        }
        // Hotbar first, so on equal terms (FoodChoice keeps the first best) nothing needs moving.
        out.sort((a, b) -> Integer.compare(a.slot() < 9 ? 0 : 1, b.slot() < 9 ? 0 : 1));
        return out;
    }

    private static void start(Minecraft mc, LocalPlayer p, FoodChoice.Food f) {
        var inv = p.getInventory();
        prevSelected = inv.selected;
        swappedFrom = -1;
        if (f.slot() < 9) {
            inv.selected = f.slot();
        } else {
            // Swap it into the current hotbar slot (inventory menu slot ids: 9-35 main inventory, button = hotbar index).
            swappedInto = inv.selected;
            mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, f.slot(), swappedInto, ClickType.SWAP, p);
            swappedFrom = f.slot();
        }
        mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        mc.options.keyUse.setDown(true); // vanilla stops eating the moment use is not held
        eating = true;
        ticks = 0;
        lastAte = f.name();
        AutowalkClient.debugLine("auto-eat: " + f.name() + " (hunger " + p.getFoodData().getFoodLevel() + "/20)");
    }

    private static void finish(Minecraft mc, LocalPlayer p) {
        mc.options.keyUse.setDown(false);
        if (p.isUsingItem()) mc.gameMode.releaseUsingItem(p);
        if (swappedFrom >= 0) { // put the hotbar back as it was (the rest of the stack, or the bowl, goes back to its slot)
            mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, swappedFrom, swappedInto, ClickType.SWAP, p);
        }
        if (prevSelected >= 0) p.getInventory().selected = prevSelected;
        eating = false;
        swappedFrom = -1;
        prevSelected = -1;
        cooldown = 20;
    }

    /** Walk cancelled or over: let go of everything right away. */
    static void cancel() {
        Minecraft mc = Minecraft.getInstance();
        if (eating) mc.options.keyUse.setDown(false);
        if (eating && mc.player != null && mc.gameMode != null) finish(mc, mc.player);
        eating = false;
        swappedFrom = swappedInto = prevSelected = -1;
        lastHurtTick = -1000;
        warnedNoFood = false;
    }
}
