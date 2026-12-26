"""Drawn bore of the default guns at the `muzzle` frame against the fed bullet, mm."""
from __future__ import annotations

import json
from multiprocessing import Pool
from pathlib import Path

import numpy as np

from malib import gunedit, stroke

DEPTHS = (3, 6, 10, 15, 22, 30, 45, 60)  # mm behind the muzzle: a muzzle device opens wider than the barrel behind it
ANGLES = np.arange(16) * np.pi / 8 + 0.05
SMALL = 0.92  # hole / bullet: 12-sided holes measure up to 4 % under their radius
LARGE = 2.5  # tightest hole / bullet: flash hiders measure up to 2.2
OFF_CENTRE = 1.5  # mm
WALL = 60.0  # mm: hits farther out are not a bore wall


def circle(points: np.ndarray) -> tuple[np.ndarray, float]:
    """Least-squares centre, diameter."""
    a = np.c_[2 * points, np.ones(len(points))]
    x, y, c = np.linalg.lstsq(a, (points ** 2).sum(1), rcond=None)[0]
    return np.array([x, y]), 2 * float(np.sqrt(c + x * x + y * y))


def measure(path: Path) -> dict:
    pack = next(p for p in path.parents if p.parent == gunedit.PACKS).name
    gun = gunedit.Gun(f'{pack.removeprefix("ma_defaults_")}/{path.stem}')
    muzzle, _, back = gunedit.bore(gun)
    side = np.cross([0.0, 1.0, 0.0], back)
    side /= np.linalg.norm(side)
    frame = np.stack([side, np.cross(back, side), back])
    hidden = gunedit.drawn_only(gun, ('magazine', 'held_round'))
    tri = [gunedit.mesh_triangles(gun, [i]) for i, n in enumerate(gun.body.scene.nodes)
           if 'mesh' in n and i not in hidden and gun.body.scene.world[i] is not None]
    tri = (np.concatenate([t for t in tri if len(t)]) - muzzle) @ frame.T
    tri = tri[(tri[:, :, 2].min(1) < DEPTHS[-1] + 1) & (tri[:, :, 2].max(1) > 0)]
    holes = []
    for depth in DEPTHS if len(tri) else ():
        origin = np.array([[0.0, 0.0, depth]])
        hit = np.array([stroke.first_hit(tri, origin, (np.cos(a), np.sin(a), 0.0))[0] for a in ANGLES])
        ok = hit < WALL
        if ok.sum() >= 12:  # fewer: vents
            centre, diameter = circle(np.c_[np.cos(ANGLES), np.sin(ANGLES)][ok] * hit[ok, None])
            holes.append((diameter, float(np.linalg.norm(centre)), depth))
    round_ = stroke.cartridge(gunedit.PACKS, gun.definition)
    out = {'gun': f'{pack.removeprefix("ma_defaults_")}/{path.stem}', 'bullet': round_ and round_['bullet']}
    if not holes:
        return out | {'verdict': 'open'}
    diameter, off, depth = min(holes)
    verdict = []
    if round_:
        verdict += ['small'] if diameter < SMALL * round_['bullet'] else ['large'] if diameter > LARGE * round_['bullet'] else []
    if off > OFF_CENTRE:
        verdict.append('off centre')
    return out | {'bore': round(diameter, 1), 'at': depth, 'off': round(off, 1), 'verdict': ', '.join(verdict) or 'ok'}


def command(guns: list[str], everything: bool) -> None:
    paths = sorted(gunedit.PACKS.glob('ma_defaults_*/mineassault/*/guns/*.json'))
    unknown = set(guns) - {p.stem for p in paths}
    if unknown:
        raise SystemExit(f'no such gun: {", ".join(sorted(unknown))}')
    paths = [p for p in paths if (not guns or p.stem in guns) and 'model' in json.loads(p.read_text())]
    with Pool(min(6, len(paths))) as pool:
        for row in pool.imap(measure, paths, chunksize=2):
            if everything or guns or row['verdict'] != 'ok':
                print(f"{row['gun']:28} bullet {row['bullet'] or '-':>6}  bore {row.get('bore', '-'):>6} at {row.get('at', '-'):>2}"
                      f"  off {row.get('off', '-'):>4}  {row['verdict']}")
