package dev.joost.autowalk.client;

import dev.joost.autowalk.core.Pos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;

/**
 * After arriving, until the player takes over: stand guard on the arrival spot. Monsters that come close are fought ({@link AutoFight},
 * which here also takes on a pack and fights with shooters about, since there is nowhere to walk on to), a shooter in sight near the
 * spot is run at and hit (blocking its arrows from one place only delays the end), arrows/blasts are blocked otherwise ({@link AutoShield},
 * which raises readily: a guard stands still), and a creeper close by is backed away from. Once it has been quiet for a
 * couple of seconds and the fight pushed the player off the spot, a short walk takes it back ({@link AutowalkClient#returnTo}).
 * The movie camera films the fight with ordinary shots and goes back to its closing orbit when all is calm again.
 */
final class ArrivalGuard {
    private ArrivalGuard() {}

    /** Monsters within this range count as a threat (fight, shield, no orbit). */
    static final double THREAT_RANGE = 12;
    /** Back away from a creeper closer than this, until it is this far again (+3). */
    static final double CREEPER_NEAR = 5;
    /** Quiet ticks before walking back / going back to the orbit. */
    static final int CALM_TICKS = 40;
    /** Further than this from the spot (blocks, horizontal) = a path-finder walk back; closer = step straight onto it. */
    static final double WALK_BACK = 3;
    /** On the spot: within this (a walk back only gets within a block of it, so the last bit is stepped). */
    static final double ON_SPOT = 0.4;

    private static boolean on;
    private static double spotX, spotY, spotZ;
    private static int calm, returns;
    private static boolean filming;
    private static float awayYaw = Float.NaN, stepYaw = Float.NaN;
    private static LivingEntity chase;
    /** Go after a shooter this close (blocks) that is also near the spot. */
    static final double CHASE_RANGE = 16;
    /** Closer than this to what it fights: stand and swing; further: step after it. */
    static final double FIGHT_REACH = 2.6;
    /** Never chase something further than this from the spot (blocks); bare-handed it once ran 38 blocks after a skeleton and died there. */
    static final double LEASH = 24;
    /** Below this health, with no shield up, run from shooters instead of fighting them. */
    static final float RETREAT_HEALTH = 8;
    private static int stepTicks;

    /** Started on arrival: the spot to keep. */
    static void begin(LocalPlayer p) {
        if (!on) {
            spotX = p.getX();
            spotY = p.getY();
            spotZ = p.getZ();
            returns = 0;
        }
        on = true;
        calm = CALM_TICKS; // arrived calm: the orbit goes on
        filming = false;
        awayYaw = stepYaw = Float.NaN;
        stepTicks = 0;
        AutoFight.guarding = true;
    }

    static void end() {
        if (!on) return;
        on = false;
        AutoFight.guarding = false;
        chase = null;
        AutoFight.reset();
        AutoShield.reset();
        awayYaw = Float.NaN;
    }

    static boolean on() {
        return on;
    }

    /** Fighting, blocking or backing away right now (the movement keys are ours). */
    static boolean busy() {
        return on && (AutoFight.active() || AutoShield.active() || chase != null || !Float.isNaN(awayYaw) || !Float.isNaN(stepYaw));
    }

    static Pos spot() {
        return new Pos((int) Math.floor(spotX), (int) Math.floor(spotY), (int) Math.floor(spotZ));
    }

