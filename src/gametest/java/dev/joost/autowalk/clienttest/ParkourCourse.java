package dev.joost.autowalk.clienttest;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/**
 * A parkour course for the parkour mode (-Pautowalk.parkourtest=true): stone platforms 10 blocks above a water pool (a missed jump lands
 * in water and the attempt starts over). Along +x: gaps of 1, 2 and 3; jumps up a block across a gap; single-block pillars; a 90 degree turn;
 * a last 3-gap to the finish. Built at (x0, y0, z0) = the start platform's walking surface.
 */
final class ParkourCourse {
    /** One platform: block range on the walking layer (y is the top block's y). */
    record Pad(int x1, int z1, int x2, int z2, int y, String label, String kind) {
        Pad(int x1, int z1, int x2, int z2, int y, String label) {
            this(x1, z1, x2, z2, y, label, "stone");
        }

        /** Where the feet stand on it, above the block's own y: a fence's top is 1.5 up, a bottom slab's 0.5, anything else 1. */
        double feet() {
            return y + switch (kind) {
                case "fence", "wall" -> 1.5;
                case "slab" -> 0.5;
                default -> 1.0;
            };
        }
    }

    /** Blocks that are not walking surfaces: walls under raised pads, ladders. */
    private final List<Object[]> extras = new ArrayList<>();

    final List<Pad> pads = new ArrayList<>();
    final int x0, y0, z0;

    ParkourCourse(int x0, int y0, int z0) {
        this(x0, y0, z0, 1);
    }

    /** {@code level} 2: the harder course (a 4-gap at full sprint, drops across gaps, pillar runs, turns both ways). */
    ParkourCourse(int x0, int y0, int z0, int level) {
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        if (level >= 7) {
            neo();
            return;
        }
        if (level >= 6) {
            advanced2();
            return;
        }
        if (level >= 5) {
            advanced();
            return;
        }
        if (level >= 4) {
            generated(Long.getLong("autowalk.parkour.seed", 1L), Integer.getInteger("autowalk.parkour.length", 60));
            return;
        }
        if (level >= 3) {
            shortcuts();
            return;
        }
        if (level >= 2) {
            hard();
            return;
        }
        int x = x0, y = y0;
        pads.add(new Pad(x - 4, z0 - 2, x, z0 + 2, y, "start"));
        x = add(x, y, 1, 3, "gap 1");
        x = add(x, y, 2, 3, "gap 2");
        x = add(x, y, 3, 3, "gap 3");
        x = add(x, ++y, 1, 3, "up 1 across gap 1");
        x = add(x, ++y, 2, 3, "up 1 across gap 2");
        x = add(x, y, 2, 1, "pillar after gap 2");
        x = add(x, y, 2, 1, "pillar after gap 2 again");
        x = add(x, y, 2, 3, "gap 2 off a pillar");
        // turn: the next pads run along +z from the end of this one
        int tz = z0;
        Pad last = pads.get(pads.size() - 1);
        tz = last.z2 + 3; // gap 2 sideways
        pads.add(new Pad(last.x2 - 2, tz, last.x2, tz + 2, y, "turn: gap 2 to the side"));
        tz += 2 + 4; // gap 3
        pads.add(new Pad(last.x2 - 2, tz, last.x2 + 2, tz + 4, y, "finish after gap 3"));
    }

    private void hard() {
        int x = x0, y = y0;
        pads.add(new Pad(x - 6, z0 - 2, x, z0 + 2, y, "start (run-up)"));
        x = add(x, y, 3, 4, "gap 3");
        x = add(x, y, 3, 4, "gap 3 again (Baritone plans gap jumps of up to 3 air blocks; a 4-gap is never planned)");
        x = add(x, y - 1, 2, 3, "down 1 across gap 2");
        y -= 1;
        x = add(x, y - 2, 3, 3, "down 2 across gap 3");
        y -= 2;
        x = add(x, ++y, 1, 1, "up 1 to a pillar");
        x = add(x, y, 2, 1, "pillar run 1");
        x = add(x, y, 2, 1, "pillar run 2");
        x = add(x, y, 3, 1, "pillar run 3 (gap 3)");
        x = add(x, ++y, 1, 3, "up 1 off a pillar");
        Pad last = pads.get(pads.size() - 1);
        int tz = last.z1 - 3 - 3; // turn the other way: gap 2 toward -z
        pads.add(new Pad(last.x2 - 2, tz, last.x2, tz + 2, y, "turn left: gap 2"));
        tz -= 3 + 3; // gap 3 on along -z
        pads.add(new Pad(last.x2 - 2, tz, last.x2, tz + 2, y + 1, "up 1 across gap 3"));
        tz -= 5; // the finish pad's near side 2 blocks on (a slip here once made it a 4-gap)
        pads.add(new Pad(last.x2 - 2, tz - 2, last.x2 + 2, tz + 2, y + 1, "finish after gap 2"));
    }



