package dev.joost.autowalk.client;

import dev.joost.autowalk.core.BodySim;
import dev.joost.autowalk.mc.McShapes;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;

/**
 * -Dautowalk.simcheck=true: every tick of a walk, predict where the player will be one tick on with {@link BodySim} (from the real position, velocity
 * and the keys pressed) and compare with where it really is the next tick. How the movement simulation is checked against the game.
 */
public final class SimCheck {
    private SimCheck() {}

    public static final boolean ON = Boolean.getBoolean("autowalk.simcheck");
    private static BodySim predicted;
    private static String context;
    private static int n, over1cm, over10cm, reported;
    private static double sum, max;
    private static java.lang.reflect.Field noJumpDelay;

    static void step(LocalPlayer p, Input in) {
        if (predicted != null) {
            double e = Math.sqrt(sq(predicted.x - p.getX()) + sq(predicted.y - p.getY()) + sq(predicted.z - p.getZ()));
            if (e < 1.0) { // a bigger jump is a teleport (respawn on the course), not a prediction
                n++;
                sum += e;
                max = Math.max(max, e);
                if (e > 0.01) over1cm++;
                if (e > 0.1) over10cm++;
                if (e > 0.01 && reported < 80) {
                    reported++;
                    System.out.println(String.format(java.util.Locale.ROOT, "[autowalk-simcheck] off %.4f: predicted %s, real %.3f,%.3f,%.3f v%.3f,%.3f,%.3f %s | from %s",
                            e, predicted, p.getX(), p.getY(), p.getZ(), p.getDeltaMovement().x, p.getDeltaMovement().y, p.getDeltaMovement().z, p.onGround() ? "G" : "", context));
                }
            }
        }
        if (p.isInWater() || p.isPassenger() || p.getAbilities().flying) {
            predicted = null;
            return;
        }
        var b = fromPlayer(p);
        int delay = b.noJumpDelay();
        context = b + " keys " + in.forwardImpulse + "," + in.leftImpulse + (in.jumping ? " jump" : "") + " yaw " + p.getYRot() + " delay " + delay;
        // (Baritone holds the game's sprint key: the sprint then starts after this, in LocalPlayer.aiStep)
        boolean sprintKey = p.isSprinting() || net.minecraft.client.Minecraft.getInstance().options.keySprint.isDown();
        b.tick(new McShapes(p.level()), in.forwardImpulse, in.leftImpulse, in.jumping, sprintKey, p.getYRot());
        predicted = b;
    }

    /** The real player as the simulation's state: position, velocity (as it stands at input time), flags, the held-jump delay. */
    static BodySim fromPlayer(LocalPlayer p) {
        var b = new BodySim(p.getX(), p.getY(), p.getZ(), p.getYRot());
        var v = p.getDeltaMovement();
        b.vx = v.x;
        b.vy = v.y;
        b.vz = v.z;
        b.onGround = p.onGround();
        b.horizontalCollision = p.horizontalCollision;
        b.sprinting = p.isSprinting();
        int delay = 0;
        try {
            if (noJumpDelay == null) {
                noJumpDelay = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("noJumpDelay");
                noJumpDelay.setAccessible(true);
            }
            delay = noJumpDelay.getInt(p);
        } catch (ReflectiveOperationException ex) {
            delay = 0;
        }
        b.setNoJumpDelay(delay);
        return b;
    }

    /** Ticks a walk ended with no prediction to check (it moved by other means). */
    static void forget() {
        predicted = null;
    }

    private static double sq(double d) {
        return d * d;
    }

    public static String summary() {
        return String.format(java.util.Locale.ROOT, "%d ticks, mean %.5f, max %.4f, %d over 1 cm, %d over 10 cm", n, n == 0 ? 0 : sum / n, max, over1cm, over10cm);
    }
}
