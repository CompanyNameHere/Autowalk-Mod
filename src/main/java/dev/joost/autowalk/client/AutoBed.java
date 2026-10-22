package dev.joost.autowalk.client;

import dev.joost.autowalk.core.BoatPilot;
import dev.joost.autowalk.core.Controls;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BedItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Auto-bed (off by default). When night falls during a walk and a bed is in the inventory: pause the walk, put the bed down on
 * flat ground next to the player, sleep until morning, break the bed, pick it up and walk on. (Sleeping in it also sets your
 * spawn point there, as in vanilla.)
 */
final class AutoBed {
    private AutoBed() {}

    enum Phase { SETTLE, PLACE, SLEEP, BREAK, COLLECT }

    private static Trip trip;
    private static int checkTicks, quietTicks, failures;

    static boolean active() {
        return trip != null;
    }

    static Phase phase() {
        return trip == null ? null : trip.phase;
    }

    /** A new walk: forget the last one's failures. */
    static void reset() {
        cancel();
        quietTicks = 0;
        failures = 0;
    }

    static void cancel() {
        if (trip != null) trip.restoreHotbar();
        trip = null;
    }

    static String describe() {
        return trip == null ? "" : trip.phase.name().toLowerCase();
    }

    static boolean night(Level level) {
        long t = level.getDayTime() % 24000;
        return t >= 12542 && t <= 23459; // the window in which vanilla lets you sleep
    }

