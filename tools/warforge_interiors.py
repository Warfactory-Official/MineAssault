"""Rooms, stairs and furniture for the buildings of warforge_city.py.

A building is laid out in its own coordinates: u along the long axis, v across it. Upper floors get a corridor with
rooms on one or both sides (doorways, never door blocks, so squads can path through them), a stair hall at the far end
with a flight to the next floor, wooden or tiled floors and ceiling lights. The ground floor stays one open room
(shop floor or lobby) so the street door always leads somewhere. Everything is deterministic from the city's rng.
"""

FACING = {(1, 0): "east", (-1, 0): "west", (0, 1): "south", (0, -1): "north"}
WOODS = ["oak", "spruce", "birch", "dark_oak"]
HALL = 8            # stair hall length along u
FLIGHT = 4          # steps per flight (one floor is 4 blocks)


class Plan:
    """Local (u, v) <-> world (x, z) for one building's interior."""

    def __init__(self, x1, z1, x2, z2):
        self.x1, self.z1 = x1 + 1, z1 + 1
        w, d = x2 - x1 - 1, z2 - z1 - 1
        self.along_x = w >= d
        self.L, self.W = max(w, d), min(w, d)

    def xz(self, u, v):
        return (self.x1 + u, self.z1 + v) if self.along_x else (self.x1 + v, self.z1 + u)

    def step(self, du, dv):
        """World direction name of a local step."""
        return FACING[(du, dv) if self.along_x else (dv, du)]

    def stairs_possible(self):
        return self.L >= 9 and self.W >= 6

    def hall0(self):
        """First u of the stair hall; the flight's hole starts here."""
        return self.L - 8 if self.L >= 14 else max(1, self.L - 8)

    def hall(self):
        """Length of the stair hall at the high-u end (the whole upper floor when the building is small)."""
        return HALL if self.L >= 14 else self.L


