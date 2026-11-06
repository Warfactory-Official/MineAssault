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

from warforge_interiors import Interiors, Plan

G = -61            # flat-world grass layer; streets replace it
Y = G + 1          # first air layer (feet)
LIMIT = 32768      # commandModificationBlockLimit default
BOUNDS = (-96, -80, 143, 95)  # 240 x 176; 165 forced chunks, below vanilla's 256-chunk limit


class City:
    def __init__(self, seed=11):
        self.cmds = []
        self.rng = random.Random(seed)
        self.Y = Y
        self.interiors = Interiors(self)
        self.keep = self.keep_clear()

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
        if y >= Y and block != "air" and (x, z) in self.keep:
            return                                  # an objective, spawn or anchor stands here: never furnish it
        self.cmds.append(f"setblock {x} {y} {z} {block}")

    @staticmethod
    def keep_clear():
        """Columns where the staged scene puts people (cast, spawns, battle anchors): debris and furniture avoid them."""
        import math
        try:
            import warforge_battle
            import warforge_stage
            scene = warforge_stage.scene(warforge_battle.SCENE)
            points = [a["position"] for f in scene["factions"] for a in f["actors"]]
            points += [f["spawn"][:3] for f in scene["factions"]]
            points += [o["anchor"] for _, _, orders in warforge_battle.BEATS for o in orders if "anchor" in o]
        except (ImportError, KeyError, OSError, ValueError):
            points = []
        return {(math.floor(p[0]), math.floor(p[2])) for p in points}

    def chance(self, p):
        return self.rng.random() < p

    # --- ground and roads -------------------------------------------------------------------------------------
    # (z1, z2, x range or None for the whole set, sidewalk width) east-west; (x1, x2, z range, sidewalk) north-south
    ROADS_EW = [(-6, 3, None, 2), (25, 32, None, 2), (-60, -53, None, 2), (81, 88, None, 2), (-29, -24, (-70, 58), 1)]
    ROADS_NS = [(30, 37, None, 1), (-6, 1, None, 1), (59, 61, (-48, 79), 0), (-78, -71, None, 1), (122, 129, None, 1)]
    ASPHALT, SIDEWALK, CURB = "gray_concrete", "light_gray_concrete", "smooth_stone"

    def ground(self):
        """Clear the volume, lay a stone base, then patchy lots (stone, andesite, gravel, overgrown grass)."""
        x1, z1, x2, z2 = BOUNDS
        self.fill(x1, Y, z1, x2, Y + 95, z2, "air")
        self.fill(x1, G - 1, z1, x2, G - 1, z2, "stone")
        for x in range(x1, x2 + 1, 8):
            for z in range(z1, z2 + 1, 8):
                kind = self.rng.random()
                block = ("stone" if kind < 0.5 else "andesite" if kind < 0.7 else "gravel" if kind < 0.85
                         else "grass_block")
                self.fill(x, G, z, min(x + 7, x2), G, min(z + 7, z2), block)

    def roads(self):
        """Every street as sidewalk + curb + asphalt, then the intersections cleared, then the markings."""
        bx1, bz1, bx2, bz2 = BOUNDS
        ew = [(a, b, rx or (bx1, bx2), sw) for a, b, rx, sw in self.ROADS_EW]
        ns = [(a, b, rz or (bz1, bz2), sw) for a, b, rz, sw in self.ROADS_NS]
        for a, b, (xa, xb), sw in ew:                                  # sidewalks, joints every 5 blocks, curb line
            self.fill(xa, G, a, xb, G, b, self.SIDEWALK)
            for x in range(xa, xb + 1, 5):
                self.fill(x, G, a, x, G, a + sw - 1, "stone") if sw else None
                self.fill(x, G, b - sw + 1, x, G, b, "stone") if sw else None
        for a, b, (za, zb), sw in ns:
            self.fill(a, G, za, b, G, zb, self.SIDEWALK)
            for z in range(za, zb + 1, 5):
                self.fill(a, G, z, a + sw - 1, G, z, "stone") if sw else None
                self.fill(b - sw + 1, G, z, b, G, z, "stone") if sw else None
        for a, b, (xa, xb), sw in ew:                                  # asphalt + curb + wear
            self.fill(xa, G, a + sw, xb, G, b - sw, self.ASPHALT)
            if sw:
                self.fill(xa, G, a + sw - 1, xb, G, a + sw - 1, self.CURB)
                self.fill(xa, G, b - sw + 1, xb, G, b - sw + 1, self.CURB)
        for a, b, (za, zb), sw in ns:
            self.fill(a + sw, G, za, b - sw, G, zb, self.ASPHALT)
            if sw:
                self.fill(a + sw - 1, G, za, a + sw - 1, G, zb, self.CURB)
                self.fill(b - sw + 1, G, za, b - sw + 1, G, zb, self.CURB)
        crossings = []                                                  # east-west road x north-south road
        for ea, eb, (exa, exb), esw in ew:
            for na, nb, (nza, nzb), nsw in ns:
                if exa <= na and nb <= exb and nza <= ea and eb <= nzb:
                    self.fill(na, G, ea + esw, nb, G, eb - esw, self.ASPHALT)            # lanes across the cross street
                    self.fill(na + nsw, G, ea, nb - nsw, G, eb, self.ASPHALT)            # and the cross street's across them
                    crossings.append((na, nb, ea, eb, nsw, esw))
        for a, b, (xa, xb), sw in ew:                                  # lane markings, broken at each crossing
            lo, hi = a + sw, b - sw
            width = hi - lo + 1
            gaps = sorted((na - 4, nb + 4) for na, nb, ea, eb, _, _ in crossings if ea == a)
            for seg_a, seg_b in self.segments(xa, xb, gaps):
                if width >= 6:
                    mid = (lo + hi) // 2
                    self.fill(seg_a, G, mid, seg_b, G, mid + 1, "yellow_concrete")
                elif width >= 4:
                    for x in range(seg_a, seg_b + 1, 4):
                        self.fill(x, G, (lo + hi) // 2, min(x + 1, seg_b), G, (lo + hi) // 2, "white_concrete")
        for a, b, (za, zb), sw in ns:
            lo, hi = a + sw, b - sw
            width = hi - lo + 1
            gaps = sorted((ea - 4, eb + 4) for na, nb, ea, eb, _, _ in crossings if na == a)
            for seg_a, seg_b in self.segments(za, zb, gaps):
                if width >= 6:
                    mid = (lo + hi) // 2
                    self.fill(mid, G, seg_a, mid + 1, G, seg_b, "yellow_concrete")
                elif width >= 4:
                    for z in range(seg_a, seg_b + 1, 4):
                        self.fill((lo + hi) // 2, G, z, (lo + hi) // 2, G, min(z + 1, seg_b), "white_concrete")
        for na, nb, ea, eb, nsw, esw in crossings:                      # zebra crossings on all four arms, stop bars
            elo, ehi, nlo, nhi = ea + esw, eb - esw, na + nsw, nb - nsw
            for z in range(elo, ehi + 1, 2):
                self.fill(na - 3, G, z, na - 2, G, z, "white_concrete")
                self.fill(nb + 2, G, z, nb + 3, G, z, "white_concrete")
            for x in range(nlo, nhi + 1, 2):
                self.fill(x, G, ea - 3, x, G, ea - 2, "white_concrete")
                self.fill(x, G, eb + 2, x, G, eb + 3, "white_concrete")
            self.fill(na - 5, G, elo, na - 5, G, (elo + ehi) // 2, "white_concrete")      # stop bars, approach lanes
            self.fill(nb + 5, G, (elo + ehi) // 2 + 1, nb + 5, G, ehi, "white_concrete")
            self.fill(nlo, G, ea - 5, (nlo + nhi) // 2, G, ea - 5, "white_concrete")
            self.fill((nlo + nhi) // 2 + 1, G, eb + 5, nhi, G, eb + 5, "white_concrete")
        self.crossings = crossings

    @staticmethod
    def segments(a, b, gaps):
        """[a, b] minus the gaps, as (start, end) pairs."""
        out, at = [], a
        for g1, g2 in gaps:
            if g1 > at:
                out.append((at, g1 - 1))
            at = max(at, g2 + 1)
        if at <= b:
            out.append((at, b))
        return out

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

    OFFICE_WALLS = ("white_concrete", "light_gray_concrete", "deepslate_bricks")

    def building(self, x1, z1, x2, z2, floors, style=None, street="north", damaged=0.0, shop=True, roof=True,
                 interior=True):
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
        self.fill(x1, Y, z1, x2, Y, z1, accent)                         # plinth
        self.fill(x1, Y, z2, x2, Y, z2, accent)
        self.fill(x1, Y, z1, x1, Y, z2, accent)
        self.fill(x2, Y, z1, x2, Y, z2, accent)
        entrance = None
        if shop:
            entrance = self.shopfront(x1, z1, x2, z2, street)
        elif interior:
            entrance = self.lobby_door(x1, z1, x2, z2, street)
        if interior:
            plan = Plan(x1, z1, x2, z2)
            mode = "office" if wall in self.OFFICE_WALLS else "apartment"
            for f in range(floors):
                self.interiors.floor(plan, f, floors, wall, floor, mode, top, entrance if f == 0 else None)
            self.interiors.flush_lights()
            if floors > 1 and mode == "apartment" and street in ("north", "south", "east", "west"):
                self.balconies(x1, z1, x2, z2, floors, street)
        if roof:
            self.fill(x1, top, z1, x2, top, z2, floor)
            self.fill(x1, top + 1, z1, x2, top + 1, z2, trim)
            self.fill(x1 + 1, top + 1, z1 + 1, x2 - 1, top + 1, z2 - 1, "air")
            self.roof_clutter(x1, z1, x2, z2, top + 1)
        if damaged:
            self.damage(x1, z1, x2, z2, top, damaged, street)

    def street_face(self, x1, z1, x2, z2, street):
        """(axis, fixed coordinate, outward step, low, high) of the face that looks at the street."""
        if street in ("north", "south"):
            return "z", (z1 if street == "north" else z2), (-1 if street == "north" else 1), x1, x2
        return "x", (x1 if street == "west" else x2), (-1 if street == "west" else 1), z1, z2

    def lobby_door(self, x1, z1, x2, z2, street):
        axis, fixed, out, lo, hi = self.street_face(x1, z1, x2, z2, street)
        mid = (lo + hi) // 2
        if axis == "z":
            self.fill(mid, Y, fixed, mid + 1, Y + 2, fixed, "air")
            return (mid, fixed - out)
        self.fill(fixed, Y, mid, fixed, Y + 2, mid + 1, "air")
        return (fixed - out, mid)

    def balconies(self, x1, z1, x2, z2, floors, street):
        """Small balconies with a rail on the street face of upper floors, one per other window bay."""
        axis, fixed, out, lo, hi = self.street_face(x1, z1, x2, z2, street)
        for f in range(1, floors):
            y = Y + 4 * f
            for k, a in enumerate(range(lo + 2, hi - 1, 3)):
                if k % 2:
                    continue
                o = fixed + out
                if axis == "z":
                    self.fill(a, y - 1, o, a + 1, y - 1, o, "smooth_stone_slab[type=bottom]")
                    self.fill(a, y, o, a + 1, y, o, "iron_bars")
                    self.fill(a, y, fixed, a, y + 1, fixed, "air")
                else:
                    self.fill(o, y - 1, a, o, y - 1, a + 1, "smooth_stone_slab[type=bottom]")
                    self.fill(o, y, a, o, y, a + 1, "iron_bars")
                    self.fill(fixed, y, a, fixed, y + 1, a, "air")

    def shopfront(self, x1, z1, x2, z2, street):
        """Glass shop front, double door, awning and lights; returns the (x, z) just inside the door."""
        awning = self.rng.choice(["red", "green", "blue", "orange", "cyan", "yellow"])
        axis, fixed, out, lo, hi = self.street_face(x1, z1, x2, z2, street)
        mid = (lo + hi) // 2
        if axis == "z":
            self.fill(lo + 1, Y, fixed, hi - 1, Y + 2, fixed, "glass_pane")
            self.fill(mid, Y, fixed, mid + 1, Y + 1, fixed, "air")
            self.fill(lo + 1, Y + 3, fixed + out, hi - 1, Y + 3, fixed + out, f"{awning}_wool")
            self.fill(lo + 1, Y + 2, fixed + out, hi - 1, Y + 2, fixed + out, f"{awning}_carpet")
            self.set(lo + 2, Y + 3, fixed, "sea_lantern")
            self.set(hi - 2, Y + 3, fixed, "sea_lantern")
            return (mid, fixed - out)
        self.fill(fixed, Y, lo + 1, fixed, Y + 2, hi - 1, "glass_pane")
        self.fill(fixed, Y, mid, fixed, Y + 1, mid + 1, "air")
        self.fill(fixed + out, Y + 3, lo + 1, fixed + out, Y + 3, hi - 1, f"{awning}_wool")
        self.set(fixed, Y + 3, lo + 2, "sea_lantern")
        return (fixed - out, mid)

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
        mx, mz = (x1 + x2) // 2, (z1 + z2) // 2
        self.fill(mx - 2, Y, mz - 2, mx + 2, top, mz + 2, "light_gray_concrete")          # service core
        self.fill(mx - 1, Y, mz - 1, mx + 1, top, mz + 1, "air")
        self.fill(mx, Y, mz - 2, mx, Y + 1, mz - 2, "air")                              # lobby-level doorway
        for f in range(1, floors + 1):
            self.fill(x1 + 1, Y + 4 * f - 1, z1 + 1, x2 - 1, Y + 4 * f - 1, z2 - 1, "smooth_stone")
            self.fill(mx - 1, Y + 4 * f - 1, mz - 1, mx + 1, Y + 4 * f - 1, mz + 1, "air")
        for f in range(floors):
            y = Y + 4 * f
            for dx in range(x1 + 3, x2 - 2, 5):
                for dz in range(z1 + 3, z2 - 2, 5):
                    if abs(dx - mx) > 3 or abs(dz - mz) > 3:
                        self.set(dx, y + 3, dz, "sea_lantern")
                        if f < 6 and (dx + dz) % 2 == 0:                              # desks near the glass, lower floors
                            self.fill(dx, y, dz, dx + 1, y, dz, "dark_oak_slab[type=top]")
        self.fill(mx, top + 1, mz, mx, top + 6, mz, "lightning_rod")
        self.roof_clutter(x1, z1, x2, z2, top + 1)

    # --- set pieces -------------------------------------------------------------------------------------------
    def hq(self):
        """Defender HQ: U-shaped 3-storey block around a courtyard that opens west onto the cross street."""
        style = ("stone_bricks", "polished_andesite", "polished_andesite", "iron_bars", "stone_brick_slab")
        self.building(38, 4, 58, 9, 3, style, street="west", shop=False, interior=False)          # north wing
        self.building(38, 19, 58, 24, 3, style, street="west", shop=False, interior=False)        # south wing
        self.building(51, 9, 58, 19, 4, style, street="west", shop=False, interior=False)         # keep (east)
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
        style = ("bricks", "polished_andesite", "smooth_stone", "iron_bars", "stone_slab")
        self.building(-56, -48, -24, -32, 2, style, street="east", shop=False, interior=False)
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

    def traffic_lights(self):
        """A signal head on a pole at each crossing's four corners, arm over the road."""
        for na, nb, ea, eb, nsw, esw in self.crossings:
            for x, z in ((na, ea), (nb, ea), (na, eb), (nb, eb)):
                self.fill(x, Y, z, x, Y + 4, z, "polished_blackstone_wall")
                self.set(x, Y + 5, z, "lime_stained_glass_pane")       # red on top, as on a real signal
                self.set(x, Y + 6, z, "yellow_stained_glass_pane")
                self.set(x, Y + 7, z, "red_stained_glass_pane")

    def parked_cars(self):
        """Cars along the kerbs of the quieter streets: a mix of intact, dusty and burnt-out."""
        colours = ["red", "blue", "white", "black", "gray", "green", "yellow"]
        for z in (27, 30, -58, -55, 83, 86):                    # kerb lanes of the east-west streets
            for x in range(-90, 138, 14):
                if any(na - 8 <= x <= nb + 8 for na, nb, ea, eb, _, _ in self.crossings) or not self.chance(0.55):
                    continue
                self.car(x + self.rng.randint(0, 3), z, "x", self.rng.choice(colours), wreck=self.chance(0.3))
        for x in (-4, 33, -76, 125):                              # kerb lanes of the north-south streets
            for z in range(-76, 92, 15):
                if any(ea - 8 <= z <= eb + 8 for na, nb, ea, eb, _, _ in self.crossings) or not self.chance(0.45):
                    continue
                self.car(x, z + self.rng.randint(0, 3), "z", self.rng.choice(colours), wreck=self.chance(0.3))

    def furnish_hq(self):
        """Desks, map tables and supply crates along the outer walls of the HQ wings, clear of stairs and windows."""
        for f in range(3):
            y = Y + 4 * f
            for x in range(40, 50, 3):
                self.fill(x, y, 5, x + 1, y, 5, "dark_oak_slab[type=top]")
                self.set(x, y + 1, 5, "lectern[facing=south]")
                self.set(x, y, 6, "dark_oak_stairs[facing=south,half=bottom]")
                self.crates(x + 2, 8) if f == 0 else None
                self.fill(x, y, 23, x + 1, y, 23, "dark_oak_slab[type=top]")
                self.set(x + 1, y + 1, 23, "lectern[facing=north]")
                self.set(x, y, 22, "dark_oak_stairs[facing=north,half=bottom]")
            self.set(46, y, 5, "cartography_table") if f else None
            self.set(44, y, 23, "cartography_table") if f else None
            for x in range(40, 50, 4):
                self.set(x, y + 3, 7, "sea_lantern")
                self.set(x, y + 3, 21, "sea_lantern")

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
        for x in range(-84, 138, 22):
            if not any(na - 4 <= x <= nb + 4 for na, nb, ea, eb, _, _ in self.crossings):
                self.tree(x, 26)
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
        self.roads()
        self.blocks()
        self.camp()
        self.hq()
        self.avenue_battle()
        self.furnish_streets()
        self.combat_district()
        self.traffic_lights()
        self.parked_cars()
        self.furnish_hq()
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
