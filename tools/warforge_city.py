#!/usr/bin/env python3
"""Build the urban siege set in a disposable flat wf_showcase_ world.

  warforge_city.py --port 25583        force-load the set and build it through stage_command (~20 s)
  warforge_city.py --dry-run          print the commands

Run it in a fresh flat wf_showcase_ world BEFORE staging the cast: it clears the whole set volume, which would
remove citadels and camps. stage_command refuses other worlds. Deterministic (seeded). Matches scenes/city_siege.json:

  avenue E-W        z -6..3        cross streets  x -6..1, 30..37      north street  z 25..32
  attacker camp     x 6..29  z 4..24  (ruined car park, siege camp at 22,-60,10; chunk 1,0)
  defender HQ       x 38..58 z 4..24  (fortified U block around a courtyard, citadel at 44,-60,10; chunk 2,0)
  low shops south of the avenue (camera side), towers north/east as the skyline.
"""
import argparse
import json
import random
import sys

G = -61            # flat-world grass layer; streets replace it
Y = G + 1          # first air layer (feet)
LIMIT = 32768      # commandModificationBlockLimit default
BOUNDS = (-96, -80, 143, 95)  # 240 x 176; 165 forced chunks, below vanilla's 256-chunk limit


class City:
    def __init__(self, seed=11):
        self.cmds = []
        self.rng = random.Random(seed)

    # --- primitives -------------------------------------------------------------------------------------------
    def fill(self, x1, y1, z1, x2, y2, z2, block, mode=""):
        x1, x2 = sorted((x1, x2)); y1, y2 = sorted((y1, y2)); z1, z2 = sorted((z1, z2))
        dims = [x2 - x1 + 1, y2 - y1 + 1, z2 - z1 + 1]
        if dims[0] * dims[1] * dims[2] > LIMIT:
            axis = dims.index(max(dims))
            lo, hi = [x1, y1, z1], [x2, y2, z2]
            mid = (lo[axis] + hi[axis]) // 2
            a_hi, b_lo = list(hi), list(lo)
            a_hi[axis], b_lo[axis] = mid, mid + 1
            self.fill(*lo, *a_hi, block, mode)
            self.fill(*b_lo, *hi, block, mode)
            return
        self.cmds.append(f"fill {x1} {y1} {z1} {x2} {y2} {z2} {block} {mode}".rstrip())

    def set(self, x, y, z, block):
        self.cmds.append(f"setblock {x} {y} {z} {block}")

    def chance(self, p):
        return self.rng.random() < p

    # --- ground -----------------------------------------------------------------------------------------------
    def ground(self):
        x1, z1, x2, z2 = BOUNDS
        self.fill(x1, Y, z1, x2, Y + 95, z2, "air")
        self.fill(x1, G, z1, x2, G, z2, "smooth_stone")
        self.fill(x1, G - 1, z1, x2, G - 1, z2, "stone")

    def road_ew(self, z1, z2, x1=BOUNDS[0], x2=BOUNDS[2]):
        """Sidewalk 2, road, sidewalk 2; dashed yellow centre, white edge lines, curbs."""
        self.fill(x1, G, z1, x2, G, z2, "smooth_stone")
        self.fill(x1, G, z1 + 2, x2, G, z2 - 2, "gray_concrete")
        self.fill(x1, G, z1 + 2, x2, G, z1 + 2, "light_gray_concrete")
        self.fill(x1, G, z2 - 2, x2, G, z2 - 2, "light_gray_concrete")
        mid = (z1 + z2) // 2
        for x in range(x1, x2 + 1, 6):
            self.fill(x, G, mid, min(x + 2, x2), G, mid, "yellow_concrete")

    def road_ns(self, x1, x2, z1=BOUNDS[1], z2=BOUNDS[3]):
        self.fill(x1, G, z1, x2, G, z2, "smooth_stone")
        self.fill(x1 + 1, G, z1, x2 - 1, G, z2, "gray_concrete")
        mid = (x1 + x2) // 2
        for z in range(z1, z2 + 1, 6):
            self.fill(mid, G, z, mid, G, min(z + 2, z2), "yellow_concrete")

    def crosswalk_x(self, x1, x2, z1, z2):
        """Zebra across an E-W road at x1..x2."""
        for z in range(z1, z2 + 1, 2):
            self.fill(x1, G, z, x2, G, z, "white_concrete")

    def crosswalk_z(self, x1, x2, z1, z2):
        for x in range(x1, x2 + 1, 2):
            self.fill(x, G, z1, x, G, z2, "white_concrete")

    # --- street furniture -------------------------------------------------------------------------------------
    def lamp(self, x, z, face="south"):
        self.fill(x, Y, z, x, Y + 4, z, "polished_blackstone_wall")
        self.set(x, Y + 5, z, "polished_blackstone_slab")
        dx = {"east": 1, "west": -1}.get(face, 0)
        dz = {"south": 1, "north": -1}.get(face, 0)
        self.set(x + dx, Y + 5, z + dz, "polished_blackstone_slab")
        self.set(x + dx, Y + 4, z + dz, "lantern[hanging=true]")

    def tree(self, x, z):
        self.fill(x - 1, G, z - 1, x + 1, G, z + 1, "coarse_dirt")
        self.fill(x - 1, Y, z - 1, x + 1, Y, z + 1, "stone_brick_wall")
        self.set(x, Y, z, "air")
        self.fill(x, Y, z, x, Y + 3, z, "spruce_log")
        self.fill(x - 2, Y + 3, z - 2, x + 2, Y + 4, z + 2, "oak_leaves[persistent=true]")
        self.fill(x - 1, Y + 5, z - 1, x + 1, Y + 5, z + 1, "oak_leaves[persistent=true]")
        for cx, cz in ((-2, -2), (2, -2), (-2, 2), (2, 2)):
            self.set(x + cx, Y + 4, z + cz, "air")

    def bench(self, x, z, axis="x"):
        if axis == "x":
            self.fill(x, Y, z, x + 2, Y, z, "spruce_stairs[facing=north]")
        else:
            self.fill(x, Y, z, x, Y, z + 2, "spruce_stairs[facing=west]")

    def hydrant(self, x, z):
        self.set(x, Y, z, "red_terracotta")
        self.set(x, Y + 1, z, "red_concrete_powder")

    def car(self, x, z, axis="x", colour="red", wreck=False):
        """5 long, 2 wide: wheels at the corners, glass cabin; wrecks are blackened with smoke."""
        body = "blackstone" if wreck else f"{colour}_concrete"
        glass = "air" if wreck else "black_stained_glass_pane"
        L = [(i, j) for i in range(5) for j in range(2)]
        for i, j in L:
            px, pz = (x + i, z + j) if axis == "x" else (x + j, z + i)
            wheel = i in (0, 4)
            self.set(px, Y, pz, "black_terracotta" if wheel else body)
            top = body if i in (0, 4) else glass
            if wreck and i in (1, 3):
                top = "coal_block" if self.chance(0.5) else "air"
            self.set(px, Y + 1, pz, top)
            if 1 <= i <= 3 and not wreck:
                self.set(px, Y + 2, pz, f"{colour}_carpet")
        if wreck:
            cx, cz = (x + 2, z) if axis == "x" else (x, z + 2)
            self.set(cx, G, cz, "hay_block")
            self.set(cx, Y, cz, "campfire[signal_fire=true,lit=true]")

    def bus(self, x, z):
        """Burned-out bus across the avenue: attacker cover."""
        self.fill(x, Y, z, x + 2, Y + 2, z + 10, "white_concrete")
        self.fill(x, Y + 1, z + 1, x + 2, Y + 1, z + 9, "gray_stained_glass_pane")
        self.fill(x + 1, Y + 1, z + 1, x + 1, Y + 1, z + 9, "air")
        self.fill(x, Y + 2, z, x + 2, Y + 2, z + 10, "light_gray_concrete")
        for zz in (z + 1, z + 9):
            self.set(x, Y, zz, "black_terracotta")
            self.set(x + 2, Y, zz, "black_terracotta")
        self.fill(x, Y + 2, z + 4, x + 2, Y + 2, z + 6, "air")   # scorched roof hole
        self.set(x + 1, Y, z + 5, "campfire[signal_fire=true,lit=true]")
        self.set(x + 1, G, z + 5, "hay_block")

    def sandbags(self, x1, z1, x2, z2, h=2):
        if h > 1:
            self.fill(x1, Y, z1, x2, Y + h - 2, z2, "packed_mud")
        self.fill(x1, Y + h - 1, z1, x2, Y + h - 1, z2, "mud_brick_slab")

    def barrier(self, x1, z1, x2, z2):
        """Jersey barrier line, 1.5 high like the sandbags: hides a kneeling player, a standing one's head shows."""
        self.fill(x1, Y, z1, x2, Y, z2, "polished_andesite")
        self.fill(x1, Y + 1, z1, x2, Y + 1, z2, "polished_andesite_slab")

    def wire(self, x1, z1, x2, z2):
        self.fill(x1, Y, z1, x2, Y, z2, "iron_bars")

    def rubble(self, x, z, r=2):
        for dx in range(-r, r + 1):
            for dz in range(-r, r + 1):
                d = abs(dx) + abs(dz)
                if d > r + 1 or not self.chance(0.75 - 0.15 * d):
                    continue
                block = self.rng.choice(["cobblestone", "andesite", "gravel", "cobbled_deepslate", "stone_bricks",
                                         "cracked_stone_bricks", "tuff"])
                self.set(x + dx, Y, z + dz, block)
                if d <= r - 1 and self.chance(0.5):
                    self.set(x + dx, Y + 1, z + dz, self.rng.choice(["cobblestone_slab", "andesite_slab", "gravel"]))

    def crater(self, x, z, r=2):
        for dx in range(-r, r + 1):
            for dz in range(-r, r + 1):
                if dx * dx + dz * dz <= r * r:
                    self.set(x + dx, G, z + dz, self.rng.choice(["coarse_dirt", "gravel", "rooted_dirt"]))
                    if dx * dx + dz * dz <= (r - 1) ** 2:
                        self.set(x + dx, G, z + dz, "air")
                        self.set(x + dx, G - 1, z + dz, "coarse_dirt")

    def crates(self, x, z):
        self.set(x, Y, z, "barrel[facing=up]")
        self.set(x + 1, Y, z, "spruce_planks")
        self.set(x, Y + 1, z, "spruce_slab")
        self.set(x, Y, z + 1, "composter")

    # --- buildings --------------------------------------------------------------------------------------------
    STYLES = [
        # wall, accent (pillars/bands), floor, window, roof-trim
        ("bricks", "stone_bricks", "polished_andesite", "glass_pane", "stone_brick_slab"),
        ("white_concrete", "light_gray_concrete", "smooth_stone", "light_blue_stained_glass_pane", "smooth_stone_slab"),
        ("terracotta", "brown_terracotta", "spruce_planks", "glass_pane", "dark_oak_slab"),
        ("light_gray_concrete", "gray_concrete", "polished_andesite", "gray_stained_glass_pane", "polished_andesite_slab"),
        ("sandstone", "cut_sandstone", "birch_planks", "glass_pane", "sandstone_slab"),
        ("deepslate_bricks", "polished_deepslate", "polished_deepslate", "black_stained_glass_pane", "deepslate_brick_slab"),
        ("mud_bricks", "packed_mud", "spruce_planks", "glass_pane", "mud_brick_slab"),
    ]

    def building(self, x1, z1, x2, z2, floors, style=None, street="north", damaged=0.0, shop=True, roof=True):
        wall, accent, floor, window, trim = style or self.rng.choice(self.STYLES)
        h = floors * 4
        top = Y + h
        self.fill(x1, Y, z1, x2, top, z2, wall)
        self.fill(x1 + 1, Y, z1 + 1, x2 - 1, top - 1, z2 - 1, "air")
        for f in range(1, floors + 1):                                  # floor slabs and accent bands
            self.fill(x1 + 1, Y + 4 * f - 1, z1 + 1, x2 - 1, Y + 4 * f - 1, z2 - 1, floor)
            self.fill(x1, Y + 4 * f - 1, z1, x2, Y + 4 * f - 1, z1, accent)
            self.fill(x1, Y + 4 * f - 1, z2, x2, Y + 4 * f - 1, z2, accent)
            self.fill(x1, Y + 4 * f - 1, z1, x1, Y + 4 * f - 1, z2, accent)
            self.fill(x2, Y + 4 * f - 1, z1, x2, Y + 4 * f - 1, z2, accent)
        for cx, cz in ((x1, z1), (x1, z2), (x2, z1), (x2, z2)):         # corner pillars
            self.fill(cx, Y, cz, cx, top, cz, accent)
        for f in range(floors):                                         # window rows on all four faces
            wy = Y + 4 * f + 1
            if f == 0 and shop:
                continue
            for x in range(x1 + 2, x2 - 1, 3):
                for z in (z1, z2):
                    self.fill(x, wy, z, x + 1, wy + 1, z, window)
            for z in range(z1 + 2, z2 - 1, 3):
                for x in (x1, x2):
                    self.fill(x, wy, z, x, wy + 1, z + 1, window)
        if shop:
            self.shopfront(x1, z1, x2, z2, street)
        if roof:
            self.fill(x1, top, z1, x2, top, z2, floor)
            self.fill(x1, top + 1, z1, x2, top + 1, z2, trim)
            self.fill(x1 + 1, top + 1, z1 + 1, x2 - 1, top + 1, z2 - 1, "air")
            self.roof_clutter(x1, z1, x2, z2, top + 1)
        if damaged:
            self.damage(x1, z1, x2, z2, top, damaged, street)

    def shopfront(self, x1, z1, x2, z2, street):
        awning = self.rng.choice(["red", "green", "blue", "orange", "cyan", "yellow"])
        if street in ("north", "south"):
            z = z1 if street == "north" else z2
            out = z - 1 if street == "north" else z + 1
            self.fill(x1 + 1, Y, z, x2 - 1, Y + 2, z, "glass_pane")
            door = (x1 + x2) // 2
            self.fill(door, Y, z, door, Y + 1, z, "air")
            self.fill(x1 + 1, Y + 3, out, x2 - 1, Y + 3, out, f"{awning}_wool")
            self.set(x1 + 2, Y + 3, z, "sea_lantern")
            self.set(x2 - 2, Y + 3, z, "sea_lantern")
        else:
            x = x1 if street == "west" else x2
            out = x - 1 if street == "west" else x + 1
            self.fill(x, Y, z1 + 1, x, Y + 2, z2 - 1, "glass_pane")
            door = (z1 + z2) // 2
            self.fill(x, Y, door, x, Y + 1, door, "air")
            self.fill(out, Y + 3, z1 + 1, out, Y + 3, z2 - 1, f"{awning}_wool")
            self.set(x, Y + 3, z1 + 2, "sea_lantern")

    def roof_clutter(self, x1, z1, x2, z2, y):
        for _ in range(max(1, (x2 - x1) * (z2 - z1) // 60)):
            ax = self.rng.randint(x1 + 2, max(x1 + 2, x2 - 3))
            az = self.rng.randint(z1 + 2, max(z1 + 2, z2 - 3))
            kind = self.rng.random()
            if kind < 0.45:                                           # AC unit
                self.fill(ax, y, az, ax + 1, y, az, "iron_block")
                self.set(ax, y + 1, az, "iron_trapdoor[half=bottom]")
            elif kind < 0.7:                                          # water tank
                self.fill(ax, y, az, ax, y + 1, az, "spruce_fence")
                self.set(ax, y + 2, az, "barrel[facing=up]")
            elif kind < 0.85:                                         # antenna
                self.fill(ax, y, az, ax, y + 3, az, "lightning_rod")
            else:                                                     # stairwell hut
                self.fill(ax, y, az, ax + 2, y + 2, az + 2, "stone_bricks")
                self.set(ax + 1, y, az, "air")
                self.set(ax + 1, y + 1, az, "air")

    def damage(self, x1, z1, x2, z2, top, amount, street):
        """Shell holes in the street face and roof, rubble spilled below."""
        for _ in range(int(amount * 10)):
            if street in ("north", "south"):
                z = z1 if street == "north" else z2
                hx = self.rng.randint(x1 + 1, x2 - 2)
                hy = self.rng.randint(Y + 2, max(Y + 2, top - 2))
                self.fill(hx, hy, z, hx + self.rng.randint(1, 2), hy + self.rng.randint(1, 2), z, "air")
                self.rubble(hx + 1, z + (-2 if street == "north" else 2), 1)
            else:
                x = x1 if street == "west" else x2
                hz = self.rng.randint(z1 + 1, z2 - 2)
                hy = self.rng.randint(Y + 2, max(Y + 2, top - 2))
                self.fill(x, hy, hz, x, hy + self.rng.randint(1, 2), hz + self.rng.randint(1, 2), "air")
                self.rubble(x + (-2 if street == "west" else 2), hz + 1, 1)
        cx, cz = self.rng.randint(x1 + 2, x2 - 3), self.rng.randint(z1 + 2, z2 - 3)
        self.fill(cx, top - 4, cz, cx + 2, top + 1, cz + 2, "air")    # collapsed roof corner

    def tower(self, x1, z1, x2, z2, floors):
        glass = self.rng.choice(["light_blue_stained_glass", "cyan_stained_glass", "gray_stained_glass",
                                 "light_gray_stained_glass"])
        band = self.rng.choice(["white_concrete", "light_gray_concrete", "quartz_block", "smooth_stone"])
        top = Y + floors * 4
        self.fill(x1, Y, z1, x2, top, z2, glass)
        self.fill(x1 + 1, Y, z1 + 1, x2 - 1, top - 1, z2 - 1, "air")
        for f in range(floors + 1):
            yy = Y + 4 * f
            self.fill(x1, yy, z1, x2, yy, z1, band)
            self.fill(x1, yy, z2, x2, yy, z2, band)
            self.fill(x1, yy, z1, x1, yy, z2, band)
            self.fill(x2, yy, z1, x2, yy, z2, band)
        for cx, cz in ((x1, z1), (x1, z2), (x2, z1), (x2, z2)):
            self.fill(cx, Y, cz, cx, top, cz, band)
        self.fill(x1, top, z1, x2, top, z2, band)
        self.fill((x1 + x2) // 2, top + 1, (z1 + z2) // 2, (x1 + x2) // 2, top + 6, (z1 + z2) // 2, "lightning_rod")
        self.roof_clutter(x1, z1, x2, z2, top + 1)

    # --- set pieces -------------------------------------------------------------------------------------------
    def hq(self):
        """Defender HQ: U-shaped 3-storey block around a courtyard that opens west onto the cross street."""
        style = ("stone_bricks", "polished_andesite", "polished_andesite", "iron_bars", "stone_brick_slab")
        self.building(38, 4, 58, 9, 3, style, street="west", shop=False)          # north wing
        self.building(38, 19, 58, 24, 3, style, street="west", shop=False)        # south wing
        self.building(51, 9, 58, 19, 4, style, street="west", shop=False)         # keep (east)
        self.fill(39, G, 10, 50, G, 18, "polished_andesite")                      # courtyard paving
        self.fill(51, Y, 12, 51, Y + 2, 16, "air")                                # keep gate
        # windows the defenders fire from: open slits on the west faces and roof crenels
        for z in (5, 21):                                                       # 2x2 firing windows
            self.fill(38, Y + 5, z, 38, Y + 6, z + 1, "air")
            self.fill(38, Y + 9, z, 38, Y + 10, z + 1, "air")
        for x in range(39, 58, 2):
            self.set(x, Y + 13, 4, "stone_brick_wall")
            self.set(x, Y + 13, 24, "stone_brick_wall")
        self.hq_stairs()
        # banner pole and floodlights
        self.fill(49, Y, 17, 49, Y + 6, 17, "iron_bars")
        self.set(49, Y + 7, 17, "blue_wool")
        self.set(49, Y + 6, 17, "blue_wool")
        for x, z in ((40, 11), (40, 17)):
            self.set(x, G, z, "sea_lantern")
        # front works across the courtyard mouth: sandbags with a gap, wire, hedgehogs
        self.sandbags(36, 10, 36, 12)
        self.sandbags(36, 16, 36, 18)
        self.sandbags(38, 9, 38, 9)
        self.wire(33, 8, 33, 11)
        self.wire(33, 17, 33, 20)
        for z in (6, 22):
            self.set(34, Y, z, "chain[axis=x]")
            self.set(34, Y + 1, z, "anvil[facing=north]")
        self.crates(41, 12)
        self.crates(46, 16)
        self.set(44, Y, 13, "smithing_table")

    def hq_stairs(self):
        """Courtyard door into the north wing and stairs to its floors 1 and 2 (the squad AI routes through them)."""
        # Connect both wings through the keep so upstairs defenders can reach ground-floor casualties.
        for floor in range(3):
            for z in (9, 19):
                self.fill(55, Y + floor * 4, z, 56, Y + floor * 4 + 2, z, "air")
        self.fill(48, Y, 9, 49, Y + 2, 9, "air")
        for i, x in enumerate(range(52, 56)):                                   # ground -> floor 1, rising east
            if i:
                self.fill(x, Y, 8, x, Y + i - 1, 8, "stone_bricks")
            self.set(x, Y + i, 8, "stone_brick_stairs[facing=east]")
        self.fill(51, Y + 3, 8, 54, Y + 3, 8, "air")                            # opening in floor 1
        for i, x in enumerate(range(55, 51, -1)):                               # floor 1 -> floor 2, rising west
            if i:
                self.fill(x, Y + 4, 6, x, Y + 3 + i, 6, "stone_bricks")
            self.set(x, Y + 4 + i, 6, "stone_brick_stairs[facing=west]")
        self.fill(53, Y + 7, 6, 56, Y + 7, 6, "air")                            # opening in floor 2

    def camp(self):
        """Attacker staging: wrecked car park, tents, supply crates. The siege camp itself is placed in play."""
        self.fill(6, G, 4, 29, G, 24, "andesite")
        for x in range(8, 29, 4):
            self.fill(x, G, 5, x, G, 9, "white_concrete")
            self.fill(x, G, 19, x, G, 23, "white_concrete")
        self.car(9, 6, "z", wreck=True)
        self.car(17, 19, "z", "blue")
        self.car(25, 5, "z", "white", wreck=True)
        self.car(13, 19, "z", wreck=True)
        for tx, tz, colour in ((8, 13, "green"), (13, 14, "lime")):            # tents
            self.fill(tx, Y, tz, tx + 3, Y, tz + 3, f"{colour}_wool")
            self.fill(tx, Y + 1, tz + 1, tx + 3, Y + 1, tz + 2, f"{colour}_wool")
            self.fill(tx, Y, tz + 1, tx, Y, tz + 2, "air")
        self.crates(19, 15)
        self.crates(24, 21)
        self.sandbags(27, 12, 27, 17)                                           # forward firing line
        self.sandbags(23, 6, 25, 6)
        self.barrier(26, 22, 29, 22)
        self.crater(15, 9, 2)
        self.rubble(28, 9, 1)

    def avenue_battle(self):
        self.bus(-4, -5)                                                        # bus across the west crossing
        self.car(5, -4, "x", "red", wreck=True)
        self.car(12, 0, "x", "yellow")
        self.car(20, -4, "x", "white", wreck=True)
        self.car(40, 0, "x", "black")
        self.car(47, -4, "x", "green", wreck=True)
        self.car(60, -1, "x", "red")
        self.barrier(30, -4, 30, 1)                                             # checkpoint across the avenue
        self.barrier(37, -4, 37, -2)
        self.sandbags(34, -4, 35, -4)
        self.crater(26, -1, 2)
        self.crater(44, -2, 1)
        self.rubble(33, 2, 2)
        self.rubble(9, -2, 1)
        self.rubble(52, 1, 1)

    def corner_cover(self, x, z):
        """Full-height L: a body stays hidden while its leaned head clears either end of the wall."""
        self.fill(x, Y, z, x, Y + 2, z + 3, "stone_bricks")
        self.fill(x - 2, Y, z, x, Y + 1, z, "stone_bricks")
        self.set(x, Y + 3, z, "stone_brick_slab")

    def combat_district(self):
        """Playable warehouse/market/service approaches; keep the original camp and HQ coordinates valid."""
        self.road_ew(-60, -53)
        self.road_ew(81, 88)
        self.road_ns(-78, -71)
        self.road_ns(122, 129)
        self.road_ew(-29, -24, -70, 58)             # market flank, behind the low shops
        style = ("bricks", "polished_andesite", "smooth_stone", "iron_bars", "stone_slab")
        self.building(-56, -48, -24, -32, 2, style, street="east", shop=False)
        self.fill(-24, Y, -39, -24, Y + 2, -36, "air")  # warehouse loading door
        self.fill(-39, Y, -32, -35, Y + 2, -32, "air")  # second exit to the market lane
        # Ground-floor loading bays, with two wide aisles and corner cover rather than one open shooting lane.
        for x in (-51, -44, -35):
            self.fill(x, Y, -45, x + 2, Y + 1, -43, "barrel[facing=up]")
            self.fill(x, Y, -35, x + 2, Y + 1, -34, "spruce_planks")
        # Walkable loading mezzanine, reached by a two-block-wide stair (four 1-block rises).
        for i in range(4):
            x = -52 + i
            if i:
                self.fill(x, Y, -40, x, Y + i - 1, -39, "bricks")
            self.fill(x, Y + i, -40, x, Y + i, -39, "brick_stairs[facing=east]")
        self.fill(-53, Y + 3, -40, -49, Y + 3, -39, "air")
        self.fill(-48, Y + 4, -39, -48, Y + 5, -37, "air")
        # Paired shop passages: ground-floor doors on both faces give the flank routes real indoor alternatives.
        for x1, z1, x2, z2 in ((-24, -22, -8, -8), (15, -22, 28, -8), (39, -22, 52, -8)):
            x = (x1 + x2) // 2
            self.fill(x, Y, z1, x + 1, Y + 2, z1, "air")
            self.fill(x, Y, z2, x + 1, Y + 2, z2, "air")
            self.fill(x, Y, z1 + 1, x + 1, Y + 2, z2 - 1, "air")
        # Service flank around the other side of the HQ, with a second courtyard entry.
        self.fill(39, Y, 24, 41, Y + 2, 24, "air")
        self.fill(39, Y, 19, 41, Y + 2, 23, "air")
        for x, z in ((27, 6), (10, -24), (28, -13), (30, 23), (-18, -28)):
            self.corner_cover(x, z)
        for x, z in ((-68, -44), (-68, 8), (104, -46), (106, 72)):
            self.building(x, z, x + 14, z + 12, 2, street="east", damaged=0.2)
        self.car(-63, -27, "x", "blue", wreck=True)
        self.car(49, 29, "x", "white", wreck=True)
        self.barrier(23, 28, 27, 28)
        self.barrier(40, -28, 44, -28)

    def furnish_streets(self):
        for x in range(-60, 108, 12):
            if not (-7 <= x <= 2 or 29 <= x <= 38):
                self.lamp(x, -6, "south")
                self.lamp(x, 3, "north")
        for z in range(-44, 76, 12):
            if not (-7 <= z <= 4 or 24 <= z <= 33):
                self.lamp(30, z, "east")
                self.lamp(-6, z, "east")
        for x in (-50, -26, 66, 90):
            self.tree(x, -9)
        for x in (-34, 70, 96):
            self.tree(x, 6)
        self.bench(-20, -6, "x")
        self.bench(64, 3, "x")
        self.hydrant(10, 3)
        self.hydrant(55, -6)

    def blocks(self):
        # south of the avenue (camera side): low shops so the diagonal view stays clear
        lots_south = [(-46, -22, -26, -8, 2), (-24, -22, -8, -8, 2), (3, -22, 13, -8, 1), (15, -22, 28, -8, 2),
                      (39, -22, 52, -8, 2), (54, -22, 70, -8, 3), (72, -22, 92, -8, 4)]
        for x1, z1, x2, z2, floors in lots_south:
            self.building(x1, z1, x2, z2, floors, street="north", damaged=0.4 if self.chance(0.5) else 0)
        # west of the camp: offices the attackers stage behind
        self.building(-40, 6, -9, 23, 5, street="east", damaged=0.6)
        # north street frontage and skyline
        lots_north = [(-46, 35, -26, 52, 6), (-22, 35, -8, 52, 4), (3, 35, 26, 52, 7), (39, 35, 58, 52, 5)]
        for x1, z1, x2, z2, floors in lots_north:
            self.building(x1, z1, x2, z2, floors, street="north", damaged=0.3)
        for x1, z1, x2, z2, floors in ((62, 6, 78, 22, 9), (82, 6, 98, 24, 14), (62, 36, 80, 54, 18),
                                       (84, 36, 104, 58, 22), (30, 58, 52, 76, 16), (-8, 58, 20, 76, 12),
                                       (60, 60, 82, 78, 20), (-48, 58, -20, 76, 10), (100, -22, 110, 2, 12)):
            self.tower(x1, z1, x2, z2, floors)

    def build(self):
        self.ground()
        self.road_ew(-6, 3)
        self.road_ew(25, 32)
        self.road_ns(30, 37)
        self.road_ns(-6, 1)
        self.road_ns(59, 61, -48, 79)          # service lane east of the HQ
        self.crosswalk_x(27, 28, -4, 1)
        self.crosswalk_x(39, 40, -4, 1)
        self.crosswalk_z(31, 36, 4, 5)
        self.blocks()
        self.camp()
        self.hq()
        self.avenue_battle()
        self.furnish_streets()
        self.combat_district()
        return self.cmds


def main():
    from ma_mcp import tool
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", type=int, default=25583)
    ap.add_argument("--seed", type=int, default=11)
    ap.add_argument("--dry-run", action="store_true", help="print the commands instead of running them")
    a = ap.parse_args()
    cmds = City(a.seed).build()
    if a.dry_run:
        print("\n".join(cmds))
        return
    # One stage_command per line: a single /function of the whole set fails inside this pack (unexplained
    # "unexpected error"); individually every line succeeds, about 20 s for the set.
    bounds = " ".join(str(v) for v in BOUNDS)
    tool(a.port, "stage_command", {"command": f"forceload add {bounds}"})
    failed = []
    for command in cmds:
        result = json.loads(tool(a.port, "stage_command", {"command": command})["content"][0]["text"])
        # fill/setblock report failure when the blocks already match (re-runs); anything else is real
        if not result["success"] and not any(m.startswith(("No blocks were filled", "Could not set the block"))
                                             for m in result["messages"]):
            failed.append(f"{command}: {'; '.join(result['messages'])}")
    print(f"{len(cmds)} commands, {len(failed)} failed")
    if failed:
        sys.exit("\n".join(failed[:20]))


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, ValueError, OSError) as error:
        sys.exit(str(error))