    /**
     * Course 6, more advanced parkour: cobblestone wall posts (0.5 wide, 1.5 high), iron-bar posts (0.125 wide, 1 high), the top of an open
     * trapdoor (a 3/16 edge), a gap under a low ceiling (top slabs: 0.7 of rise left), fence posts diagonally apart. (Neos: course 7.)
     */
    private void advanced2() {
        int y = y0, z = z0;
        pads.add(new Pad(x0 - 5, z - 1, x0, z + 1, y, "start"));
        pads.add(new Pad(x0 + 3, z, x0 + 3, z, y, "wall post up 0.5 across 2", "wall"));
        pads.add(new Pad(x0 + 6, z, x0 + 6, z, y, "wall post to wall post", "wall"));
        pads.add(new Pad(x0 + 9, z, x0 + 9, z, y, "iron bars post (0.125 wide), down 0.5", "pane"));
        pads.add(new Pad(x0 + 12, z - 1, x0 + 14, z + 1, y, "stone, level across 2"));
        int tx = x0 + 17;
        extras.add(new Object[] {new BlockPos(tx, y, z), Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN, true).setValue(net.minecraft.world.level.block.TrapDoorBlock.FACING, net.minecraft.core.Direction.WEST)});
        pads.add(new Pad(tx, z, tx, z, y, "top of an open trapdoor", "trapdoor"));
        pads.add(new Pad(tx + 3, z - 1, tx + 5, z + 1, y, "stone after the trapdoor"));
        // head hitter: top slabs 2.5 above the feet over the take-off edge and the gap
        int hx = tx + 5;
        for (int xx = hx - 1; xx <= hx + 3; xx++)
            for (int zz = z - 1; zz <= z + 1; zz++)
                extras.add(new Object[] {new BlockPos(xx, y + 3, zz), Blocks.STONE_SLAB.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.SlabBlock.TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP)});
        pads.add(new Pad(hx + 3, z - 1, hx + 5, z + 1, y, "under a low ceiling across 2"));
        // fence posts diagonally apart
        int fx = hx + 8;
        pads.add(new Pad(fx, z, fx, z, y, "fence post up 0.5 across 2", "fence"));
        pads.add(new Pad(fx + 2, z + 2, fx + 2, z + 2, y, "fence post diagonally (2, 2)", "fence"));
        pads.add(new Pad(fx + 5, z + 1, fx + 7, z + 3, y, "stone off the post"));
        pads.set(pads.size() - 1, new Pad(fx + 5, z + 1, fx + 7, z + 3, y, "stone off the post (finish)"));
    }

    /**
     * Course 7, neos: round the end of a wall in the air. A 1-wide run-up strip ends against a long wall (4 above the feet, 7 blocks long,
     * reaching back the other way), its open end flush with the strip; the next strip starts right behind the wall. The walker runs along the
     * strip, jumps, strafes out past the wall's end face and back in. Then the same round a second wall whose open end is on the other side
     * (the other strafe). Then a 1x1 pad beside a 1x1 pillar 5 high with a 1x1 landing right behind it: a neo with no run-up (step to the
     * pad's corner, a standing jump aimed out, strafe back in). A gap of 2 to the finish. No way round on foot, none over the walls.
     */
    private void neo() {
        int y = y0, z = z0;
        pads.add(new Pad(x0 - 6, z, x0, z, y, "start (run-up strip)"));
        for (int zz = z - 6; zz <= z; zz++) // wall 1: its open end at z's +z face
            for (int yy = y; yy <= y + 4; yy++) extras.add(new Object[] {new BlockPos(x0 + 1, yy, zz), Blocks.STONE_BRICKS.defaultBlockState()});
        pads.add(new Pad(x0 + 2, z, x0 + 6, z, y, "neo round the +z end (strip behind the wall)"));
        for (int zz = z; zz <= z + 6; zz++) // wall 2: its open end at z's -z face
            for (int yy = y; yy <= y + 4; yy++) extras.add(new Object[] {new BlockPos(x0 + 7, yy, zz), Blocks.STONE_BRICKS.defaultBlockState()});
        pads.add(new Pad(x0 + 8, z, x0 + 10, z, y, "neo round the -z end"));
        pads.add(new Pad(x0 + 13, z, x0 + 13, z, y, "gap 2 onto a 1x1 beside a pillar"));
        for (int yy = y; yy <= y + 4; yy++) extras.add(new Object[] {new BlockPos(x0 + 14, yy, z), Blocks.STONE_BRICKS.defaultBlockState()});
        pads.add(new Pad(x0 + 15, z, x0 + 15, z, y, "neo from a 1x1 round a 1x1 pillar"));
        pads.add(new Pad(x0 + 18, z - 1, x0 + 20, z + 1, y, "gap 2 (finish)"));
    }

    /**
     * Course 5, advanced parkour (what is it possible to do with non-full blocks): single fence posts (1.5 high, a 0.25-wide post to land on),
     * a fence line to run along, a ladder across a gap to jump onto and climb, a ladder on a pillar's side reached along the wall, slab hops
     * (half heights). Each needs the real collision shapes, not whole blocks.
     */
    private void advanced() {
        int y = y0, z = z0;
        pads.add(new Pad(x0 - 5, z - 1, x0, z + 1, y, "start"));
        // A. fence posts (single posts do not connect): up 0.5 onto the first across a 2-gap, post to post, down 0.5 onto stone
        pads.add(new Pad(x0 + 3, z, x0 + 3, z, y, "fence post up 0.5 across 2", "fence"));
        pads.add(new Pad(x0 + 6, z, x0 + 6, z, y, "fence post to post (3 apart)", "fence"));
        pads.add(new Pad(x0 + 9, z, x0 + 9, z, y, "fence post to post (3 apart) again", "fence"));
        pads.add(new Pad(x0 + 11, z, x0 + 11, z, y, "fence post to post (2 apart)", "fence"));
        pads.add(new Pad(x0 + 14, z - 1, x0 + 16, z + 1, y, "down 0.5 off a post"));
        // B. a fence line (connected: a 0.25-wide beam 1.5 high): up onto its end across 2, along it, down onto stone
        pads.add(new Pad(x0 + 19, z, x0 + 26, z, y, "fence line: up 0.5 across 2, run along", "fence"));
        pads.add(new Pad(x0 + 29, z - 1, x0 + 31, z + 1, y, "down off the fence line across 2"));
        // C. ladder across a 2-gap on the face of a column 4 up: jump onto it, climb, step onto the top
        int cx = x0 + 34;
        for (int yy = y; yy <= y + 3; yy++)
            for (int zz = z - 1; zz <= z + 1; zz++)
                for (int xx = cx + 1; xx <= cx + 3; xx++) extras.add(new Object[] {new BlockPos(xx, yy, zz), Blocks.STONE.defaultBlockState()});
        for (int yy = y + 1; yy <= y + 4; yy++)
            extras.add(new Object[] {new BlockPos(cx, yy, z), Blocks.LADDER.defaultBlockState().setValue(net.minecraft.world.level.block.LadderBlock.FACING, net.minecraft.core.Direction.WEST)});
        pads.add(new Pad(cx + 1, z - 1, cx + 3, z + 1, y + 4, "ladder across a 2-gap, climb 4"));
        // D. ladder on the north face of a 1x1 pillar, reached along the wall (from its side) across a 2-gap, climbed 2 more
        int px = cx + 6, py = y + 6;
        for (int yy = y; yy < py; yy++) extras.add(new Object[] {new BlockPos(px, yy, z), Blocks.STONE.defaultBlockState()});
        for (int yy = y + 4; yy <= py; yy++)
            extras.add(new Object[] {new BlockPos(px, yy, z - 1), Blocks.LADDER.defaultBlockState().setValue(net.minecraft.world.level.block.LadderBlock.FACING, net.minecraft.core.Direction.NORTH)});
        pads.add(new Pad(px, z, px, z, py, "ladder side: along the wall onto a pillar's ladder, climb"));
        // E. slabs: down 1 across 2 onto stone, a bottom slab down 0.5, up 1 across 2 onto a slab, up 0.5 across 2 onto stone
        pads.add(new Pad(px + 3, z - 1, px + 5, z + 1, py - 1, "down 1 across 2"));
        pads.add(new Pad(px + 8, z, px + 8, z, py - 1, "bottom slab, down 0.5 across 2", "slab"));
        pads.add(new Pad(px + 11, z, px + 11, z, py, "bottom slab up 1 across 2", "slab"));
        pads.add(new Pad(px + 14, z - 1, px + 16, z + 1, py, "up 0.5 across 2 onto stone (finish)"));
    }

    /**
     * Course 4: a long, hard, seeded course of {@code count} obstacles, each one a jump a player can make (by the run-up it gets): level gaps
     * 1-4, up a block across 1-3, down 1-2 across 1-4, diagonal gaps (landing 1-2 to the side), pillar chains, 1-wide beams, landings of 1x1 to 3x3,
     * turns left and right. No walk-round: every obstacle has to be jumped. The pad label is the obstacle ("gap3 1x1", "up2", "diag3+1", ...).
     * Heights stay within y0-10..y0+4; pads never come within 2 blocks of an earlier pad other than the one before (no accidental short cuts).
     */
    private void generated(long seed, int count) {
        var r = new java.util.Random(seed);
        Pad cur = new Pad(x0 - 5, z0 - 1, x0, z0 + 1, y0, "start");
        pads.add(cur);
        int dir = 0, leg = 0; // 0 = +x, 1 = +z, 2 = -z
        int made = 0;
        while (made < count) {
            Pad next = null;
            int ndir = dir;
            for (int tries = 0; tries < 60 && next == null; tries++) {
                ndir = dir;
                if (dir == 0 && r.nextDouble() < 0.2) ndir = r.nextBoolean() ? 1 : 2;
                else if (dir != 0 && (leg >= 4 || r.nextDouble() < 0.35)) ndir = 0;
                if (tries > 40) ndir = 0;
                next = obstacle(r, cur, ndir);
                if (next != null && !clear(next)) next = null;
            }
            if (next == null) { // boxed in: a plain gap 1 straight on
                next = place(cur, 0, 1, 0, 2, 2, 0, "gap1 2x2");
                ndir = 0;
            }
            pads.add(next);
            leg = ndir == dir ? leg + 1 : 0;
            dir = ndir;
            cur = next;
            made++;
        }
        Pad f = pads.get(pads.size() - 1);
        pads.set(pads.size() - 1, new Pad(f.x1(), f.z1(), f.x2(), f.z2(), f.y(), f.label() + " (finish)"));
    }

    /** One random obstacle from {@code cur} toward {@code dir}, kept within what the run-up allows, or null. */
    private Pad obstacle(java.util.Random r, Pad cur, int dir) {
        int run = dir == 0 ? cur.x2() - cur.x1() + 1 : cur.z2() - cur.z1() + 1; // run-up along the jump
        double u = r.nextDouble();
        int gap, dy = 0, side = 0;
        String type;
        if (u < 0.30) { // level gap
            gap = 1 + r.nextInt(run >= 4 ? 4 : run >= 2 ? 3 : 2);
            type = "gap" + gap;
        } else if (u < 0.45) { // up a block
            gap = 1 + r.nextInt(run >= 4 ? 3 : run >= 2 ? 2 : 1);
            dy = 1;
            type = "up" + gap;
        } else if (u < 0.62) { // down 1 or 2
            dy = r.nextDouble() < 0.6 ? -1 : -2;
            gap = 1 + r.nextInt(run >= 2 ? 4 : 3);
            type = "down" + -dy + "x" + gap;
        } else if (u < 0.77) { // diagonal: the landing 1-2 to the side
            side = (r.nextBoolean() ? 1 : -1) * (1 + r.nextInt(2));
            gap = 1 + r.nextInt(Math.abs(side) == 2 ? 2 : run >= 2 ? 3 : 2);
            type = "diag" + gap + (side > 0 ? "+" : "") + side;
        } else if (u < 0.90) { // a pillar (chains come from pillars in a row)
            gap = 1 + r.nextInt(run >= 2 ? 3 : 2);
            if (r.nextDouble() < 0.3) dy = r.nextBoolean() ? 1 : -1;
            if (dy == 1 && gap > 2) gap = 2;
            return place(cur, dir, gap, dy, 1, 1, 0, "pillar" + gap + (dy > 0 ? " up" : dy < 0 ? " down" : ""));
        } else { // a 1-wide beam to run along
            gap = 1 + r.nextInt(2);
            return place(cur, dir, gap, 0, 4 + r.nextInt(4), 1, 0, "beam gap" + gap);
        }
        int y = cur.y() + dy;
        if (y > y0 + 4 || y < y0 - 10) return null;
        int along, across;
        double z = r.nextDouble();
        if (z < 0.3) { along = 1; across = 1; } else if (z < 0.6) { along = 2; across = 2; } else { along = 3; across = 3; }
        if (gap >= 4) along = Math.max(along, 2);
        return place(cur, dir, gap, dy, along, across, side, type + " " + along + "x" + across);
    }

    /**
     * The landing pad {@code gap} air blocks past {@code cur}'s edge toward {@code dir}, {@code along} deep, {@code across} wide. {@code side}
     * 0: centred on cur; +-1: just beside cur's side edge (a diagonal jump, no overlap across); +-2: one more block aside.
     */
    private Pad place(Pad cur, int dir, int gap, int dy, int along, int across, int side, String label) {
        int y = cur.y() + dy;
        if (y > y0 + 4 || y < y0 - 10) return null;
        boolean alongX = dir == 0;
        int lo = alongX ? cur.z1() : cur.x1(), hi = alongX ? cur.z2() : cur.x2(); // cur's extent across the jump
        int a1 = side == 0 ? (lo + hi) / 2 - (across - 1) / 2 : side > 0 ? hi + side : lo + side - across + 1;
        int a2 = a1 + across - 1;
        if (dir == 0) {
            int x1 = cur.x2() + gap + 1;
            return new Pad(x1, a1, x1 + along - 1, a2, y, label);
        }
        if (dir == 1) {
            int z1 = cur.z2() + gap + 1;
            return new Pad(a1, z1, a2, z1 + along - 1, y, label);
        }
        int z2 = cur.z1() - gap - 1;
        return new Pad(a1, z2 - along + 1, a2, z2, y, label);
    }

    /** At least 2 air blocks (and no shared column within 3) from every pad but the last one. */
    private boolean clear(Pad n) {
        for (int i = 0; i < pads.size() - 1; i++) {
            Pad p = pads.get(i);
            int dx = Math.max(0, Math.max(p.x1() - n.x2(), n.x1() - p.x2())), dz = Math.max(0, Math.max(p.z1() - n.z2(), n.z1() - p.z2()));
            if (Math.max(dx, dz) <= 2) return false;
            if (dx <= 1 && dz <= 1) return false;
        }
        // and not overlapping or touching the pad it comes from
        Pad c = pads.get(pads.size() - 1);
        int dx = Math.max(0, Math.max(c.x1() - n.x2(), n.x1() - c.x2())), dz = Math.max(0, Math.max(c.z1() - n.z2(), n.z1() - c.z2()));
        return Math.max(dx, dz) >= 2;
    }

    /**
     * Course 3: every gap can also be walked round (a U walkway on the +z side), so the path-finder always has a route and parkour mode's
     * own jumps can only come as shortcuts: down 1 across gap 3, up 1 across gap 3 (both beyond Baritone's parkour moves), down 2 across gap 2
     * (free), then down 3 across gap 2, which costs a heart as a jump and must be walked round.
     */
    private void shortcuts() {
        int y = y0;
        Pad near = new Pad(x0 - 4, z0 - 2, x0, z0 + 2, y, "start");
        pads.add(near);
        near = round(near, 3, -1, 1, "down 1 across gap 3");
        near = round(near, 3, 1, -1, "up 1 across gap 3");
        near = round(near, 2, -2, 1, "down 2 across gap 2");
        near = round(near, 2, -3, -1, "down 3 across gap 2 (walk round: the jump costs a heart)");
        pads.add(new Pad(near.x1, near.z1, near.x2, near.z2, near.y, "finish"));
    }

    /**
     * The next 5x5 pad {@code gap} blocks on along +x, {@code dy} up or down, and a walkway round the gap on side {@code side} (+1 = +z):
     * out 8 blocks from the near pad's east end, across, back in to the far pad's west end (about 20 blocks more than the jump). Sides
     * alternate so walkways of neighbouring sections never touch.
     */
    private Pad round(Pad near, int gap, int dy, int side, String label) {
        Pad far = new Pad(near.x2 + gap + 1, z0 - 2, near.x2 + gap + 5, z0 + 2, near.y + dy, label);
        pads.add(far);
        int out = side > 0 ? z0 + 3 : z0 - 3, deep = z0 + side * 10;
        pads.add(new Pad(near.x2 - 1, Math.min(out, deep), near.x2, Math.max(out, deep), near.y, "walkway out"));
        int xa = near.x2 - 1, xb = far.x1 + 1, steps = Math.abs(dy), mid = (xa + xb) / 2;
        for (int x = xa; x <= xb; x++) { // one block a step, in the middle of the walkway
            int k = Math.max(0, Math.min(steps, x - mid + 1));
            pads.add(new Pad(x, Math.min(deep, deep + side), x, Math.max(deep, deep + side), near.y + Integer.signum(dy) * k, "walkway across"));
        }
        pads.add(new Pad(far.x1, Math.min(out, deep), far.x1 + 1, Math.max(out, deep), far.y, "walkway back"));
        return far;
    }

    private int add(int xEnd, int y, int gap, int len, String label) {
        int x1 = xEnd + gap + 1;
        pads.add(new Pad(x1, z0 - (len >= 3 ? 1 : 0), x1 + len - 1, z0 + (len >= 3 ? 1 : 0), y, label));
        return x1 + len - 1;
    }

    /** The lowest walking surface on the course (below it by 2 = fell). */
    int minY() {
        return pads.stream().mapToInt(Pad::y).min().orElse(y0);
    }

    Pad finish() {
        return pads.get(pads.size() - 1);
    }

    /** Server thread: clear the air above, lay the pool, place the pads. */
    void build(ServerLevel level) {
        int minX = x0 - 10, maxX = x0, minZ = z0, maxZ = z0, lo = minY(), hi = y0;
        for (Pad p : pads) {
            hi = Math.max(hi, p.y + 2);
            maxX = Math.max(maxX, p.x2 + 6);
            minZ = Math.min(minZ, p.z1 - 6);
            maxZ = Math.max(maxZ, p.z2 + 6);
        }
        for (int x = minX; x <= maxX; x++)
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = lo - 10; y <= hi + 8; y++) level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                for (int y = lo - 13; y <= lo - 11; y++) level.setBlock(new BlockPos(x, y, z), Blocks.WATER.defaultBlockState(), 2);
                level.setBlock(new BlockPos(x, lo - 14, z), Blocks.STONE.defaultBlockState(), 2);
            }
        for (Object[] e : extras) level.setBlock((BlockPos) e[0], (net.minecraft.world.level.block.state.BlockState) e[1], 2 | 16);
        for (Pad p : pads)
            for (int x = p.x1; x <= p.x2; x++)
                for (int z = p.z1; z <= p.z2; z++) {
                    if (p.kind.equals("trapdoor")) continue; // placed with the extras (its facing)
                    var st = switch (p.kind) {
                        case "fence" -> Blocks.OAK_FENCE.defaultBlockState();
                        case "wall" -> Blocks.COBBLESTONE_WALL.defaultBlockState();
                        case "pane" -> Blocks.IRON_BARS.defaultBlockState();
                        case "slab" -> Blocks.STONE_SLAB.defaultBlockState();
                        default -> Blocks.STONE.defaultBlockState();
                    };
                    level.setBlock(new BlockPos(x, p.y, z), st, 2 | 16);
                }
        for (Pad p : pads) // fences: join up with their neighbours (a fence line is one beam)
            if (p.kind.equals("fence") || p.kind.equals("wall") || p.kind.equals("pane"))
                for (int x = p.x1; x <= p.x2; x++)
                    for (int z = p.z1; z <= p.z2; z++) {
                        var pos = new BlockPos(x, p.y, z);
                        level.setBlock(pos, net.minecraft.world.level.block.Block.updateFromNeighbourShapes(level.getBlockState(pos), level, pos), 2 | 16);
                    }
    }

    /** Index of the furthest pad the walker has stood on (by its feet position), or -1. */
    int padAt(double px, double py, double pz) {
        for (int i = pads.size() - 1; i >= 0; i--) {
            Pad p = pads.get(i);
            if (px >= p.x1 - 0.3 && px <= p.x2 + 1.3 && pz >= p.z1 - 0.3 && pz <= p.z2 + 1.3 && Math.abs(py - p.feet()) < 0.3) return i;
        }
        return -1;
    }
}
