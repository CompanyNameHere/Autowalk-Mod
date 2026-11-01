package dev.joost.autowalk.client;

import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Evoker;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.entity.monster.Illusioner;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;

/**
 * Hitting back. Routing around monsters (Baritone's mob avoidance) is the first defence, but a monster that is already on top of the walker
 * keeps hitting while the path wiggles round it (a night walk in the wild died that way). So when a melee monster is within reach: stop,
 * face it and swing at full charge (with the best sword or axe in the pack) until it is gone, then carry on. Creepers are never fought
 * (they explode whatever you do) and neither are neutral creatures nor shooters; those are left to the route planner. With a shooter within
 * 24 blocks it does not stop at all (standing still in a skeleton's sights killed a long walk).
 */
final class AutoFight {
    private AutoFight() {}

    private static LivingEntity target;
    private static int fightTicks, calm, cooldown;
    private static int swappedFrom = -1, swappedInto = -1, prevSelected = -1;
    private static final double REACH = 3.0;
    private static final int GIVE_UP_TICKS = 240, COOLDOWN_TICKS = 100;

    static boolean active() {
        return target != null;
    }

    /** What it is fighting, or null. */
    static LivingEntity target() {
        return target;
    }

    /** Guarding the arrival spot ({@link ArrivalGuard}): nowhere to walk on to, so a pack or a shooter about is no reason not to fight, and no hunting. */
    static boolean guarding;

    /** A creeper close by, or one already fusing: get away from it now, and never stand still (see {@link #tick}). */
    private static int panicTicks;
    private static float panicHeading;

    private static Creeper creeperNear(Minecraft mc, LocalPlayer p, double r) {
        Creeper best = null;
        for (Creeper c : mc.level.getEntitiesOfClass(Creeper.class, p.getBoundingBox().inflate(r, 4, r), Creeper::isAlive)) {
            if (best == null || p.distanceTo(c) < p.distanceTo(best)) best = c;
        }
        return best;
    }

    static void reset() {
        end();
        cooldown = 0;
        prey = null;
        loot = null;
        huntTicks = collectTicks = 0;
    }

    /** Shooters: standing still to fight anything while one of these is about just gets you shot. */
    private static boolean shooter(LivingEntity e) {
        return e instanceof AbstractSkeleton || e instanceof Pillager || e instanceof Witch || e instanceof Blaze || e instanceof Ghast
                || e instanceof Illusioner || e instanceof Evoker || e instanceof Guardian
                || (e instanceof net.minecraft.world.entity.monster.Drowned d && d.getMainHandItem().is(net.minecraft.world.item.Items.TRIDENT));
    }

    /** A shooter that stands on the ground within a walk: the arrival guard goes and hits it rather than stand in its sights (a skeleton
     * 6-11 blocks off shot a guard dead through 11 shield raises). Not blazes, ghasts or guardians. */
    static boolean chaseable(LivingEntity e) {
        return shooter(e) && !(e instanceof Blaze || e instanceof Ghast || e instanceof Guardian) && e.isAlive() && !e.isInvisible();
    }

    private static boolean fightable(LivingEntity e) {
        if (!(e instanceof Enemy) || e instanceof Creeper || e instanceof EnderMan || (shooter(e) && !(guarding && chaseable(e)))) return false;
        if (e instanceof ZombifiedPiglin z && !z.isAngry()) return false;
        return e.isAlive() && !e.isInvisible();
    }

    /**
     * Whatever hit us in the last two seconds, if it is worth hitting back: neutral animals turn hostile (a polar bear guarding its cub, wolves,
     * bees, an angry llama...) and the client cannot see their anger, only the hit. Not golems or wardens (walking on beats fighting those), not
     * creepers or shooters (same rules as for monsters). {@code AUTOWALK_FIGHT_ATTACKERS=0} switches it off (A/B runs).
     */
    private static LivingEntity attacker(LocalPlayer p) {
        if (NO_ATTACKERS) return null;
        var src = p.getLastDamageSource();
        if (src == null || !(src.getEntity() instanceof LivingEntity e) || e == p || e instanceof net.minecraft.world.entity.player.Player) return null;
        if (e instanceof net.minecraft.world.entity.animal.IronGolem || e instanceof net.minecraft.world.entity.monster.warden.Warden
                || e instanceof Creeper || shooter(e) || !e.isAlive() || e.isInvisible()) return null;
        return e;
    }

