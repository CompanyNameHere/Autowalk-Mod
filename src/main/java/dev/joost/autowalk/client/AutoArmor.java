package dev.joost.autowalk.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;

/**
 * Wears the best armor in the inventory while walking: armor is what actually cuts the damage when a monster does land a hit.
 * Checked every couple of seconds; one swap at a time, through ordinary inventory clicks (so the server sees nothing unusual).
 */
final class AutoArmor {
    private AutoArmor() {}

    private static int ticks;
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final int[] MENU_SLOT = {5, 6, 7, 8}; // inventory menu: armor slots, head to feet

    static void reset() {
        ticks = 35; // look soon after a walk starts
    }

    /** Armor value of a stack (0 if it is not armor): protection plus half the toughness. */
    static double score(ItemStack st) {
        return st.getItem() instanceof ArmorItem a ? a.getDefense() + 0.5 * a.getToughness() : 0;
    }

    static void tick(Minecraft mc, LocalPlayer p) {
        if (!AutowalkConfig.autoArmor || ++ticks % 40 != 0 || mc.gameMode == null || mc.screen != null) return;
        if (p.getAbilities().invulnerable || !p.containerMenu.getCarried().isEmpty()) return;
        for (int s = 0; s < SLOTS.length; s++) {
            double worn = score(p.getItemBySlot(SLOTS[s]));
            int best = -1;
            double bestScore = worn;
            for (int i = 0; i < 36; i++) {
                ItemStack st = p.getInventory().getItem(i);
                if (st.getItem() instanceof ArmorItem a && a.getEquipmentSlot() == SLOTS[s] && score(st) > bestScore) {
                    best = i;
                    bestScore = score(st);
                }
            }
            if (best < 0) continue;
            int from = best < 9 ? 36 + best : best, id = p.inventoryMenu.containerId;
            mc.gameMode.handleInventoryMouseClick(id, from, 0, ClickType.PICKUP, p);
            mc.gameMode.handleInventoryMouseClick(id, MENU_SLOT[s], 0, ClickType.PICKUP, p);
            if (!p.containerMenu.getCarried().isEmpty()) mc.gameMode.handleInventoryMouseClick(id, from, 0, ClickType.PICKUP, p); // the old piece goes back
            AutowalkClient.debugLine("auto-armor: put on " + p.getItemBySlot(SLOTS[s]).getHoverName().getString());
            return; // one swap per check
        }
    }
}
