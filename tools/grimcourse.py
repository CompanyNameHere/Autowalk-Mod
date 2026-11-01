#!/usr/bin/env python3
"""Parkour courses 1, 2, 5 and 6 of clienttest/ParkourCourse as server console commands (for the Paper + GrimAC server in server/).

  tools/grimcourse.py build <course> <x0> <y0> <z0>   -> fill/setblock lines (append them to server/console.txt)
  tools/grimcourse.py info  <course> <x0> <y0> <z0>   -> "start x y z" and "goal x y z"

Same geometry as ParkourCourse (keep the two in step): stone pads over a water pool 10 below, fences/walls/bars/slabs/ladders/trapdoor.
"""
import sys


class Course:
    def __init__(self, n, x0, y0, z0):
        self.x0, self.y0, self.z0 = x0, y0, z0
        self.pads = []    # (x1, z1, x2, z2, y, kind)
        self.extras = []  # (x, y, z, block)
        {1: self.easy, 2: self.hard, 5: self.advanced, 6: self.advanced2, 7: self.zigzag}[n]()

    def pad(self, x1, z1, x2, z2, y, kind="stone"):
        self.pads.append((x1, z1, x2, z2, y, kind))

    def add(self, x_end, y, gap, length):
        x1 = x_end + gap + 1
        self.pad(x1, self.z0 - (1 if length >= 3 else 0), x1 + length - 1, self.z0 + (1 if length >= 3 else 0), y)
        return x1 + length - 1

    def easy(self):
        x, y, z0 = self.x0, self.y0, self.z0
        self.pad(x - 4, z0 - 2, x, z0 + 2, y)
        x = self.add(x, y, 1, 3); x = self.add(x, y, 2, 3); x = self.add(x, y, 3, 3)
        y += 1; x = self.add(x, y, 1, 3)
        y += 1; x = self.add(x, y, 2, 3)
        x = self.add(x, y, 2, 1); x = self.add(x, y, 2, 1); x = self.add(x, y, 2, 3)
        last = self.pads[-1]
        tz = last[3] + 3
        self.pad(last[2] - 2, tz, last[2], tz + 2, y)
        tz += 6
        self.pad(last[2] - 2, tz, last[2] + 2, tz + 4, y)

    def hard(self):
        x, y, z0 = self.x0, self.y0, self.z0
        self.pad(x - 6, z0 - 2, x, z0 + 2, y)
        x = self.add(x, y, 3, 4); x = self.add(x, y, 3, 4)
        x = self.add(x, y - 1, 2, 3); y -= 1
        x = self.add(x, y - 2, 3, 3); y -= 2
        y += 1; x = self.add(x, y, 1, 1)
        x = self.add(x, y, 2, 1); x = self.add(x, y, 2, 1); x = self.add(x, y, 3, 1)
        y += 1; x = self.add(x, y, 1, 3)
        last = self.pads[-1]
        tz = last[1] - 6
        self.pad(last[2] - 2, tz, last[2], tz + 2, y)
        tz -= 6
        self.pad(last[2] - 2, tz, last[2], tz + 2, y + 1)
        tz -= 5
        self.pad(last[2] - 2, tz - 2, last[2] + 2, tz + 2, y + 1)

    def advanced(self):
        x0, y, z = self.x0, self.y0, self.z0
        self.pad(x0 - 5, z - 1, x0, z + 1, y)
        for dx in (3, 6, 9, 11):
            self.pad(x0 + dx, z, x0 + dx, z, y, "fence")
        self.pad(x0 + 14, z - 1, x0 + 16, z + 1, y)
        self.pad(x0 + 19, z, x0 + 26, z, y, "fenceline")
        self.pad(x0 + 29, z - 1, x0 + 31, z + 1, y)
        cx = x0 + 34
        for yy in range(y, y + 4):
            for zz in range(z - 1, z + 2):
                for xx in range(cx + 1, cx + 4):
                    self.extras.append((xx, yy, zz, "stone"))
        for yy in range(y + 1, y + 5):
            self.extras.append((cx, yy, z, "ladder[facing=west]"))
        self.pad(cx + 1, z - 1, cx + 3, z + 1, y + 4)
        px, py = cx + 6, y + 6
        for yy in range(y, py):
            self.extras.append((px, yy, z, "stone"))
        for yy in range(y + 4, py + 1):
            self.extras.append((px, yy, z - 1, "ladder[facing=north]"))
        self.pad(px, z, px, z, py)
        self.pad(px + 3, z - 1, px + 5, z + 1, py - 1)
        self.pad(px + 8, z, px + 8, z, py - 1, "slab")
        self.pad(px + 11, z, px + 11, z, py, "slab")
        self.pad(px + 14, z - 1, px + 16, z + 1, py)

    def advanced2(self):
        x0, y, z = self.x0, self.y0, self.z0
        self.pad(x0 - 5, z - 1, x0, z + 1, y)
        self.pad(x0 + 3, z, x0 + 3, z, y, "wall")
        self.pad(x0 + 6, z, x0 + 6, z, y, "wall")
        self.pad(x0 + 9, z, x0 + 9, z, y, "pane")
        self.pad(x0 + 12, z - 1, x0 + 14, z + 1, y)
        tx = x0 + 17
        self.extras.append((tx, y, z, "oak_trapdoor[open=true,facing=west]"))
        self.pad(tx + 3, z - 1, tx + 5, z + 1, y)
        hx = tx + 5
        for xx in range(hx - 1, hx + 4):
            for zz in range(z - 1, z + 2):
                self.extras.append((xx, y + 3, zz, "stone_slab[type=top]"))
        self.pad(hx + 3, z - 1, hx + 5, z + 1, y)
        fx = hx + 8
        self.pad(fx, z, fx, z, y, "fence")
        self.pad(fx + 2, z + 2, fx + 2, z + 2, y, "fence")
        self.pad(fx + 5, z + 1, fx + 7, z + 3, y)

    def zigzag(self):
        """Course 7 (server only): 3x3 pads, gap 2, the route turning 90 deg at every pad (east, north, east, south...): flicks."""
        x, z, y = self.x0, self.z0, self.y0
        self.pad(x - 4, z - 1, x, z + 1, y)
        dirs = [(1, 0), (0, -1), (1, 0), (0, 1)] * 3
        for dx, dz in dirs:
            x, z = x + dx * 5, z + dz * 5
            self.pad(x - 1, z - 1, x + 1, z + 1, y)

    def commands(self):
        lo = min(p[4] for p in self.pads)
        hi = max([self.y0] + [p[4] + 2 for p in self.pads] + [e[1] for e in self.extras])
        min_x, max_x = self.x0 - 10, max([self.x0] + [p[2] + 6 for p in self.pads])
        min_z, max_z = min([self.z0] + [p[1] - 6 for p in self.pads]), max([self.z0] + [p[3] + 6 for p in self.pads])
        out = [f"forceload add {min_x} {min_z} {max_x} {max_z}"]
        for x in range(min_x, max_x + 1, 16):
            for z in range(min_z, max_z + 1, 16):
                x2, z2 = min(x + 15, max_x), min(z + 15, max_z)
                out.append(f"fill {x} {lo - 10} {z} {x2} {hi + 8} {z2} air")
                out.append(f"fill {x} {lo - 13} {z} {x2} {lo - 11} {z2} water")
                out.append(f"fill {x} {lo - 14} {z} {x2} {lo - 14} {z2} stone")
        for x, y, z, b in self.extras:
            out.append(f"setblock {x} {y} {z} {b}")
        for x1, z1, x2, z2, y, kind in self.pads:
            if kind == "fenceline":
                for x in range(x1, x2 + 1):
                    e, w = str(x < x2).lower(), str(x > x1).lower()
                    out.append(f"setblock {x} {y} {z1} oak_fence[east={e},west={w}]")
                continue
            block = {"fence": "oak_fence", "wall": "cobblestone_wall", "pane": "iron_bars", "slab": "stone_slab"}.get(kind, "stone")
            out.append(f"fill {x1} {y} {z1} {x2} {y} {z2} {block}")
        return out

    def start(self):
        return self.x0 - 1.5, self.y0 + 1, self.z0 + 0.5

    def goal(self):
        x1, z1, x2, z2, y, _ = self.pads[-1]
        return (x1 + x2) // 2, y + 1, (z1 + z2) // 2


if __name__ == "__main__":
    what, n, x0, y0, z0 = sys.argv[1], *map(int, sys.argv[2:6])
    c = Course(n, x0, y0, z0)
    if what == "build":
        print("\n".join(c.commands()))
    else:
        print("start %.1f %.1f %.1f" % c.start())
        print("goal %d %d %d" % c.goal())