    /** One client tick while guarding (the walk is over, nothing is walking us back). */
    static void tick(Minecraft mc, LocalPlayer p) {
        if (!on || p.isPassenger() || !p.isAlive()) return;
        AutoArmor.tick(mc, p);
        AutoFight.tick(mc, p); // something in reach: hit it (a raised shield would stop the swings)
        if (AutoFight.active()) {
            if (AutoShield.active()) AutoShield.reset();
        } else {
            AutoShield.tick(mc, p);
        }
        // a shooter in sight near the spot: go and hit it (standing in its sights behind a shield was a slow death)
        chase = null;
        if (!AutoFight.active() && AutowalkConfig.fightBack && !AutoEat.busy()) {
            for (LivingEntity e : mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(CHASE_RANGE, 6, CHASE_RANGE),
                    e -> AutoFight.chaseable(e) && p.hasLineOfSight(e) && Math.hypot(e.getX() - spotX, e.getZ() - spotZ) < CHASE_RANGE + 8)) {
                if (chase == null || p.distanceTo(e) < p.distanceTo(chase)) chase = e;
            }
            if (chase != null) {
                if (AutoShield.active()) AutoShield.reset(); // a raised shield walks at a fifth of the speed
                AutowalkClient.lookAt(p, chase.getBoundingBox().getCenter());
            }
        }
        Creeper creeper = null;
        for (Creeper c : mc.level.getEntitiesOfClass(Creeper.class, p.getBoundingBox().inflate(CREEPER_NEAR + 3, 4, CREEPER_NEAR + 3), Creeper::isAlive)) {
            if (creeper == null || p.distanceTo(c) < p.distanceTo(creeper)) creeper = c;
        }
        // Hurt, nothing to block with, a shooter about: get away from it rather than trade blows (bare-handed, a skeleton won 1 of 2).
        LivingEntity shooter = null;
        if (p.getHealth() < RETREAT_HEALTH && !AutoShield.active()) {
            for (LivingEntity e : mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(CHASE_RANGE, 6, CHASE_RANGE), AutoFight::chaseable)) {
                if (shooter == null || p.distanceTo(e) < p.distanceTo(shooter)) shooter = e;
            }
        }
        LivingEntity flee = creeper != null && (p.distanceTo(creeper) < CREEPER_NEAR || (!Float.isNaN(awayYaw) && p.distanceTo(creeper) < CREEPER_NEAR + 3)) ? creeper : shooter;
        if (flee != null) {
            awayYaw = (float) Math.toDegrees(Math.atan2(-(p.getX() - flee.getX()), p.getZ() - flee.getZ()));
            chase = null;
            if (flee == shooter && AutoFight.active()) AutoFight.reset();
        } else {
            awayYaw = Float.NaN;
        }
        boolean threat = AutoFight.active() || AutoShield.active() || chase != null || !Float.isNaN(awayYaw) || !mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(THREAT_RANGE, 6, THREAT_RANGE),
                e -> e instanceof Enemy && e.isAlive()).isEmpty();
        calm = threat ? 0 : calm + 1;
        if (threat) stepTicks = 0; // (60 ticks of stepping per quiet spell: a step into a wall must not go on for ever)
        double off = Math.hypot(p.getX() - spotX, p.getZ() - spotZ);
        if (calm >= CALM_TICKS && off > ON_SPOT && off <= WALK_BACK && stepTicks < 60) { // the last bit: straight onto the spot
            stepYaw = (float) Math.toDegrees(Math.atan2(-(spotX - p.getX()), spotZ - p.getZ()));
            stepTicks++;
            return;
        }
        if (!Float.isNaN(stepYaw)) {
            stepYaw = Float.NaN;
            calm = CALM_TICKS - 1; // re-judge next tick: on the spot now (orbit) or still off (walk back)
            return;
        }
        if (threat && !filming) { // the fight is the shot now, not the orbit
            filming = true;
            CinematicCamera.resumeFilming();
            AutowalkClient.debugLine("guarding: monster close");
        }
        if (calm == CALM_TICKS) {
            if (off > WALK_BACK && returns < 5 && !p.isInWater()) {
                returns++;
                AutowalkClient.debugLine(String.format(java.util.Locale.ROOT, "guarding: back to the spot (%.1f blocks off)", off));
                AutowalkClient.returnTo(spot());
            } else if (filming) {
                filming = false;
                CinematicCamera.walkEnded(); // all quiet, on the spot: back to the closing orbit
            }
        }
    }

    /** Movement while guarding: stand still to fight or block, back straight away from a creeper, step the last bit onto the spot. */
    static void movementInput(Input in, LocalPlayer p) {
        // after a shooter in sight; or after what it is fighting once that is out of reach (a skeleton backs off: a guard that stood still in the
        // fight landed nothing for 12 s, gave up and was shot dead)
        LivingEntity after = AutoFight.active() ? (p.distanceTo(AutoFight.target()) > FIGHT_REACH ? AutoFight.target() : null) : chase;
        if (after != null && Math.hypot(after.getX() - spotX, after.getZ() - spotZ) > LEASH) after = null; // not off across the map after it
        float chaseYaw = after == null ? Float.NaN : (float) Math.toDegrees(Math.atan2(-(after.getX() - p.getX()), after.getZ() - p.getZ()));
        if (!Float.isNaN(awayYaw) || !Float.isNaN(stepYaw) || !Float.isNaN(chaseYaw)) {
            boolean away = !Float.isNaN(awayYaw), run = away || !Float.isNaN(chaseYaw);
            float yaw = away ? awayYaw : !Float.isNaN(chaseYaw) ? chaseYaw : stepYaw;
            var c = new dev.joost.autowalk.core.Controls(yaw, true, p.horizontalCollision && p.onGround(), run);
            in.forwardImpulse = c.forwardInput(p.getYRot());
            in.leftImpulse = c.leftInput(p.getYRot());
            in.up = in.forwardImpulse > 0.01f;
            in.down = in.forwardImpulse < -0.01f;
            in.left = in.leftImpulse > 0.01f;
            in.right = in.leftImpulse < -0.01f;
            in.jumping = c.jump();
            if (run && in.forwardImpulse > 0.5f && !p.isUsingItem()) p.setSprinting(true);
            return;
        }
        AutoFight.movementInput(in, p); // stands still while a target is in reach (picks up dropped food after)
        if (AutoShield.active()) {
            in.forwardImpulse = in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = false;
        }
    }
}