    static int bedSlot(LocalPlayer p) {
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).getItem() instanceof BedItem) return i;
        return -1;
    }

    static int bedCount(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).getItem() instanceof BedItem) n += p.getInventory().getItem(i).getCount();
        return n;
    }

    /** A hostile that would stop you sleeping, or hurt you while you try, within {@code r} blocks (and 6 up or down). */
    static boolean hostileNear(Minecraft mc, LocalPlayer p, double r) {
        return !mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(r, 6, r), e -> e instanceof Enemy && e.isAlive()
                && !(e instanceof EnderMan) && !(e instanceof ZombifiedPiglin z && !z.isAngry())).isEmpty();
    }

    /** While walking: start a night stop if it is night and there is a bed to use. */
    static boolean maybeStart(Minecraft mc, LocalPlayer p) {
        if (quietTicks > 0) quietTicks--;
        if (++checkTicks % 10 != 0 || !AutowalkConfig.autoBed || trip != null || quietTicks > 0 || failures >= 8) return false;
        if (p.isPassenger() || !p.onGround() || p.isInWater() || AutoEat.busy() || AutoBoat.active() || p.getAbilities().flying) return false;
        if (!mc.level.dimensionType().bedWorks() || !night(mc.level) || bedSlot(p) < 0) return false;
        if (hostileNear(mc, p, 10)) return false; // not with monsters about: the server refuses to let you sleep, and they would hit you meanwhile
        trip = new Trip(p);
        AutowalkClient.debugLine("auto-bed: night has fallen, putting the bed down");
        return true;
    }

    /** One tick of the stop. Returns false once it is over (the walk then resumes). */
    static boolean tick(Minecraft mc, LocalPlayer p) {
        Trip t = trip;
        if (t == null) return false;
        t.tick(mc, p);
        if (!t.done) return true;
        t.restoreHotbar();
        trip = null;
        if (t.failure != null) {
            AutowalkClient.notice(t.failure);
            failures++;
            quietTicks = 600;
        } else {
            quietTicks = 2400;
            failures = 0;
        }
        return false;
    }

    static void movementInput(Input in, LocalPlayer p) {
        if (trip != null) trip.input(in, p);
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static final class Trip {
        Phase phase = Phase.SETTLE;
        int ticks;
        boolean done, slept;
        String failure;

        final int prevSelected;
        int swappedFrom = -1, swappedInto = -1;

        final List<int[]> spots = new ArrayList<>(); // {footX, footZ, dirX, dirZ}
        int attempt, sleepTries;
        BlockPos foot, head;
        int bedsBefore = -1;
        Controls walk = Controls.NONE;
        int digTicks;

        Trip(LocalPlayer p) {
            this.prevSelected = p.getInventory().selected;
        }

        void go(Phase next) {
            phase = next;
            ticks = 0;
            walk = Controls.NONE;
        }

        void fail(String why) {
            failure = why;
            if (foot != null && bedAt(Minecraft.getInstance().level, foot)) go(Phase.BREAK); // never leave the bed behind
            else done = true;
        }

        static boolean bedAt(Level level, BlockPos pos) {
            return level.getBlockState(pos).getBlock() instanceof BedBlock;
        }

        void tick(Minecraft mc, LocalPlayer p) {
            ticks++;
            // Hurt, or monsters closing in, while putting the bed down or lying in it: pack up and deal with them on foot.
            if ((phase == Phase.PLACE || phase == Phase.SLEEP) && failure == null && (p.hurtTime > 0 || hostileNear(mc, p, 7))) {
                AutowalkClient.debugLine("auto-bed: monsters about, packing up");
                fail("Monsters about: no sleep tonight yet");
                if (done || phase != Phase.BREAK) return;
            }
            switch (phase) {
                case SETTLE -> {
                    if (ticks >= 3 && (Math.hypot(p.getDeltaMovement().x, p.getDeltaMovement().z) < 0.06 || ticks > 15)) {
                        if (!selectBed(mc, p)) {
                            fail("Bed is gone from the inventory");
                            return;
                        }
                        findSpots(mc.level, p);
                        if (spots.isEmpty()) {
                            fail("No flat spot here for a bed");
                            return;
                        }
                        go(Phase.PLACE);
                    }
                }
                case PLACE -> place(mc, p);
                case SLEEP -> sleep(mc, p);
                case BREAK -> breakBed(mc, p);
                case COLLECT -> collect(mc, p);
            }
        }

        private boolean selectBed(Minecraft mc, LocalPlayer p) {
            int slot = bedSlot(p);
            if (slot < 0) return false;
            var inv = p.getInventory();
            if (slot < 9) {
                inv.selected = slot;
            } else {
                swappedInto = inv.selected;
                swappedFrom = slot;
                mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, slot, swappedInto, ClickType.SWAP, p);
            }
            return true;
        }

        void restoreHotbar() {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer p = mc.player;
            if (p == null || mc.gameMode == null) return;
            if (swappedFrom >= 0) {
                mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, swappedFrom, swappedInto, ClickType.SWAP, p);
                swappedFrom = -1;
            }
            p.getInventory().selected = prevSelected;
        }

        private static boolean free(Level level, BlockPos pos) {
            var st = level.getBlockState(pos);
            return st.canBeReplaced() && st.getFluidState().isEmpty();
        }

        private static boolean floor(Level level, BlockPos pos) {
            return level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
        }

        /** Foot one block ahead of the player, head one further on, in each of the four directions; the player's own facing first. */
        private void findSpots(Level level, LocalPlayer p) {
            BlockPos me = p.blockPosition();
            Direction facing = p.getDirection();
            List<Direction> order = new ArrayList<>(List.of(facing, facing.getClockWise(), facing.getCounterClockWise(), facing.getOpposite()));
            for (Direction d : order) {
                BlockPos f = me.relative(d), h = f.relative(d);
                if (free(level, f) && free(level, h) && floor(level, f) && floor(level, h) && free(level, f.above()) && free(level, h.above())) {
                    spots.add(new int[] {f.getX(), f.getZ(), d.getStepX(), d.getStepZ()});
                }
            }
        }

        private void faceTowards(LocalPlayer p, Vec3 t) {
            double dx = t.x - p.getX(), dy = t.y - p.getEyeY(), dz = t.z - p.getZ();
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
            p.setYRot(yaw);
            p.yRotO = yaw;
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
            p.xRotO = pitch;
        }

        private void place(Minecraft mc, LocalPlayer p) {
            if (attempt >= spots.size()) {
                fail("Couldn't put the bed down here");
                return;
            }
            int[] sp = spots.get(attempt);
            BlockPos f = new BlockPos(sp[0], p.blockPosition().getY(), sp[1]);
            Vec3 top = new Vec3(f.getX() + 0.5, f.getY(), f.getZ() + 0.5);
            // Bed faces the way the player faces: look along the direction (head goes that way), pitched down at the floor block.
            float yaw = (float) Math.toDegrees(Math.atan2(-sp[2], sp[3]));
            double dx = top.x - p.getX(), dy = top.y - p.getEyeY(), dz = top.z - p.getZ();
            p.setYRot(yaw);
            p.yRotO = yaw;
            p.setYHeadRot(yaw);
            p.setXRot((float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
            if (ticks == 4) {
                if (!(p.getMainHandItem().getItem() instanceof BedItem) && !selectBed(mc, p)) {
                    fail("Bed is gone from the inventory");
                    return;
                }
                BlockPos floorPos = f.below();
                mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(new Vec3(f.getX() + 0.5, f.getY(), f.getZ() + 0.5), Direction.UP, floorPos, false));
            }
            if (ticks > 4 && bedAt(mc.level, f)) {
                foot = f;
                head = f.offset(sp[2], 0, sp[3]);
                bedsBefore = bedCount(p); // (the placed bed is already out of the pack)
                AutowalkClient.debugLine("auto-bed: bed down at " + f.toShortString() + ", going to sleep");
                go(Phase.SLEEP);
                return;
            }
            if (ticks > 14) {
                attempt++;
                ticks = 0;
            }
        }

        private void sleep(Minecraft mc, LocalPlayer p) {
            if (p.isSleeping()) {
                slept = true;
                return;
            }
            if (slept) { // woke up (morning)
                AutowalkClient.debugLine("auto-bed: awake, taking the bed along");
                go(Phase.BREAK);
                return;
            }
            if (!bedAt(mc.level, foot)) {
                fail("The bed is gone");
                return;
            }
            if (!night(mc.level)) { // morning came before we fell asleep
                go(Phase.BREAK);
                return;
            }
            Vec3 c = Vec3.atCenterOf(foot);
            if (ticks % 25 == 5) {
                if (sleepTries++ >= 3) {
                    fail("Couldn't sleep (monsters near, or not allowed here)");
                    return;
                }
                faceTowards(p, c);
                mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(new Vec3(c.x, foot.getY() + 0.56, c.z), Direction.UP, foot, false));
            }
        }

        private void breakBed(Minecraft mc, LocalPlayer p) {
            // Only the HEAD half of a bed drops the bed item (its loot table says so): break that one.
            BlockPos target = bedAt(mc.level, head) ? head : bedAt(mc.level, foot) ? foot : null;
            if (target == null) {
                go(Phase.COLLECT);
                return;
            }
            if (p.isSleeping()) return;
            Vec3 c = Vec3.atCenterOf(target);
            if (p.getEyePosition().distanceTo(c) > 4.2) {
                walk = new Controls((float) BoatPilot.yawTo(p.getX(), p.getZ(), c.x, c.z), true, p.horizontalCollision, false);
            } else {
                walk = Controls.NONE;
                faceTowards(p, c);
                if (digTicks++ == 0) mc.gameMode.startDestroyBlock(target, Direction.UP);
                else mc.gameMode.continueDestroyBlock(target, Direction.UP);
                p.swing(InteractionHand.MAIN_HAND);
            }
            if (ticks > 300) {
                failure = "Couldn't break the bed to take it along";
                done = true;
            }
        }

        private void collect(Minecraft mc, LocalPlayer p) {
            ItemEntity drop = null;
            double best = 12;
            for (ItemEntity e : mc.level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(10))) {
                double d = e.distanceTo(p);
                if (e.getItem().getItem() instanceof BedItem && d < best) {
                    best = d;
                    drop = e;
                }
            }
            if (drop == null) {
                // Give the drop time to appear (a fast server and the client are not in step) unless the bed is already back in the pack.
                if (bedCount(p) > bedsBefore || ticks > 60) {
                    AutowalkClient.debugLine("auto-bed: bed back in the inventory (" + bedCount(p) + "), walking on");
                    if (bedCount(p) <= bedsBefore) failure = "Lost the bed";
                    done = true;
                }
                return;
            }
            walk = best > 0.8 ? new Controls((float) BoatPilot.yawTo(p.getX(), p.getZ(), drop.getX(), drop.getZ()), true, p.horizontalCollision, false) : Controls.NONE;
            if (ticks > 160) {
                failure = "Couldn't pick the bed back up";
                done = true;
            }
        }

        void input(Input in, LocalPlayer p) {
            in.forwardImpulse = 0;
            in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = false;
            in.jumping = false;
            in.shiftKeyDown = false;
            if (walk.move()) {
                float fwd = walk.forwardInput(p.getYRot()), left = walk.leftInput(p.getYRot());
                in.forwardImpulse = fwd;
                in.leftImpulse = left;
                in.up = fwd > 0.01f;
                in.down = fwd < -0.01f;
                in.left = left > 0.01f;
                in.right = left < -0.01f;
                in.jumping = walk.jump();
            }
        }
    }
}