def rooms(plan):
    """Room rectangles of an upper floor: list of (ua, ub, va, vb, row) with row 'a' (door on the +v side),
    'b' (door on the -v side) or 'open'; plus the partition list and corridor description."""
    L, W = plan.L, plan.W
    R = L - plan.hall()
    if R < 5 or W < 7:
        return [], []
    if W >= 11:
        c0 = (W - 3) // 2
        bands = [("a", 0, c0 - 2, c0 - 1), ("b", c0 + 4, W - 1, c0 + 3)]
    else:
        bands = [("a", 0, W - 4, W - 3)]
    n = max(1, R // 6)
    cuts = [round(k * R / n) for k in range(1, n)]
    out, walls = [], []
    for row, v0, v1, wall_v in bands:
        starts = [0] + [c + 1 for c in cuts]
        ends = [c - 1 for c in cuts] + [R - 2]
        for ua, ub in zip(starts, ends):
            if ub - ua >= 2:
                out.append((ua, ub, v0, v1, row, wall_v))
        walls.append((row, v0, v1, wall_v, cuts))
    return out, walls


class Interiors:
    def __init__(self, city):
        self.c = city
        self.lights, self.holes, self.flights = [], set(), []

    # --- helpers ----------------------------------------------------------------------------------------------
    def put(self, plan, y, u, v, block):
        x, z = plan.xz(u, v)
        self.c.set(x, y, z, block)

    def box(self, plan, y1, y2, u1, v1, u2, v2, block):
        (xa, za), (xb, zb) = plan.xz(u1, v1), plan.xz(u2, v2)
        self.c.fill(xa, y1, za, xb, y2, zb, block)

    def light(self, plan, y, u, v):
        """A ceiling lamp; emitted after every floor, since the next floor's slab replaces this ceiling."""
        self.lights.append(plan.xz(u, v) + (y,))

    def flush_lights(self):
        """After every floor of a building: carve the stair flights, then place the ceiling lamps around the holes."""
        for plan, y0, f in self.flights:
            self.flight(plan, y0, f)
        self.flights.clear()
        for x, z, y in self.lights:
            if (x, z, y) not in self.holes:
                self.c.set(x, y, z, "sea_lantern")
        self.lights.clear()
        self.holes.clear()

    # --- floors -----------------------------------------------------------------------------------------------
    def floor(self, plan, f, floors, wall, style_floor, mode, top, entrance=None):
        """Furnish floor f (0 = ground). Feet level is Y + 4f; the ceiling slab is at y0 + 3."""
        c = self.c
        y0 = c.Y + 4 * f
        stairs_up = f < floors - 1 and plan.stairs_possible()
        if f == 0:
            self.shop_floor(plan, y0, mode, entrance, stairs_up)
        else:
            self.upper_floor(plan, y0, f, mode)
        self.ceiling_lights(plan, y0)
        if stairs_up:
            self.flights.append((plan, y0, f))    # carved last: the next floor's slab would fill the hole again

    def flight(self, plan, y0, f):
        """Four steps rising toward +u in the hall, alternating sides floor by floor, with the hole above them."""
        band = 1 if f % 2 == 0 else plan.W - 3
        hall0 = plan.hall0()
        face = plan.step(1, 0)
        for i in range(FLIGHT):
            u = hall0 + 1 + i
            if i:
                self.box(plan, y0, y0 + i - 1, u, band, u, band + 1, "stone_bricks")
            self.box(plan, y0 + i, y0 + i, u, band, u, band + 1, f"stone_brick_stairs[facing={face}]")
        self.box(plan, y0 + 3, y0 + 3, hall0, band, hall0 + FLIGHT - 1, band + 1, "air")
        for u in range(hall0, hall0 + FLIGHT):
            for v in (band, band + 1):
                self.holes.add(plan.xz(u, v) + (y0 + 3,))

    def ceiling_lights(self, plan, y0):
        for u in range(2, plan.L, 4):
            for v in range(2, plan.W, 5):
                self.light(plan, y0 + 3, u, v)

    # --- ground floor -----------------------------------------------------------------------------------------
    def shop_floor(self, plan, y0, mode, entrance, stairs_up):
        c = self.c
        wood = c.rng.choice(WOODS)
        self.box(plan, y0 - 1, y0 - 1, 0, 0, plan.L - 1, plan.W - 1, f"{wood}_planks")
        keep = set()
        if entrance is not None:                       # a clear aisle from the street door
            ex, ez = entrance
            for dx in range(-2, 3):
                for dz in range(-2, 3):
                    keep.add((ex + dx, ez + dz))
        occupied = lambda u, v: (u >= plan.hall0() - 1 if stairs_up else False) or plan.xz(u, v) in keep
        # shelving along both long walls, a counter run across the middle, a few tables
        for v in (0, plan.W - 1):
            for u in range(1, plan.L - 1):
                if occupied(u, v) or u % 4 == 3:
                    continue
                inward = 1 if v == 0 else -1
                self.put(plan, y0, u, v, "bookshelf" if (u + v) % 3 else "barrel[facing=up]")
                if (u + v) % 2:
                    self.put(plan, y0 + 1, u, v, "chiseled_bookshelf[facing=%s]" % plan.step(0, inward))
        mid = plan.W // 2
        for u in range(3, plan.L - 4, 5):
            if occupied(u, mid) or occupied(u + 1, mid):
                continue
            self.box(plan, y0, y0, u, mid, u + 1, mid, "spruce_slab[type=top]")
            self.put(plan, y0 + 1, u, mid, "lectern[facing=%s]" % plan.step(0, 1))
        for u in range(2, plan.L - 3, 6):
            if not occupied(u, plan.W - 2):
                self.put(plan, y0, u, plan.W - 2, "potted_fern")

    # --- upper floors -----------------------------------------------------------------------------------------
    def upper_floor(self, plan, y0, f, mode):
        c = self.c
        listing, walls = rooms(plan)
        floor_block = "gray_concrete" if mode == "office" else "smooth_stone"
        self.box(plan, y0 - 1, y0 - 1, 0, 0, plan.L - 1, plan.W - 1, floor_block)
        if not listing:
            self.open_plan(plan, y0, mode)
            return
        wallb = c.rng.choice(["white_concrete", "smooth_quartz", "light_gray_concrete", "stripped_birch_log"])
        R = plan.L - plan.hall()
        for row, v0, v1, wall_v, cuts in walls:
            self.box(plan, y0, y0 + 2, 0, wall_v, R - 2, wall_v, wallb)          # corridor-side partition
            for cut in cuts:
                self.box(plan, y0, y0 + 2, cut, v0, cut, v1, wallb)               # between rooms
            self.box(plan, y0, y0 + 2, R - 1, v0, R - 1, v1, wallb)               # against the stair hall
        kinds = (["bedroom", "living", "kitchen", "bedroom", "bathroom"] if mode == "apartment"
                 else ["office", "office", "meeting", "office", "office"])
        for i, (ua, ub, va, vb, row, wall_v) in enumerate(listing):
            wood = WOODS[(i + f) % len(WOODS)]
            self.box(plan, y0 - 1, y0 - 1, ua, va, ub, vb, f"{wood}_planks" if mode == "apartment" else "polished_andesite")   # never carpet: the slab layer must stay solid
            door = (ua + ub) // 2
            self.box(plan, y0, y0 + 1, door, wall_v, door, wall_v, "air")         # doorway
            self.put(plan, y0 + 2, door, wall_v, wallb)
            kind = kinds[(i + f) % len(kinds)]
            self.furnish(plan, y0, kind, ua, ub, va, vb, row, door)

    def open_plan(self, plan, y0, mode):
        wood = self.c.rng.choice(WOODS)
        self.box(plan, y0 - 1, y0 - 1, 0, 0, plan.L - 1, plan.W - 1, f"{wood}_planks")
        R = plan.L - plan.hall()
        for u in range(1, max(2, R), 4):
            self.desk(plan, y0, u, 1, +1, "x")

    def desk(self, plan, y0, u, v, toward, axis):
        """A desk 2 long with a terminal on it and a chair on the side facing the room."""
        self.box(plan, y0, y0, u, v, u + 1, v, "dark_oak_slab[type=top]")
        self.put(plan, y0 + 1, u, v, "lectern[facing=%s]" % plan.step(0, 1))
        self.put(plan, y0, u, v + toward, "dark_oak_stairs[facing=%s,half=bottom]" % plan.step(0, toward))

    # --- furniture --------------------------------------------------------------------------------------------
    def furnish(self, plan, y0, kind, ua, ub, va, vb, row, door):
        back = va if row == "a" else vb
        sv = 1 if row == "a" else -1                 # from the back wall toward the door
        depth = vb - va + 1
        width = ub - ua + 1
        free = lambda u: u != door and u != door - 1 and u != door + 1
        wall_face = plan.step(0, -sv)                 # pointing at the back wall
        front_face = plan.step(0, sv)
        mid_v = back + sv * (depth // 2)
        # a lamp for every room
        self.light(plan, y0 + 3, (ua + ub) // 2, mid_v)
        if kind == "bedroom" and width >= 3:
            self.put(plan, y0, ua, back, "red_bed[facing=%s,part=head]" % plan.step(-1, 0))
            self.put(plan, y0, ua + 1, back, "red_bed[facing=%s,part=foot]" % plan.step(-1, 0))
            self.put(plan, y0, ua + 2, back, "barrel[facing=up]")
            self.put(plan, y0 + 1, ua + 2, back, "lantern")
            if free(ub):
                self.box(plan, y0, y0 + 1, ub, back, ub, back, "bookshelf")
        elif kind == "living" and width >= 4:
            for u in range(ua + 1, min(ub, ua + 4)):
                if free(u):
                    self.put(plan, y0, u, back, "spruce_stairs[facing=%s,half=bottom]" % wall_face)
            tv = back + 2 * sv
            if depth >= 4 and free(ua + 2):
                self.put(plan, y0, ua + 2, tv, "spruce_slab[type=bottom]")
            if free(ub):
                self.put(plan, y0, ub, back, "black_concrete")
                self.put(plan, y0 + 1, ub, back, "black_stained_glass_pane")
            self.put(plan, y0, ua, back, "potted_fern")
        elif kind == "kitchen" and width >= 3:
            cells = ["furnace[facing=%s]" % front_face, "smooth_stone", "cauldron", "smooth_stone", "barrel[facing=up]"]
            for k, u in enumerate(range(ua, min(ub, ua + 4) + 1)):
                if free(u):
                    self.put(plan, y0, u, back, cells[k % len(cells)])
            if depth >= 4 and width >= 4:
                self.put(plan, y0, ub - 1, back + 2 * sv, "spruce_fence")
                self.put(plan, y0 + 1, ub - 1, back + 2 * sv, "spruce_pressure_plate")
                self.put(plan, y0, ub, back + 2 * sv, "spruce_stairs[facing=%s,half=bottom]" % plan.step(1, 0))
        elif kind == "bathroom" or (kind in ("living", "kitchen", "bedroom") and width < 3):
            self.box(plan, y0 - 1, y0 - 1, ua, va, ub, vb, "smooth_quartz")
            self.put(plan, y0, ua, back, "quartz_stairs[facing=%s,half=bottom]" % wall_face)
            if width >= 2:
                self.put(plan, y0, ub, back, "cauldron")
        elif kind == "office":
            for u in range(ua, ub, 3):
                if free(u) and free(u + 1):
                    self.box(plan, y0, y0, u, back + sv, u + 1, back + sv, "dark_oak_slab[type=top]")
                    self.put(plan, y0 + 1, u, back + sv, "lectern[facing=%s]" % front_face)
                    self.put(plan, y0, u, back + 2 * sv if depth > 3 else back, "dark_oak_stairs[facing=%s,half=bottom]" % front_face)
            if free(ub):
                self.box(plan, y0, y0 + 1, ub, back, ub, back, "barrel[facing=up]")
        elif kind == "meeting" and width >= 4 and depth >= 3:
            self.box(plan, y0, y0, ua + 1, mid_v, ub - 1, mid_v, "spruce_slab[type=top]")
            for u in range(ua + 1, ub):
                self.put(plan, y0, u, mid_v + 1, "spruce_stairs[facing=%s,half=bottom]" % plan.step(0, 1))
                self.put(plan, y0, u, mid_v - 1, "spruce_stairs[facing=%s,half=bottom]" % plan.step(0, -1))
        else:
            self.put(plan, y0, ua, back, "potted_fern")