    private static final boolean NO_ATTACKERS = "0".equals(System.getenv("AUTOWALK_FIGHT_ATTACKERS"));

    /** Score of a hand-held weapon: swords by their damage, axes a little below (slower), anything else 0. */
    static double weaponScore(ItemStack st) {
        if (st.getItem() instanceof SwordItem s) return 3 + s.getTier().getAttackDamageBonus();
        if (st.getItem() instanceof AxeItem a) return 2.5 + a.getTier().getAttackDamageBonus();
        return 0;
    }

    static void tick(Minecraft mc, LocalPlayer p) {
        if (!AutowalkConfig.hunt && prey != null) {
            if (target == prey) end();
            prey = null;
            huntTicks = 0;
        }
        if ((!AutowalkConfig.fightBack && !AutowalkConfig.avoidMonsters) || mc.gameMode == null || mc.screen != null || p.getAbilities().invulnerable) {
            if (target != null) end();
            return;
        }
        if (p.isInvisible()) { // invisible: mobs barely notice you (detection range ~7%), and hitting one would only wake the neighbourhood
            if (target != null) end();
            return;
        }
        // Creepers: never stand and fight with one near, and run from one that is close or fusing (its blast is 20 damage even in armor).
        Creeper creeper = "0".equals(System.getenv("AUTOWALK_CREEPER")) ? null : creeperNear(mc, p, 8); // (env switch: A/B tests only)
        if (creeper != null) {
            prey = null;
            if (target != null) {
                AutowalkClient.debugLine("creeper near, leaving the fight");
                target = null;
            }
            cooldown = Math.max(cooldown, 30);
            // (No running away: in the creeper sandbox a walker that simply keeps going was hit 0 times in 24 trials, one that panicked 4 times.)
            return;
        }
        if (!AutowalkConfig.fightBack) return; // (the creeper reflex above also belongs to "avoid monsters")
        if (AutoEat.busy()) return; // an emergency apple is being eaten: hands full
        if (cooldown > 0) cooldown--;
        // A pack: standing to fight the first one lets the rest catch up (a 5000-block night walk died to 3-4 zombies after 20 s in one spot).
        // Walk on instead; with monsters close the food budget lets it sprint, and a sprinting walker outpaces zombies.
        int pack = mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(PACK_RANGE), e -> e != p && fightable(e) && p.distanceTo(e) <= PACK_RANGE).size();
        if (pack >= 2 && !guarding) {
            prey = null;
            if (target != null) {
                AutowalkClient.debugLine("more than one coming, walking on");
                target = null;
                cooldown = Math.max(cooldown, 40);
            }
            return;
        }
        if (target != null && !target.isAlive()) collectTicks = COLLECT_TICKS; // killed: see if it dropped food (zombies drop rotten flesh)
        if (target != null && (!target.isAlive() || p.distanceTo(target) > REACH + 2.5)) target = null; // dead, or got away
        if (target == null && collectTicks > 0) {
            collectTicks--;
            loot = mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, p.getBoundingBox().inflate(COLLECT_RANGE, 2, COLLECT_RANGE),
                    i -> i.isAlive() && i.getItem().getFoodProperties(p) != null && !i.getItem().is(net.minecraft.world.item.Items.SPIDER_EYE))
                    .stream().min(Comparator.comparingDouble(p::distanceTo)).orElse(null);
            if (loot == null) collectTicks = 0;
            else return; // walking over to it (movementInput); fights wait a moment
        }
        if (target == null) {
            if (cooldown > 0) {
                restoreIfCalm(p);
                return;
            }
            if (!guarding && !mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(24, 10, 24), e -> e.isAlive() && shooter(e)).isEmpty()) {
                restoreIfCalm(p);
                return; // shooters about: keep moving instead of standing in their sights
            }
            if (!guarding && hunt(mc, p)) return; // short of food: off to an animal (movementInput walks there)
            LivingEntity attacker = attacker(p);
            List<LivingEntity> near = mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(REACH + 1.5),
                    e -> e != p && (fightable(e) || e == attacker) && p.distanceTo(e) <= REACH + e.getBbWidth() / 2);
            if (near.isEmpty()) {
                restoreIfCalm(p);
                return;
            }
            target = near.stream().min(Comparator.comparingDouble(p::distanceTo)).get();
            fightTicks = 0;
            calm = 0;
            AutowalkClient.debugLine("fighting a " + target.getName().getString());
            selectWeapon(mc, p);
        }
        fightTicks++;
        if (fightTicks > GIVE_UP_TICKS && !guarding) { // not getting anywhere: run on, leave it for a bit (a guard has nowhere to run on to)
            AutowalkClient.debugLine("fight is taking too long, walking on");
            target = null;
            cooldown = COOLDOWN_TICKS;
            return;
        }
        // Face it, and hit as soon as the swing is fully charged.
        var at = target.getBoundingBox().getCenter();
        boolean onTarget;
        if (AutowalkClient.humanLook()) { // turn like a person, and swing only once the crosshair is really on it (as a player must)
            AutowalkClient.lookAt(p, at);
            onTarget = mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult h && h.getEntity() == target;
        } else {
            double dx = at.x - p.getX(), dy = at.y - p.getEyeY(), dz = at.z - p.getZ();
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
            p.setYRot(yaw);
            p.yRotO = yaw;
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
            p.xRotO = pitch;
            onTarget = true;
        }
        if (onTarget && p.getAttackStrengthScale(0.5f) >= 1f && p.distanceTo(target) <= REACH + target.getBbWidth() / 2) {
            mc.gameMode.attack(p, target);
            p.swing(InteractionHand.MAIN_HAND);
        }
    }

    /** While fighting the walk stands still (Baritone keeps its plan and picks up again afterwards). */
    /** Monsters within this many blocks that make it a pack (no stopping to fight). */
    static final double PACK_RANGE = 6;

    /** Food a kill dropped within reach of the route: picked up on the way (food decides how far a walk with little of it gets). */
    static final int COLLECT_TICKS = 60;
    static final double COLLECT_RANGE = 6;
    private static int collectTicks;
    private static net.minecraft.world.entity.item.ItemEntity loot;

    // ---- hunting: food decides how far a walk gets (healing costs ~1.5 hunger per health point; the 5-bread kit ran dry at ~3200 blocks
    // and the walker died at 6 health it could not heal). With food short and no monster about, kill a food animal close by and take the meat. ----
    static final double HUNT_RANGE = 12;
    /** Food carried (nutrition + saturation) below which it hunts; ~3 bread. {@code AUTOWALK_HUNT_SHORT} overrides it (tests). */
    static final double CARRIED_SHORT = Double.parseDouble(System.getenv().getOrDefault("AUTOWALK_HUNT_SHORT", "30"));
    private static LivingEntity prey;
    private static int huntTicks;

    private static boolean foodAnimal(LivingEntity e) {
        return e instanceof net.minecraft.world.entity.animal.Cow || e instanceof net.minecraft.world.entity.animal.Pig
                || e instanceof net.minecraft.world.entity.animal.Sheep || e instanceof net.minecraft.world.entity.animal.Chicken
                || e instanceof net.minecraft.world.entity.animal.Rabbit;
    }

    /** True while hunting (walking to the prey); sets {@link #target} once it is in reach. */
    private static boolean hunt(Minecraft mc, LocalPlayer p) {
        boolean monsters = !mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(HUNT_RANGE), e -> e.isAlive() && e instanceof net.minecraft.world.entity.monster.Enemy).isEmpty();
        if (prey != null && (!AutowalkConfig.hunt || !prey.isAlive() || --huntTicks <= 0 || monsters || p.distanceTo(prey) > HUNT_RANGE + 8)) {
            if (!prey.isAlive()) collectTicks = COLLECT_TICKS; // the meat
            prey = null;
            return false;
        }
        if (prey == null) {
            if (!AutowalkConfig.hunt || monsters || p.isInWater() || AutoEat.carriedFood(p) >= CARRIED_SHORT) return false;
            prey = mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(HUNT_RANGE, 4, HUNT_RANGE),
                    e -> e.isAlive() && foodAnimal(e) && !e.isBaby() && p.distanceTo(e) <= HUNT_RANGE && p.hasLineOfSight(e))
                    .stream().min(Comparator.comparingDouble(p::distanceTo)).orElse(null);
            if (prey == null) return false;
            huntTicks = 400;
            AutowalkClient.debugLine("food is short: hunting a " + prey.getName().getString());
        }
        if (p.distanceTo(prey) <= REACH + prey.getBbWidth() / 2 - 0.3) {
            target = prey;
            fightTicks = 0;
            calm = 0;
            selectWeapon(mc, p);
            return false;
        }
        if (AutowalkClient.humanLook()) AutowalkClient.lookAt(p, prey.getBoundingBox().getCenter());
        return true;
    }

    /** Walking over to an animal to hunt it. */
    static boolean hunting() {
        return prey != null && prey.isAlive() && target == null;
    }

    /** Walking over to a dropped piece of food. */
    static boolean collecting() {
        return collectTicks > 0 && loot != null && loot.isAlive() && target == null;
    }

    static void movementInput(Input in, LocalPlayer p) {
        if (collecting() || hunting()) {
            var to = collecting() ? (net.minecraft.world.entity.Entity) loot : prey;
            var c = new dev.joost.autowalk.core.Controls((float) Math.toDegrees(Math.atan2(-(to.getX() - p.getX()), to.getZ() - p.getZ())),
                    true, p.horizontalCollision && p.onGround(), false);
            in.forwardImpulse = c.forwardInput(p.getYRot());
            in.leftImpulse = c.leftInput(p.getYRot());
            in.up = in.forwardImpulse > 0.01f;
            in.down = in.forwardImpulse < -0.01f;
            in.left = in.leftImpulse > 0.01f;
            in.right = in.leftImpulse < -0.01f;
            in.jumping = c.jump();
            return;
        }
        if (panicTicks > 0) { // run straight away from the creeper
            panicTicks--;
            var c = new dev.joost.autowalk.core.Controls(panicHeading, true, p.horizontalCollision && p.onGround(), true);
            float fwd = c.forwardInput(p.getYRot()), left = c.leftInput(p.getYRot());
            in.forwardImpulse = fwd;
            in.leftImpulse = left;
            in.up = fwd > 0.01f;
            in.down = fwd < -0.01f;
            in.left = left > 0.01f;
            in.right = left < -0.01f;
            in.jumping = c.jump();
            if (fwd > 0.5f) p.setSprinting(true);
            return;
        }
        if (target == null) return;
        in.forwardImpulse = 0;
        in.leftImpulse = 0;
        in.up = in.down = in.left = in.right = false;
        in.jumping = false;
    }

    private static void restoreIfCalm(LocalPlayer p) {
        if (swappedFrom < 0 && prevSelected < 0) return;
        if (++calm > 40) restore(Minecraft.getInstance(), p);
    }

    private static void selectWeapon(Minecraft mc, LocalPlayer p) {
        var inv = p.getInventory();
        if (weaponScore(p.getMainHandItem()) > 0) return; // already holding one
        int best = -1;
        double bestScore = 0;
        for (int i = 0; i < 36; i++) {
            double sc = weaponScore(inv.getItem(i));
            if (sc > bestScore) {
                best = i;
                bestScore = sc;
            }
        }
        if (best < 0) return; // fists
        if (prevSelected < 0) prevSelected = inv.selected;
        if (best < 9) {
            inv.selected = best;
        } else {
            swappedInto = inv.selected;
            swappedFrom = best;
            mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, best, swappedInto, ClickType.SWAP, p);
        }
    }

    private static void restore(Minecraft mc, LocalPlayer p) {
        if (mc.gameMode != null && swappedFrom >= 0) {
            mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, swappedFrom, swappedInto, ClickType.SWAP, p);
        }
        if (prevSelected >= 0) p.getInventory().selected = prevSelected;
        swappedFrom = swappedInto = prevSelected = -1;
        calm = 0;
    }

    private static void end() {
        target = null;
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.gameMode != null && (swappedFrom >= 0 || prevSelected >= 0)) restore(mc, mc.player);
        swappedFrom = swappedInto = prevSelected = -1;
        panicTicks = 0;
    }
}
