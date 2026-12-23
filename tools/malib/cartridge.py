"""Live round of a wflib calibre as a lathed mesh (profile = wflib `AmmoMeshes.cartridge`): base at origin, nose +Z, mm."""
from __future__ import annotations

import numpy as np

CASE, SHADE, JACKET, PRIMER = range(4)
CREASE = 0.83  # cos: flatter joints shade smooth; wflib `AmmoMeshes.CREASE`


def cartridge(calibre: dict, sides: int = 20) -> tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    """`calibre` mm: bullet, case_length, case, neck, rim, overall. -> positions, normals, uv (4 x 1 colour strip), triangles."""
    b, h, neck, rim = (calibre[k] / 2 for k in ('bullet', 'case', 'neck', 'rim'))
    c, oal = calibre['case_length'], calibre['overall']
    r = 2 * h * 0.08
    neck_from = c - min(2 * b, 0.2 * c)
    rings = [(0, 0, PRIMER), (0, 2.2, PRIMER), (0, 2.2, CASE), (0, rim * 0.93, CASE), (r * 0.3, rim, CASE), (r, rim, CASE),
             (r, h * 0.82, SHADE), (2 * r, h * 0.82, SHADE), (2.6 * r, h, CASE), (neck_from - (h - neck) * 1.3, h * 0.97, CASE),
             (neck_from, neck, CASE), (c, neck, CASE), (c, b, SHADE), (c, b, JACKET)]
    rings += [(c + (oal - c) * t, b * np.sqrt(1 - (max(0, t - 0.18) / 0.82) ** 2 * 0.985), JACKET)
              for t in (0.18, 0.35, 0.5, 0.65, 0.78, 0.9, 1)] + [(oal, 0, JACKET)]
    points, normals, uv, tris = [], [], [], []
    angles = np.linspace(0, 2 * np.pi, sides + 1)
    bands = [(a, b) for a, b in zip(rings, rings[1:]) if abs(b[0] - a[0]) + abs(b[1] - a[1]) >= 1e-6]
    flat = [np.array([b[0] - a[0], a[1] - b[1]]) / np.hypot(b[0] - a[0], b[1] - a[1]) for a, b in bands]

    def blend(i, j):
        if not 0 <= j < len(flat) or flat[i] @ flat[j] < CREASE:
            return flat[i]
        n = flat[i] + flat[j]
        return n / np.linalg.norm(n)

    for i, ((z0, r0, _), (z1, r1, colour)) in enumerate(bands):
        ends = (z0, r0, blend(i, i - 1)), (z1, r1, blend(i, i + 1))
        k = len(points)
        for a in angles:
            for z, radius, n in ends:
                points.append((radius * np.cos(a), radius * np.sin(a), z))
                normals.append((n[0] * np.cos(a), n[0] * np.sin(a), n[1]))
                uv.append(((colour + 0.5) / 4, 0.5))
        for j in range(k, k + 2 * sides, 2):
            tris += [t for t, keep in (((j, j + 2, j + 3), r0 > 0), ((j, j + 3, j + 1), r1 > 0)) if keep]
    points, normals, tris = np.array(points), np.array(normals), np.array(tris)
    face = np.cross(points[tris[:, 1]] - points[tris[:, 0]], points[tris[:, 2]] - points[tris[:, 0]])
    inward = (face * normals[tris].mean(1)).sum(1) < 0
    tris[inward] = tris[inward][:, [0, 2, 1]]
    return points, normals, np.array(uv), tris


def strip(colours: list[str]) -> bytes:
    """PNG of the [CASE, SHADE, JACKET, PRIMER] hex colours."""
    from io import BytesIO
    from PIL import Image
    image = Image.new('RGB', (len(colours), 1))
    for i, colour in enumerate(colours):
        image.putpixel((i, 0), tuple(bytes.fromhex(colour)))
    out = BytesIO()
    image.save(out, 'PNG')
    return out.getvalue()
