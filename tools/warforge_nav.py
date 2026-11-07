"""A walkability check over the generated city (no game needed): can a soldier get from one point to another?

Builds a voxel grid from the city's command list and searches cells the way the squad AI's A* does (feet cell passable,
two cells of head room, something to stand on, one-block steps, no corner cutting). It exists so a furnished building
cannot silently wall off a stair, doorway or objective.
"""
import re
from collections import deque

import numpy as np

PASS = ("air", "carpet", "pressure_plate", "rail", "sign", "button", "torch", "flower", "fern_potted", "snow", "vine")


class Grid:
    def __init__(self, bounds, g):
        x1, z1, x2, z2 = bounds
        self.x1, self.z1, self.y0, self.h = x1, z1, g - 1, 70
        self.w, self.d = x2 - x1 + 1, z2 - z1 + 1
        self.cells = np.zeros((self.w, self.d, self.h), dtype=np.int32)
        self.names = ["air"]
        self.ids = {"air": 0}

    def block_id(self, name):
        if name not in self.ids:
            self.ids[name] = len(self.names)
            self.names.append(name)
        return self.ids[name]

    @classmethod
    def from_commands(cls, commands, bounds, g):
        grid = cls(bounds, g)
        for c in commands:
            p = c.split()
            if p[0] == "fill":
                x1, y1, z1, x2, y2, z2 = map(int, p[1:7])
                b = grid.block_id(p[7])
                y1, y2 = sorted((y1 - grid.y0, y2 - grid.y0))
                if y2 < 0 or y1 >= grid.h:
                    continue
                x1, x2 = sorted((x1, x2)); z1, z2 = sorted((z1, z2))
                grid.cells[x1 - grid.x1:x2 - grid.x1 + 1, z1 - grid.z1:z2 - grid.z1 + 1, max(y1, 0):min(y2, grid.h - 1) + 1] = b
            elif p[0] == "setblock":
                x, y, z = map(int, p[1:4]); y -= grid.y0
                if 0 <= y < grid.h:
                    grid.cells[x - grid.x1, z - grid.z1, y] = grid.block_id(p[4])
        return grid

    def kind(self, x, y, z):
        """'pass', 'low' (bottom slab, half a block) or 'solid' (anything else, stairs included)."""
        if not (0 <= x - self.x1 < self.w and 0 <= z - self.z1 < self.d and 0 <= y - self.y0 < self.h):
            return "pass" if y - self.y0 >= 0 else "solid"
        name = self.names[self.cells[x - self.x1, z - self.z1, y - self.y0]]
        base = name.split("[")[0]
        if base == "air" or any(k in base for k in PASS) and "block" not in base:
            return "pass"
        if base.endswith("_slab") and "type=bottom" in name:
            return "low"
        return "solid"

    def standable(self, x, y, z):
        """Feet cell (x, y, z): free body space and something under the feet."""
        here = self.kind(x, y, z)
        if here == "solid" or self.kind(x, y + 1, z) != "pass" or here == "low" and self.kind(x, y + 2, z) != "pass":
            return False
        if here == "low":
            return True
        below = self.kind(x, y - 1, z)
        return below == "solid" or below == "low"

    def reachable(self, start, goals, limit=400000):
        """The goals (feet cells) reachable from start; BFS over standable cells."""
        seen = {start}
        todo = deque([start])
        found = set()
        while todo and len(seen) < limit:
            x, y, z = todo.popleft()
            if (x, y, z) in goals:
                found.add((x, y, z))
                if found == set(goals):
                    break
            for dx in (-1, 0, 1):
                for dz in (-1, 0, 1):
                    if not (dx or dz):
                        continue
                    for dy in (0, 1, -1):
                        n = (x + dx, y + dy, z + dz)
                        if n in seen or not self.standable(*n):
                            continue
                        if dx and dz and (dy or not (self.standable(x + dx, y, z) and self.standable(x, y, z + dz))):
                            continue
                        if dy == 1 and self.kind(x, y + 2, z) != "pass":
                            continue
                        if dy == -1 and self.kind(n[0], n[1] + 2, n[2]) != "pass":
                            continue
                        seen.add(n)
                        todo.append(n)
                        break
        return found
