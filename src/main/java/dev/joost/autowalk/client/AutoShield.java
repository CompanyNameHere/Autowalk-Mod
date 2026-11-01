package dev.joost.autowalk.client;

import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Drowned;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * A shield raised only for the moment a shot or a blast is coming. Holding one up all the time slows walking to 21% (measured), so it is
 * raised when a skeleton, stray or pillager with a clear view is drawing at us, when an arrow is in flight toward us, or when a creeper close by
 * is fusing - but only while the walker cannot simply walk on (in water, climbing, or crawling; see {@link #SLOW}) - and lowered again a few
 * ticks after the threat is gone. A shield only blocks what comes from in front, so while it is up the view
 * turns to the threat; the walk itself keeps going (Baritone steers by its own free look). The shield must be in the off hand (the walk start
 * moves one there if the off hand is empty). {@code /autowalk shield on|off}, Travel tab.
 */
final class AutoShield {
    private AutoShield() {}

    static final double SHOOTER_RANGE = 24, ARROW_RANGE = 16, CREEPER_RANGE = 7;
    /** Ticks the shield stays up after the last threat: an arrow released at the end of a draw still has to arrive. */
    static final int HOLD = 8;
    /**
     * A skeleton lets go at 20 ticks of drawing and a shield only blocks from 5 ticks after it is raised: raise it 12 ticks into a draw, not
     * at the start. (Raising at the start kept a walker at 20% speed for most of every shot: in the sandbox that made it the easy target,
     * 6 of 7 arrows hit and it died.)
     */
    static final int DRAW_RAISE = 12;

    /**
     * Arrows are only blocked when the walker cannot simply walk on: swimming, climbing, or crawling (real speed under this, blocks/tick, over
     * the last second). In open ground a raised shield (20% speed, and a turn toward the shooter) cost more than it saved: skeleton sandbox,
     * 24 trials each, shield 8 hits of 357 arrows in 698 ticks on average, none 5 of 66 in 417 ticks. Creeper blasts are always blocked.
     */
    static final double SLOW = 0.12;
    private static final double[] speeds = new double[20];
    private static int speedIdx;
    private static double lastX = Double.NaN, lastZ;

    private static boolean up;
    private static int quiet;
    private static Entity threat;
    static int raises;

    static boolean active() {
        return up;
    }

    static void reset() {
        if (up) lower(Minecraft.getInstance());
        java.util.Arrays.fill(speeds, 0.3);
        lastX = Double.NaN;
        threat = null;
        raises = 0;
    }

    private static boolean hasShield(LocalPlayer p) {
        return p.getOffhandItem().is(Items.SHIELD);
    }

    /** The walk starts: a shield in the pack goes to an empty off hand. */
    static void prepare(Minecraft mc, LocalPlayer p) {
        if (!AutowalkConfig.autoShield || hasShield(p) || !p.getOffhandItem().isEmpty() || mc.gameMode == null) return;
        for (int i = 0; i < 36; i++) {
            if (!p.getInventory().getItem(i).is(Items.SHIELD)) continue;
            int from = i < 9 ? 36 + i : i, id = p.inventoryMenu.containerId;
            mc.gameMode.handleInventoryMouseClick(id, from, 40, net.minecraft.world.inventory.ClickType.SWAP, p); // button 40 = the off-hand slot
            AutowalkClient.debugLine("auto-shield: shield to the off hand");
            return;
        }
    }

    /** What to block right now, or null. */
    private static Entity findThreat(Minecraft mc, LocalPlayer p) {
        var level = mc.level;
        // a creeper about to go off, close by: the blast is up to 22 damage, a raised shield takes it all
        Creeper c = level.getEntitiesOfClass(Creeper.class, p.getBoundingBox().inflate(CREEPER_RANGE),
                e -> e.isAlive() && e.getSwelling(1f) > 0 && e.distanceTo(p) <= CREEPER_RANGE).stream().min(Comparator.comparingDouble(p::distanceTo)).orElse(null);
        if (c != null) return c;
        // an arrow in flight that will pass within ~1.5 blocks of us
        for (AbstractArrow a : level.getEntitiesOfClass(AbstractArrow.class, p.getBoundingBox().inflate(ARROW_RANGE))) {
            if (a.getOwner() == p || a.onGround() || a.getDeltaMovement().lengthSqr() < 0.05) continue;
            Vec3 v = a.getDeltaMovement(), rel = p.getBoundingBox().getCenter().subtract(a.position());
            double t = rel.dot(v) / v.lengthSqr();
            if (t <= 0 || t > 20) continue; // flying away, or far off
            if (rel.subtract(v.scale(t)).length() < 1.5) return a.getOwner() != null && a.getOwner().distanceTo(p) < 40 ? a.getOwner() : a;
        }
        // a shooter drawing at us with a clear view
        // a drowned winding up a trident throw (a trident is ~8 damage to an unarmored walker: worth the shield every time)
        Entity trident = tridentThrower(mc, p);
        if (trident != null) return trident;
        return level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(SHOOTER_RANGE, 10, SHOOTER_RANGE),
                e -> (e instanceof AbstractSkeleton || e instanceof Pillager) && e.isAlive() && e.isUsingItem() && e.getTicksUsingItem() >= DRAW_RAISE
                        && e.distanceTo(p) <= SHOOTER_RANGE && e.hasLineOfSight(p))
                .stream().min(Comparator.comparingDouble(p::distanceTo)).orElse(null);
    }

    /** A drowned with a trident in hand, winding up a throw with a clear view of us (three throws killed a walker from full health on the coast). */
    static Drowned tridentThrower(Minecraft mc, LocalPlayer p) {
        return mc.level.getEntitiesOfClass(Drowned.class, p.getBoundingBox().inflate(SHOOTER_RANGE, 10, SHOOTER_RANGE),
                e -> e.isAlive() && e.isUsingItem() && e.getMainHandItem().is(Items.TRIDENT) && e.distanceTo(p) <= SHOOTER_RANGE && e.hasLineOfSight(p))
                .stream().min(Comparator.comparingDouble(p::distanceTo)).orElse(null);
    }

    /** A shooter with a clear view that has started drawing at us (any time into the draw), or null. */
    private static Entity drawingAt(Minecraft mc, LocalPlayer p) {
        return mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(SHOOTER_RANGE, 10, SHOOTER_RANGE),
                e -> (e instanceof AbstractSkeleton || e instanceof Pillager) && e.isAlive() && e.isUsingItem() && e.distanceTo(p) <= SHOOTER_RANGE && e.hasLineOfSight(p))
                .stream().min(Comparator.comparingDouble(p::distanceTo)).orElse(null);
    }

    /** True when the walker cannot outrun a shot: in water, on a ladder/vine, or barely moving for the last second. */
    private static boolean vulnerable(LocalPlayer p) {
        if (p.isInWater() || p.onClimbable()) return true;
        if (p.getHealth() < 12) return true; // wounded: every hit counts now, block even in open ground
        double sum = 0;
        for (double v : speeds) sum += v;
        return sum / speeds.length < SLOW;
    }

    /** Called every client tick while walking. */
    static void tick(Minecraft mc, LocalPlayer p) {
        speeds[speedIdx++ % speeds.length] = Double.isNaN(lastX) ? 0.3 : Math.hypot(p.getX() - lastX, p.getZ() - lastZ);
        lastX = p.getX();
        lastZ = p.getZ();
        if (!AutowalkConfig.autoShield || mc.gameMode == null || mc.screen != null || !hasShield(p) || AutoEat.busy() || p.isPassenger()) {
            if (up) lower(mc);
            return;
        }
        Entity found = findThreat(mc, p);
        // Walking on beats blocking (see SLOW), for creepers too: a walker that keeps going is gone before the fuse ends (0 hits in 24 creeper
        // sandbox trials with or without a shield), while stopping to block let one blow up on the route and leave a crater the path-finder gave up on.
        boolean pointBlank = found instanceof Creeper && found.distanceTo(p) <= 4; // a blast from here is ~20: too close to walk away from it
        final Entity t = found != null && !(found instanceof Drowned) && !pointBlank && !vulnerable(p) && !up ? null : found;
        boolean human = AutowalkClient.humanLook();
        if (t == null && human && vulnerable(p)) { // a shooter that has only just started to draw: look at it already (the turn takes a moment), raise later
            Entity drawing = drawingAt(mc, p);
            if (drawing != null) AutowalkClient.lookAt(p, drawing.getBoundingBox().getCenter());
        }
        if (t != null) {
            threat = t;
            quiet = 0;
            if (human) AutowalkClient.lookAt(p, t.getBoundingBox().getCenter());
            // the shield blocks only what is in front: raising it while still facing away just slows the walk (an arrow in flight or a
            // fusing creeper: raise anyway, it may still turn in time)
            boolean urgent = t instanceof Creeper || t instanceof AbstractArrow || mc.level.getEntitiesOfClass(AbstractArrow.class, p.getBoundingBox().inflate(ARROW_RANGE)).stream().anyMatch(a -> !a.onGround() && a.getOwner() == t);
            if (!up && (!human || urgent || AutowalkClient.facing(p, 70))) raise(mc, p);
        } else if (up && ++quiet > HOLD) {
            lower(mc);
            return;
        }
        if (up && threat != null && threat.isAlive()) {
            if (AutowalkClient.humanLook()) AutowalkClient.lookAt(p, threat.getBoundingBox().getCenter());
            else face(p, threat);
        }
        if (up && !p.isUsingItem()) mc.gameMode.useItem(p, InteractionHand.OFF_HAND); // vanilla let go (a swing, a screen): pick it up again
    }

    private static void raise(Minecraft mc, LocalPlayer p) {
        up = true;
        raises++;
        if (threat != null && !AutowalkClient.humanLook()) face(p, threat);
        mc.gameMode.useItem(p, InteractionHand.OFF_HAND);
        mc.options.keyUse.setDown(true); // vanilla lowers the shield the moment use is not held
        AutowalkClient.debugLine("auto-shield: up (" + threat.getName().getString() + " " + String.format(java.util.Locale.ROOT, "%.0f", threat.distanceTo(p)) + " blocks)");
    }

    private static void lower(Minecraft mc) {
        up = false;
        threat = null;
        mc.options.keyUse.setDown(false);
        if (mc.player != null && mc.gameMode != null && mc.player.isUsingItem() && mc.player.getUsedItemHand() == InteractionHand.OFF_HAND) mc.gameMode.releaseUsingItem(mc.player);
    }

    /**
     * While the shield is up: the server decides what it blocks from the rotation it is sent, and Baritone's free look sends ITS rotation (the
     * walking direction), not the camera's. So the walk is steered with the rotation facing the threat ({@link WalkSession#steer}, as the
     * sprint-jumper does in the air) and the walking keys are worked out relative to it, toward the route a few steps ahead: the walker
     * side-steps along the route with the shield toward the shooter. (Facing only the camera: arrows from the side went straight through.)
     */
    static void movementInput(net.minecraft.client.player.Input in, LocalPlayer p, dev.joost.autowalk.backend.WalkSession s) {
        if (!up || threat == null || !threat.isAlive()) return;
        Vec3 at = threat.getBoundingBox().getCenter();
        float faceYaw = (float) Math.toDegrees(Math.atan2(-(at.x - p.getX()), at.z - p.getZ()));
        float base = s.steer(p, faceYaw);
        double[] ahead = s.pointAhead(p, 3);
        if (ahead == null || Math.hypot(ahead[0] - p.getX(), ahead[2] - p.getZ()) < 0.3) {
            in.forwardImpulse = 0;
            in.leftImpulse = 0;
        } else {
            float routeYaw = (float) Math.toDegrees(Math.atan2(-(ahead[0] - p.getX()), ahead[2] - p.getZ()));
            var c = new dev.joost.autowalk.core.Controls(routeYaw, true, in.jumping, false);
            in.forwardImpulse = c.forwardInput(base);
            in.leftImpulse = c.leftInput(base);
        }
        in.up = in.forwardImpulse > 0.01f;
        in.down = in.forwardImpulse < -0.01f;
        in.left = in.leftImpulse > 0.01f;
        in.right = in.leftImpulse < -0.01f;
    }

    /** The shield covers what is in front: turn the view to the threat too (what the player sees matches what it blocks). */
    private static void face(LocalPlayer p, Entity e) {
        Vec3 at = e.getBoundingBox().getCenter();
        double dx = at.x - p.getX(), dy = at.y - p.getEyeY(), dz = at.z - p.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        p.setYRot(yaw);
        p.yRotO = yaw;
        p.setYHeadRot(yaw);
        p.setXRot(pitch);
        p.xRotO = pitch;
    }
}
