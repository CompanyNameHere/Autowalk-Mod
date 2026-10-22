package dev.joost.autowalk.client;

import dev.joost.autowalk.backend.WalkSession;
import dev.joost.autowalk.core.BoatPilot;
import dev.joost.autowalk.core.Controls;
import dev.joost.autowalk.core.WaterCrossing;
import dev.joost.autowalk.core.WaterCrossing.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * Auto-boat. Baritone (and our own planner) can only swim, so when the route ahead runs over more than
 * {@link AutowalkConfig#autoBoatMin} blocks of water and there is a boat in the inventory, we pause the walk, put the boat
 * on the water, row across along a water-only route ({@link WaterCrossing}, {@link BoatPilot}), get out at the far shore,
 * break the boat, pick it up again, and hand back to the walk.
 */
final class AutoBoat {
    private AutoBoat() {}

    enum Phase { SETTLE, APPROACH, PLACE, BOARD, ROW, DISMOUNT, BREAK, COLLECT }

    private static Trip trip;
    private static int checkTicks;
    /** After a trip (or a failed attempt) we leave the water alone for a while so we don't loop on the same shore. */
    private static int quietTicks;
    private static int failedPlacements;
    private static boolean warnedNoBoat;

    static boolean active() {
        return trip != null;
    }

    static Phase phase() {
        return trip == null ? null : trip.phase;
    }

    static boolean riding() {
        var p = Minecraft.getInstance().player;
        return trip != null && p != null && p.getVehicle() instanceof Boat;
    }

    /** A new walk: forget the last one's failures. */
    static void reset() {
        cancel();
        quietTicks = 0;
        failedPlacements = 0;
        warnedNoBoat = false;
    }

    /** The user took over: let go at once (if they are in the boat they simply keep it). */
    static void cancel() {
        if (trip != null) trip.restoreHotbar();
        trip = null;
    }

    /** While walking: should a boat trip start now? Checked every few ticks, along the planned route. */
    static boolean maybeStart(Minecraft mc, LocalPlayer p, WalkSession s) {
        if (quietTicks > 0) quietTicks--;
        if (++checkTicks % 5 != 0 || !ready(p)) return false;
        List<int[]> path = new ArrayList<>();
        path.add(new int[] {p.getBlockX(), p.getBlockY(), p.getBlockZ()});
        // a trip only starts if the water begins within 5 blocks: look there before collecting the whole route
        boolean waterNear = surfaceAt(mc.level, p.getBlockX(), p.getBlockY(), p.getBlockZ()) != null;
        for (int n = 1; n <= 160; n++) {
            double[] pt = s.pointAhead(p, n);
            if (pt == null) break;
            int[] c = {(int) Math.floor(pt[0]), (int) Math.floor(pt[1]), (int) Math.floor(pt[2])};
            int[] last = path.get(path.size() - 1);
            if (c[0] != last[0] || c[1] != last[1] || c[2] != last[2]) path.add(c);
            if (!waterNear) {
                boolean near = Math.hypot(c[0] + 0.5 - p.getX(), c[2] + 0.5 - p.getZ()) <= 6;
                if (near && surfaceAt(mc.level, c[0], c[1], c[2]) != null) waterNear = true;
                else if (!near) return false;
            }
        }
        if (!waterNear || path.size() < 3) return false;
        return tryStart(mc, p, path, s.goal(), 5);
    }

    /**
     * The pathfinder gave up (Baritone often finds "no path" across open sea): if the straight line toward the goal runs
     * over a long stretch of water from right here, take the boat that way instead of failing.
     */
    static boolean maybeStartDirect(Minecraft mc, LocalPlayer p, dev.joost.autowalk.core.Pos goal) {
        if (!ready(p)) {
            AutowalkClient.debugLine("auto-boat: not now (" + (trip != null ? "already boating" : quietTicks > 0 ? "just landed" : p.isPassenger() ? "riding"
                    : !(p.onGround() || p.isInWater()) ? "in the air" : failedPlacements >= 3 ? "placing failed 3 times" : "busy") + ")");
            return false;
        }
        double dx = goal.x() + 0.5 - p.getX(), dz = goal.z() + 0.5 - p.getZ(), d = Math.hypot(dx, dz);
        if (d < AutowalkConfig.autoBoatMin) return false;
        List<int[]> path = new ArrayList<>();
        for (int i = 0; i <= 12; i++) {
            int[] c = {(int) Math.floor(p.getX() + dx / d * i), p.getBlockY(), (int) Math.floor(p.getZ() + dz / d * i)};
            if (path.isEmpty() || path.get(path.size() - 1)[0] != c[0] || path.get(path.size() - 1)[2] != c[2]) path.add(c);
        }
        boolean started = tryStart(mc, p, path, goal, 12); // the trip walks up to the water first
        if (started) AutowalkClient.debugLine("auto-boat: the pathfinder found no way round, crossing the water toward the goal instead");
        return started;
    }

    private static boolean ready(LocalPlayer p) {
        return AutowalkConfig.autoBoat && trip == null && quietTicks <= 0 && !p.isPassenger() && (p.onGround() || p.isInWater())
                && failedPlacements < 3 && !p.getAbilities().flying && !AutoEat.busy();
    }

    private static boolean tryStart(Minecraft mc, LocalPlayer p, List<int[]> path, dev.joost.autowalk.core.Pos goal, double maxEntry) {
        Level level = mc.level;
        int entry = -1, surface = 0;
        for (int i = 0; i < path.size(); i++) {
            int[] c = path.get(i);
            if (Math.hypot(c[0] + 0.5 - p.getX(), c[2] + 0.5 - p.getZ()) > maxEntry) break; // the water must start right here
            Integer y = surfaceAt(level, c[0], c[1], c[2]);
            if (y != null) {
                entry = i;
                surface = y;
                break;
            }
        }
        if (entry < 0) {
            if (maxEntry > 5) AutowalkClient.debugLine("auto-boat: no water within " + (int) maxEntry + " blocks toward the goal");
            return false;
        }
        WaterMapCache map = new WaterMapCache(level, surface);
        List<int[]> xz = path.stream().map(c -> new int[] {c[0], c[2]}).toList();
        var crossing = WaterCrossing.measure(xz, entry, map, goal.x() + 0.5, goal.z() + 0.5, 400);
        // Pathfinder gave up and the water runs on past everything loaded, toward a goal far enough away: that is a sea, go.
        boolean openSea = maxEntry > 5 && !crossing.shoreFound() && crossing.length() >= 8;
        if (crossing.length() < AutowalkConfig.autoBoatMin && !openSea) {
            if (maxEntry > 5) AutowalkClient.debugLine(String.format("auto-boat: only %.0f blocks of water %s", crossing.length(),
                    crossing.shoreFound() ? "before the far shore" : "loaded so far"));
            return false;
        }
        int boatSlot = boatSlot(p);
        if (boatSlot < 0) {
            if (!warnedNoBoat) {
                warnedNoBoat = true;
                say(p, String.format("%.0f blocks of water ahead: no boat in your inventory, swimming", crossing.length()));
            }
            quietTicks = 200;
            return false;
        }
        trip = new Trip(crossing, map, surface, boatSlot);
        AutowalkClient.debugLine(String.format("auto-boat: %.0f blocks of water ahead (%s), getting the boat out",
                crossing.length(), crossing.shoreFound() ? "shore at " + crossing.exitX() + "," + crossing.exitZ() : "far shore not loaded yet"));
        return true;
    }

    /** One tick of the trip. Returns false once it is over (the walk then resumes). */
    /** The last trip ended at a goal on the water (the walk is over; nothing should resume it). */
    private static boolean arrivedOnWater;

    /** True once after a trip that ended at the goal on the water. */
    static boolean takeArrivedOnWater() {
        boolean a = arrivedOnWater;
        arrivedOnWater = false;
        return a;
    }

    static boolean tick(Minecraft mc, LocalPlayer p) {
        Trip t = trip;
        if (t == null) return false;
        t.tick(mc, p);
        if (t.done) {
            t.restoreHotbar();
            trip = null;
            quietTicks = 100;
            if (t.failure != null) {
                say(p, t.failure);
                if (t.phaseReached.ordinal() < Phase.ROW.ordinal()) failedPlacements++;
            }
            return false;
        }
        return true;
    }

    static void movementInput(Input in, LocalPlayer p) {
        if (trip != null) trip.input(in, p);
    }

    /** Seated and rowing (a fight from the boat is possible: a polar bear swimming up killed a walker who just sat there). */
    static boolean rowing(LocalPlayer p) {
        return trip != null && trip.phase == Phase.ROW && p.isPassenger();
    }

    /** What the trip is doing, for /autowalk status. */
    static String describe() {
        Trip t = trip;
        return t == null ? "" : t.phase.name().toLowerCase() + (t.phase == Phase.ROW ? String.format(" (%.0f blocks to the shore)", t.toExit) : "");
    }

    private static void say(LocalPlayer p, String msg) {
        AutowalkClient.notice(msg.replaceFirst("^auto-boat: ", ""));
    }

    /** A hotbar or inventory slot holding a boat (any wood, raft or chest boat), hotbar first; -1 if none. */
    static int boatSlot(LocalPlayer p) {
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).getItem() instanceof BoatItem) return i;
        return -1;
    }

    static int boatCount(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).getItem() instanceof BoatItem) n += p.getInventory().getItem(i).getCount();
        return n;
    }

    /** If (x, y, z) or a block right around it is water, the y of the water surface there (the top water block); else null. */
    private static Integer surfaceAt(Level level, int x, int y, int z) {
        for (int dy = -1; dy <= 1; dy++) {
            BlockPos pos = new BlockPos(x, y + dy, z);
            if (!loaded(level, pos) || !level.getFluidState(pos).is(FluidTags.WATER)) continue;
            int top = y + dy;
            while (top < y + 8 && level.getFluidState(new BlockPos(x, top + 1, z)).is(FluidTags.WATER)) top++;
            return top;
        }
        return null;
    }

    /** Really loaded? ({@code ClientLevel.hasChunk} always says yes; unloaded chunks then read as void air.) */
    private static boolean loaded(Level level, BlockPos pos) {
        return level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** The water surface at one level, as seen by a boat: water with nothing solid above (lily pads are fine). Cached. */
    static final class WaterMapCache implements WaterCrossing.WaterMap {
        private final Level level;
        private final int y;
        private final Map<Long, Kind> cache = new HashMap<>();

        WaterMapCache(Level level, int y) {
            this.level = level;
            this.y = y;
        }

        void clear() {
            cache.clear();
        }

        @Override
        public Kind at(int x, int z) {
            long key = ((long) x << 32) ^ (z & 0xffffffffL);
            Kind k = cache.get(key);
            if (k == null) {
                k = look(x, z);
                if (k != Kind.UNKNOWN) cache.put(key, k); // not loaded yet may load next tick
            }
            return k;
        }

        private Kind look(int x, int z) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!loaded(level, pos)) return Kind.UNKNOWN;
            var here = level.getBlockState(pos);
            if (!level.getFluidState(pos).is(FluidTags.WATER) || !here.getCollisionShape(level, pos).isEmpty()) return Kind.LAND; // (ice floes count as land: a boat in the water cannot climb onto them)
            BlockPos up = pos.above();
            var above = level.getBlockState(up);
            if (above.is(Blocks.LILY_PAD)) return Kind.WATER;
            if (!level.getFluidState(up).isEmpty() || !above.getCollisionShape(level, up).isEmpty()) return Kind.LAND;
            return Kind.WATER;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static final class Trip {
        WaterCrossing.Crossing crossing;
        final WaterMapCache map;
        final int surface;
        Phase phase = Phase.SETTLE, phaseReached = Phase.SETTLE;
        int ticks, total;
        boolean done;
        String failure;

        // hotbar bookkeeping
        final int prevSelected;
        int swappedFrom = -1, swappedInto = -1;
        int weaponFrom = -1, weaponInto = -1;

        // placing / boarding
        final List<int[]> placeSpots = new ArrayList<>();
        int placeAttempt;
        Boat boat;

        // rowing
        int exitX, exitZ;
        boolean shoreKnown;
        /** Rowing round a small island to this water cell; normal shore-finding resumes once there. */
        int[] via;
        int islandsSkipped;
        List<int[]> route;
        int routeIdx;
        int routeAge = 1000;
        float lastBoatYaw = Float.NaN;
        BoatPilot.Steer steer = BoatPilot.Steer.NONE;
        int stuckTicks, stuckRounds;
        double toExit;
        int rowLimit;

        // walking to the boat / its drop
        Controls walk = Controls.NONE;
        boolean shift;
        int lastAttack;

        Trip(WaterCrossing.Crossing c, WaterMapCache map, int surface, int boatSlot) {
            this.crossing = c;
            this.map = map;
            this.surface = surface;
            this.exitX = c.exitX();
            this.exitZ = c.exitZ();
            this.shoreKnown = c.shoreFound();
            this.rowLimit = (int) Math.max(1200, c.length() * 15);
            LocalPlayer p = Minecraft.getInstance().player;
            this.prevSelected = p.getInventory().selected;
        }

        void go(Phase next) {
            phase = next;
            if (next.ordinal() > phaseReached.ordinal()) phaseReached = next;
            ticks = 0;
            walk = Controls.NONE;
            shift = false;
            steer = BoatPilot.Steer.NONE;
        }

        void fail(String why) {
            failure = why;
            // Never leave a boat behind: if one is out on the water, go and get it first.
            if (boat != null && !boat.isRemoved() && phase.ordinal() < Phase.BREAK.ordinal()) {
                if (Minecraft.getInstance().player.getVehicle() == boat) go(Phase.DISMOUNT);
                else go(Phase.BREAK);
                return;
            }
            done = true;
        }

        void tick(Minecraft mc, LocalPlayer p) {
            ticks++;
            total++;
            switch (phase) {
                case SETTLE -> {
                    if (ticks >= 3 && (Math.hypot(p.getDeltaMovement().x, p.getDeltaMovement().z) < 0.06 || ticks > 15)) {
                        if (!selectBoat(mc, p)) {
                            fail("auto-boat: the boat is gone from the inventory");
                            return;
                        }
                        go(Phase.APPROACH);
                    }
                }
                case APPROACH -> {
                    // Open water (water all around, so the boat clears the bank) must be within reach: walk to the water's edge.
                    placeSpots.clear();
                    findPlaceSpots(p);
                    if (!placeSpots.isEmpty()) {
                        go(Phase.PLACE);
                    } else if (ticks > 60) {
                        failure = "auto-boat: no open water within reach to put the boat on, swimming for now";
                        done = true;
                    } else {
                        walk = toward(p, crossing.exitX() + 0.5, crossing.exitZ() + 0.5);
                    }
                }
                case PLACE -> place(mc, p);
                case BOARD -> {
                    if (p.getVehicle() == boat) {
                        AutowalkClient.debugLine("auto-boat: aboard, rowing to " + (shoreKnown ? "the shore at " + exitX + "," + exitZ : "the open water ahead"));
                        go(Phase.ROW);
                        return;
                    }
                    if (boat == null || boat.isRemoved()) {
                        fail("auto-boat: lost the boat while getting in");
                        return;
                    }
                    if (ticks % 4 == 1) mc.gameMode.interact(p, boat, InteractionHand.MAIN_HAND);
                    if (ticks > 40) fail("auto-boat: could not get into the boat");
                }
                case ROW -> row(mc, p);
                case DISMOUNT -> {
                    shift = p.isPassenger();
                    if (!p.isPassenger() && ticks > 2) go(Phase.BREAK);
                    else if (ticks > 20) {
                        failure = "auto-boat: could not get out of the boat";
                        done = true;
                    }
                }
                case BREAK -> breakBoat(mc, p);
                case COLLECT -> collect(mc, p);
            }
        }

        private boolean selectBoat(Minecraft mc, LocalPlayer p) {
            int slot = boatSlot(p);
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
            if (weaponFrom >= 0) { // the weapon taken out for breaking the boat goes back first
                mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, weaponFrom, weaponInto, ClickType.SWAP, p);
                weaponFrom = -1;
            }
            if (swappedFrom >= 0) {
                // The hotbar item went to the boat's old inventory slot: bring it back (and the boat, if it landed in the hand, goes there).
                mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, swappedFrom, swappedInto, ClickType.SWAP, p);
                swappedFrom = -1;
            }
            p.getInventory().selected = prevSelected;
        }

        /** Open water 1-3.3 blocks away, with water all around it so the boat does not touch the bank; best first. */
        private void findPlaceSpots(LocalPlayer p) {
            double dirX = crossing.exitX() - crossing.entryX(), dirZ = crossing.exitZ() - crossing.entryZ();
            double dl = Math.max(1e-6, Math.hypot(dirX, dirZ));
            record Spot(int x, int z, double score) {}
            List<Spot> spots = new ArrayList<>();
            int px = p.getBlockX(), pz = p.getBlockZ();
            for (int x = px - 4; x <= px + 4; x++) {
                for (int z = pz - 4; z <= pz + 4; z++) {
                    double d = Math.hypot(x + 0.5 - p.getX(), z + 0.5 - p.getZ());
                    if (d < 1.2 || d > 3.3) continue;
                    boolean open = true;
                    for (int dx = -1; dx <= 1 && open; dx++) for (int dz = -1; dz <= 1 && open; dz++) open = map.at(x + dx, z + dz) == Kind.WATER;
                    if (!open) continue;
                    double along = ((x + 0.5 - p.getX()) * dirX + (z + 0.5 - p.getZ()) * dirZ) / (d * dl);
                    spots.add(new Spot(x, z, along - 0.2 * d));
                }
            }
            spots.sort((a, b) -> Double.compare(b.score, a.score));
            for (Spot s : spots) placeSpots.add(new int[] {s.x, s.z});
        }

        private void place(Minecraft mc, LocalPlayer p) {
            if (placeAttempt >= Math.min(6, placeSpots.size())) {
                failure = "auto-boat: could not put the boat on the water, swimming for now";
                done = true;
                return;
            }
            int[] spot = placeSpots.get(placeAttempt);
            // Look at the water surface in the middle of that block (the use packet carries this rotation to the server).
            double tx = spot[0] + 0.5, ty = surface + 0.85, tz = spot[1] + 0.5;
            double dx = tx - p.getX(), dy = ty - p.getEyeY(), dz = tz - p.getZ();
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
            p.setYRot(yaw);
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
            if (ticks == 3) {
                if (!(p.getMainHandItem().getItem() instanceof BoatItem) && !selectBoat(mc, p)) {
                    fail("auto-boat: the boat is gone from the inventory");
                    return;
                }
                mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
            }
            if (ticks > 3) {
                for (Boat b : mc.level.getEntitiesOfClass(Boat.class, p.getBoundingBox().inflate(6))) {
                    if (b.getPassengers().isEmpty() && b.tickCount < 60 && Math.hypot(b.getX() - tx, b.getZ() - tz) < 4.0) { // spawns where the aim hit the water: a bit short of the target at most
                        boat = b;
                        go(Phase.BOARD);
                        return;
                    }
                }
            }
            if (ticks == 16 && AutowalkConfig.debug) { // say what the aim actually hit, to tell a blocked aim from a refused placement
                var eye = p.getEyePosition();
                var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, eye.add(p.getViewVector(1).scale(p.blockInteractionRange())),
                        net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.ANY, p));
                AutowalkClient.debugLine(String.format("auto-boat: no boat appeared aiming at %d,%d,%d from %.1f,%.1f,%.1f%s; the aim hit %s %s at %s",
                        spot[0], surface, spot[1], p.getX(), p.getY(), p.getZ(), p.isEyeInFluid(FluidTags.WATER) ? " (eyes under water)" : "",
                        hit.getType(), mc.level.getBlockState(hit.getBlockPos()).getBlock().getName().getString(), hit.getLocation()));
            }
            if (ticks > 22) { // nothing appeared: try the next spot
                placeAttempt++;
                ticks = 0;
            }
        }

        private void row(Minecraft mc, LocalPlayer p) {
            if (!(p.getVehicle() instanceof Boat b) || b.isRemoved()) {
                fail("auto-boat: fell out of the boat");
                return;
            }
            boat = b;
            double bx = b.getX(), bz = b.getZ();
            var goal = AutowalkClient.currentGoal();
            if (via != null && Math.hypot(via[0] + 0.5 - bx, via[1] + 0.5 - bz) <= 4) { // round the island: look for the next shore from here
                via = null;
                shoreKnown = false;
            }
            // A small island ahead with water behind it toward the goal: row round it instead of landing. Getting out, breaking the boat and
            // setting off again on an island is slow and stationary: five of six 5000-block night runs died that way to a crowd of drowned
            // on one islet off the final coast.
            if (shoreKnown && via == null && goal != null && islandsSkipped < 12 && ticks % 10 == 0
                    && Math.hypot(exitX + 0.5 - bx, exitZ + 0.5 - bz) < 48) {
                int[] beyond = WaterCrossing.islandBeyond(map, exitX, exitZ, goal.x() + 0.5, goal.z() + 0.5, 40);
                if (beyond != null && WaterCrossing.route(map, (int) Math.floor(bx), (int) Math.floor(bz), beyond[0], beyond[1], 40000) != null) {
                    via = beyond;
                    islandsSkipped++;
                    rowLimit += 600; // the way round takes longer than straight across
                    exitX = beyond[0];
                    exitZ = beyond[1];
                    routeAge = 1000;
                    AutowalkClient.debugLine("auto-boat: small island ahead, rowing round it to " + beyond[0] + "," + beyond[1]);
                }
            }
            // Re-measure while the far shore is still beyond what is loaded, and reroute now and then (terrain streams in).
            if (!shoreKnown && via == null && ticks % 20 == 0 && goal != null) {
                map.clear();
                var c = WaterCrossing.measure(List.of(new int[] {(int) Math.floor(bx), (int) Math.floor(bz)}), 0, map,
                        goal.x() + 0.5, goal.z() + 0.5, 400);
                exitX = c.exitX();
                exitZ = c.exitZ();
                if (c.shoreFound()) {
                    shoreKnown = true;
                    AutowalkClient.debugLine("auto-boat: far shore in sight at " + exitX + "," + exitZ);
                }
                routeAge = 1000;
            }
            if (++routeAge > 60) {
                routeAge = 0;
                route = WaterCrossing.route(map, (int) Math.floor(bx), (int) Math.floor(bz), exitX, exitZ, 40000);
                routeIdx = 0;
            }
            toExit = Math.hypot(exitX + 0.5 - bx, exitZ + 0.5 - bz);
            boolean atGoal = goal != null && Math.hypot(goal.x() + 0.5 - bx, goal.z() + 0.5 - bz) <= 2.5;
            if (atGoal && map.at(goal.x(), goal.z()) == Kind.WATER) { // the journey ends on the water: stay in the boat
                AutowalkClient.debugLine("auto-boat: the goal is on the water, staying in the boat");
                arrivedOnWater = true;
                done = true;
                return;
            }
            if ((shoreKnown && via == null && toExit <= 2.3) || atGoal) {
                go(Phase.DISMOUNT);
                return;
            }
            // Stuck against something: if land is right there and we are close to the planned exit, just get out here.
            double speed = Math.hypot(b.getDeltaMovement().x, b.getDeltaMovement().z);
            stuckTicks = speed < 0.03 ? stuckTicks + 1 : 0;
            if (stuckTicks > 40) {
                stuckTicks = 0;
                if (landNear(bx, bz) && (toExit < 12 || ++stuckRounds >= 3)) {
                    go(Phase.DISMOUNT);
                    return;
                }
                routeAge = 1000;
            }
            if (ticks > rowLimit) {
                fail("auto-boat: rowing took too long, getting out");
                return;
            }
            // Pure pursuit along the water route: aim at the furthest waypoint within 6 blocks.
            double tx = exitX + 0.5, tz = exitZ + 0.5;
            if (route != null && !route.isEmpty()) {
                int best = routeIdx;
                double bestD = Double.MAX_VALUE;
                for (int i = routeIdx; i < Math.min(route.size(), routeIdx + 12); i++) {
                    double d = Math.hypot(route.get(i)[0] + 0.5 - bx, route.get(i)[1] + 0.5 - bz);
                    if (d < bestD) { bestD = d; best = i; }
                }
                routeIdx = best;
                int aim = routeIdx;
                while (aim + 1 < route.size() && Math.hypot(route.get(aim + 1)[0] + 0.5 - bx, route.get(aim + 1)[1] + 0.5 - bz) <= 6) aim++;
                if (aim + 1 >= route.size() && shoreKnown) { // last stretch: head for the shore itself
                    tx = exitX + 0.5;
                    tz = exitZ + 0.5;
                } else {
                    tx = route.get(aim)[0] + 0.5;
                    tz = route.get(aim)[1] + 0.5;
                }
            }
            float yaw = b.getYRot();
            double rate = Float.isNaN(lastBoatYaw) ? 0 : dev.joost.autowalk.core.TurnSmoother.wrap(yaw - lastBoatYaw);
            lastBoatYaw = yaw;
            steer = AutoEat.busy() ? BoatPilot.Steer.NONE : BoatPilot.steer(yaw, rate, BoatPilot.yawTo(bx, bz, tx, tz));
        }

        private boolean landNear(double x, double z) {
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) if (map.at((int) Math.floor(x) + dx, (int) Math.floor(z) + dz) == Kind.LAND) return true;
            return false;
        }

        /**
         * A bare fist does 10 boat damage and the boat heals 1 per server tick, so on a fast server it never breaks; a sword's hit does
         * 60 (it breaks above 40), at any speed. Takes the best weapon in the pack in hand for the job.
         */
        private void equipWeapon(Minecraft mc, LocalPlayer p) {
            if (AutoFight.weaponScore(p.getMainHandItem()) > 0 || weaponFrom >= 0) return;
            var inv = p.getInventory();
            int best = -1;
            double bestScore = 0;
            for (int i = 0; i < 36; i++) {
                double sc = AutoFight.weaponScore(inv.getItem(i));
                if (sc > bestScore) {
                    best = i;
                    bestScore = sc;
                }
            }
            if (best < 0) return;
            if (best < 9) {
                inv.selected = best;
            } else {
                weaponInto = inv.selected;
                weaponFrom = best;
                mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, best, weaponInto, ClickType.SWAP, p);
            }
        }

        private void breakBoat(Minecraft mc, LocalPlayer p) {
            if (boat == null || boat.isRemoved()) {
                go(Phase.COLLECT);
                return;
            }
            equipWeapon(mc, p);
            var aimAt = boat.getBoundingBox().getCenter();
            double reach = p.getEyePosition().distanceTo(nearest(boat.getBoundingBox(), p.getEyePosition()));
            // Close in until we are right at the boat (so what it drops lands within pickup range, and the 3.0-block hit limit is no issue).
            double flat = Math.hypot(boat.getX() - p.getX(), boat.getZ() - p.getZ());
            if ((flat > 1.3 && ticks < 120) || reach > p.entityInteractionRange() - 0.35) {
                // The boat may have drifted or shot off when we got out: keep going to wherever it is now.
                walk = toward(p, boat.getX(), boat.getZ());
            } else {
                walk = Controls.NONE;
                faceTowards(p, aimAt); // punch what we are looking at
                // A fist does 1 damage = 10 boat damage; the boat heals 1 per (server) tick and breaks above 40: hit at full charge.
                if (ticks - lastAttack >= 5 && p.getAttackStrengthScale(0.5f) >= 1f) { // as soon as the punch is fully charged
                    lastAttack = ticks;
                    mc.gameMode.attack(p, boat);
                    p.swing(InteractionHand.MAIN_HAND);
                }
            }
            if (ticks > 600) {
                AutowalkClient.debugLine(String.format("auto-boat: break timed out: player %.1f,%.1f,%.1f, boat %.1f,%.1f,%.1f, reach %.2f, damage %.0f",
                        p.getX(), p.getY(), p.getZ(), boat.getX(), boat.getY(), boat.getZ(), reach, boat.getDamage()));
                failure = "auto-boat: could not break the boat to take it along";
                done = true;
            }
        }

        private static void faceTowards(LocalPlayer p, net.minecraft.world.phys.Vec3 t) {
            double dx = t.x - p.getX(), dy = t.y - p.getEyeY(), dz = t.z - p.getZ();
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
            p.setYRot(yaw);
            p.yRotO = yaw;
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
            p.xRotO = pitch;
        }

        private static net.minecraft.world.phys.Vec3 nearest(net.minecraft.world.phys.AABB box, net.minecraft.world.phys.Vec3 v) {
            return new net.minecraft.world.phys.Vec3(Math.max(box.minX, Math.min(box.maxX, v.x)), Math.max(box.minY, Math.min(box.maxY, v.y)),
                    Math.max(box.minZ, Math.min(box.maxZ, v.z)));
        }

        private void collect(Minecraft mc, LocalPlayer p) {
            ItemEntity drop = null;
            double best = 9;
            for (ItemEntity e : mc.level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(8))) {
                double d = e.distanceTo(p);
                if (e.getItem().getItem() instanceof BoatItem && d < best) {
                    best = d;
                    drop = e;
                }
            }
            if (drop == null) {
                if (ticks > 8) {
                    AutowalkClient.debugLine("auto-boat: boat back in the inventory (" + boatCount(p) + "), walking on");
                    done = true;
                }
                return;
            }
            walk = best > 0.8 ? toward(p, drop.getX(), drop.getZ()) : Controls.NONE;
            if (ticks > 120) {
                failure = "auto-boat: could not pick the boat back up";
                done = true;
            }
        }

        private static Controls toward(LocalPlayer p, double x, double z) {
            float heading = (float) BoatPilot.yawTo(p.getX(), p.getZ(), x, z);
            return new Controls(heading, true, p.isInWater() || p.horizontalCollision, false);
        }

        void input(Input in, LocalPlayer p) {
            in.forwardImpulse = 0;
            in.leftImpulse = 0;
            in.up = in.down = in.left = in.right = false;
            in.jumping = false;
            in.shiftKeyDown = shift;
            if (phase == Phase.ROW) {
                in.up = steer.forward();
                in.left = steer.left();
                in.right = steer.right();
                in.forwardImpulse = steer.forward() ? 1 : 0;
                return;
            }
            if (walk.move()) {
                float fwd = walk.forwardInput(p.getYRot()), left = walk.leftInput(p.getYRot());
                in.forwardImpulse = fwd;
                in.leftImpulse = left;
                in.up = fwd > 0.01f;
                in.down = fwd < -0.01f;
                in.left = left > 0.01f;
                in.right = left < -0.01f;
                in.jumping = walk.jump();
            } else if (p.isInWater() && !p.isPassenger()) {
                in.jumping = true; // stay afloat while busy (placing, breaking)
            }
        }
    }
}
