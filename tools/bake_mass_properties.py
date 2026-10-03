#!/usr/bin/env python3
"""Bake SI mass-property defaults from component bounds without replacing reviewed values.

The runtime format stays component massKg + centerOfMass (m) + inertia [Ix, Iy, Iz] (kg m^2).
An optional meshless GLB node named ``mass_center`` supplies the component-local COM. Otherwise the
mesh-bounds midpoint is used. The diagonal tensor is estimated from the aggregate bounds as a box.
"""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
import re
import sys

from glb_format import read_doc

RIG_NODE = re.compile(
    r"(?i).*(?:^|[^a-z])(arm|arms|hand|hands|finger|sleeve)(?:[^a-z]|$)|.*(socket_|flash|shell|bullet|ammo|camera|controller|sprint).*")
MODEL_METRES_PER_UNIT = 0.09375


def identity() -> list[list[float]]:
    return [[1.0 if r == c else 0.0 for c in range(4)] for r in range(4)]


def multiply(a: list[list[float]], b: list[list[float]]) -> list[list[float]]:
    return [[sum(a[r][k] * b[k][c] for k in range(4)) for c in range(4)] for r in range(4)]


def local_matrix(node: dict) -> list[list[float]]:
    if "matrix" in node:
        flat = node["matrix"]
        return [[float(flat[c * 4 + r]) for c in range(4)] for r in range(4)]
    sx, sy, sz = (float(v) for v in node.get("scale", [1, 1, 1]))
    x, y, z, w = (float(v) for v in node.get("rotation", [0, 0, 0, 1]))
    tx, ty, tz = (float(v) for v in node.get("translation", [0, 0, 0]))
    rotation = [
        [1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
        [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
        [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)],
    ]
    result = identity()
    for row in range(3):
        result[row][0] = rotation[row][0] * sx
        result[row][1] = rotation[row][1] * sy
        result[row][2] = rotation[row][2] * sz
    result[0][3], result[1][3], result[2][3] = tx, ty, tz
    return result


def transform_point(matrix: list[list[float]], point: list[float]) -> list[float]:
    return [sum(matrix[r][c] * (point[c] if c < 3 else 1.0) for c in range(4)) for r in range(3)]


def node_world_matrices(doc: dict) -> list[list[list[float]]]:
    nodes = doc.get("nodes", [])
    parents: dict[int, int] = {}
    for parent, node in enumerate(nodes):
        for child in node.get("children", []):
            if child in parents:
                raise ValueError(f"glTF node {child} has multiple parents")
            parents[child] = parent
    worlds: list[list[list[float]] | None] = [None] * len(nodes)

    def world(slot: int, active: set[int]) -> list[list[float]]:
        if worlds[slot] is not None:
            return worlds[slot]
        if slot in active:
            raise ValueError("glTF node hierarchy contains a cycle")
        active.add(slot)
        local = local_matrix(nodes[slot])
        value = multiply(world(parents[slot], active), local) if slot in parents else local
        active.remove(slot)
        worlds[slot] = value
        return value

    return [world(i, set()) for i in range(len(nodes))]


def component_bounds(doc: dict) -> tuple[list[float], list[float], list[float] | None]:
    accessors = doc.get("accessors", [])
    worlds = node_world_matrices(doc)
    minimum = [math.inf, math.inf, math.inf]
    maximum = [-math.inf, -math.inf, -math.inf]
    accepted = 0
    center = None
    for slot, node in enumerate(doc.get("nodes", [])):
        name = node.get("name", "")
        if name == "mass_center":
            center = transform_point(worlds[slot], [0, 0, 0])
        if "mesh" not in node or RIG_NODE.match(name):
            continue
        mesh = doc["meshes"][node["mesh"]]
        for primitive in mesh.get("primitives", []):
            position_index = (primitive.get("attributes") or {}).get("POSITION")
            if position_index is None:
                continue
            accessor = accessors[position_index]
            if "min" not in accessor or "max" not in accessor:
                raise ValueError(f"mesh node {name!r} has POSITION accessor without min/max bounds")
            lo, hi = accessor["min"], accessor["max"]
            if len(lo) != 3 or len(hi) != 3:
                raise ValueError(f"mesh node {name!r} has non-3D POSITION bounds")
            for bits in range(8):
                corner = [float(hi[i] if bits & (1 << i) else lo[i]) for i in range(3)]
                p = transform_point(worlds[slot], corner)
                for axis in range(3):
                    minimum[axis] = min(minimum[axis], p[axis])
                    maximum[axis] = max(maximum[axis], p[axis])
            accepted += 1
    if accepted == 0:
        raise ValueError("model has no bounded component meshes")
    if sum(1 for node in doc.get("nodes", []) if node.get("name") == "mass_center") > 1:
        raise ValueError("model must contain at most one node named mass_center")
    return minimum, maximum, center


def derive_properties(definition: dict, model_doc: dict) -> tuple[list[float], list[float]]:
    mass = float(definition.get("massKg", 0))
    if not math.isfinite(mass) or mass < 0:
        raise ValueError("massKg must be finite and non-negative")
    display_scale = float((((definition.get("display") or {}).get("thirdPerson") or {}).get("scale") or [1])[0])
    metres_per_unit = MODEL_METRES_PER_UNIT * display_scale
    if not math.isfinite(metres_per_unit) or metres_per_unit <= 0:
        raise ValueError("display.thirdPerson.scale[0] must produce a positive physical scale")
    lo, hi, authored_center = component_bounds(model_doc)
    center_model = authored_center or [(lo[i] + hi[i]) * 0.5 for i in range(3)]
    center_m = [value * metres_per_unit for value in center_model]
    width, height, length = ((hi[i] - lo[i]) * metres_per_unit for i in range(3))
    inertia = [mass * (height * height + length * length) / 12,
               mass * (width * width + length * length) / 12,
               mass * (width * width + height * height) / 12]
    return center_m, inertia


def model_path(pack: Path, resource: str) -> Path:
    if ":" not in resource:
        raise ValueError(f"model resource location needs a namespace: {resource!r}")
    namespace, relative = resource.split(":", 1)
    return pack / "assets" / namespace / relative


def bake(pack: Path, write: bool) -> tuple[int, int]:
    changed = skipped = 0
    root = pack / "mineassault"
    for kind in ("guns", "attachments", "magazines"):
        for definition_path in sorted(root.glob(f"*/{kind}/**/*.json")):
            definition = json.loads(definition_path.read_text())
            has_center = "centerOfMass" in definition
            has_inertia = "inertia" in definition
            if has_center != has_inertia:
                raise ValueError(f"{definition_path}: centerOfMass and inertia must be authored together")
            if has_center:
                skipped += 1
                continue
            model = definition.get("model")
            if not model:
                skipped += 1
                continue
            asset = model_path(pack, model)
            if not asset.is_file():
                raise FileNotFoundError(f"{definition_path}: model asset missing: {asset}")
            center, inertia = derive_properties(definition, read_doc(asset))
            definition["centerOfMass"] = center
            definition["inertia"] = inertia
            changed += 1
            if write:
                original = definition_path.read_text()
                pretty = "\n" in original
                definition_path.write_text(json.dumps(definition, indent=2 if pretty else None,
                                                      separators=None if pretty else (",", ":")) + "\n")
    return changed, skipped


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("packs", nargs="+", type=Path, help="one or more MAPack roots")
    parser.add_argument("--write", action="store_true", help="write additive defaults; existing values are preserved")
    args = parser.parse_args()
    total_changed = total_skipped = 0
    try:
        for pack in args.packs:
            changed, skipped = bake(pack, args.write)
            total_changed += changed
            total_skipped += skipped
            print(f"{pack}: {'baked' if args.write else 'would bake'} {changed}; preserved/skipped {skipped}")
    except Exception as error:
        parser.exit(2, f"mass-property bake failed: {error}\n")
    print(f"Total: {'baked' if args.write else 'would bake'} {total_changed}; preserved/skipped {total_skipped}")


if __name__ == "__main__":
    main()
