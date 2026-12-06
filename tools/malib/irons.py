"""Iron sight picture from the game's eye, ray cast against the drawn mesh (numpy): line of sight through the rear
sight (aperture centre / notch at shoulder height) onto the front post top (sight_front extras `frontSight: ring`:
front ring centre); alignment of the sight_rear -> sight_front line onto both, each frame kept at its own depth (frame
conventions differ per source).

Model space: any right-handed frame, model units; up = sight_rear's up axis, right = forward x up. Eye = the game's
iron eye (ModelFrames.lineFrame at cheek depth); near plane = ViewmodelRenderer clearance cut. Picture offsets are
tangents (x right, z up) of the view, reported as mrad and as mm at the feature.
"""
from __future__ import annotations

import math

import numpy as np

HAND_NEAR = 5e-4  # m, WeaponPose.HAND_NEAR
BLOCK_NEAR = 0.05  # m, ViewmodelRenderer.BLOCK_NEAR: centre-ray hits nearer are cut
BLOCK_MARGIN = 1e-3  # m, WeaponPose.BLOCK_MARGIN
WINDOW = 0.06  # rad each side of the line searched for the rear sight
WALK_ANGLES = 64
WALK_SAMPLES = 240
POST_WINDOW = 0.02  # rad each side of the line: front sight silhouette
POST_SAMPLES = 81
POST_RISE = 5e-4  # m over the silhouette floor = raised (post, ear)
SEARCH = 0.3  # rad each side of a blocked line searched for the opening
SEARCH_SAMPLES = 121
OPENING_NEAR = 0.8  # x sight_front's depth: nearer = obstacle an opening must pass
REAR_DEPTH = 0.03  # m beyond the nearest occluder still rear sight; beyond = front sight
POST_WIDTH_AT = 1e-3  # m below the post top: width
POST_CENTRE_AT = 2.5e-4  # m below the post top: centre
POST_SLANT = 0.25  # centre drift per depth under the top beyond which a peak is an edge, not a post
POST_SLANT_AT = (5e-4, 1.5e-3)  # m under the top: levels compared for the drift
FRONT_HOOD = 0.03  # m before sight_front: nearest layer there = front sight (hood, bead), not a rear sight
FRONT_REACH = 0.3  # m beyond sight_front still front sight (hood, ears)
POST_SOLID = 3e-3  # m of material under a top edge for it to be a post (a hood arc is thinner)
POST_GROOVE = 1e-3  # m: narrower dips in the post profile are grooves in one post top
POST_GAP = 0.01  # m depth step that ends the material under a top edge
POST_CLUSTER = 2e-3  # m across: peaks this close to the nearest one compete vertically
POST_MIN, POST_MAX = 3e-4, 8e-3  # m plausible post width (opening search)
SHOULDER_DROP = 5e-4  # m under the lower shoulder: notch walls measured there
NOTCH_WALL = 5e-4  # m a notch wall stands over its floor; lower bumps are floor
SHOULDER_SLOPE = 0.2  # profile rise per lateral step under which the wall has topped out
NOTCH_NEAR = 1e-3  # m: the notch floor reaches this close to the line (else: not its notch)
REFINE = 14  # bisection steps
REAR_TOL = 1e-3  # rad rear sight centre vs line
POST_TOL = 5e-4  # rad post top / centre vs line
ALIGN_PASSES = 8
ALIGN_DONE = 2e-6  # m largest frame move that ends alignment
CHUNK = 1 << 21  # ray x triangle pairs per batch
FRONT_KEY = 'frontSight'  # sight_front node extras: FRONT_KINDS item, default post (tools only; game ignores it)
FRONT_KINDS = ('post', 'ring', 'none')  # none: no sights modelled (M134); frames = nominal aim line, not checked
REAR_KEY = 'rearSight'  # sight_rear node extras: notch => notch even when a frame closes over it (M60 leaf; tools only)


def unit(v):
    v = np.asarray(v, dtype=np.float64)
    return v / np.linalg.norm(v)


def basis(forward, up):
    """(forward, up, right) orthonormal; up made perpendicular to forward."""
    f = unit(forward)
    u = np.asarray(up, dtype=np.float64) - f * np.dot(up, f)
    if np.dot(u, u) < 1e-12:
        raise ValueError('sight up is parallel to its line')
    u = unit(u)
    return f, u, np.cross(f, u)


class Mesh:
    """Triangles (T, 3, 3) in model units + owning part name per triangle."""

    def __init__(self, triangles, owners):
        self.tris = np.asarray(triangles, dtype=np.float64).reshape(-1, 3, 3)
        self.owners = list(owners)
        self.v0 = self.tris[:, 0]
        self.e1 = self.tris[:, 1] - self.v0
        self.e2 = self.tris[:, 2] - self.v0

    def along(self, origin, d):
        """Every hit on the ray origin + t d (unit d), t > 0: sorted [(t, triangle)]."""
        p = np.cross(d, self.e2)
        det = np.einsum('tk,tk->t', p, self.e1)
        ok = np.abs(det) > 1e-14
        inv = np.where(ok, 1 / np.where(ok, det, 1), 0)
        tv = origin - self.v0
        uu = np.einsum('tk,tk->t', tv, p) * inv
        q = np.cross(tv, self.e1)
        vv = q @ d * inv
        t = np.einsum('tk,tk->t', self.e2, q) * inv
        ok &= (uu >= 0) & (uu <= 1) & (vv >= 0) & (uu + vv <= 1) & (t > 1e-12)
        return sorted(zip(t[ok].tolist(), np.nonzero(ok)[0].tolist()))

    def fan(self, origin, f, u, r, xs, zs, near=0.0, tiles=24):
        """First hit beyond depth `near` (along f) on origin -> f + x r + z u per (x, z); triangles binned by their
        projection into tiles. -> (depth along f, triangle; -1 none)."""
        origin = np.asarray(origin, dtype=np.float64)
        xs, zs = np.asarray(xs, dtype=np.float64).ravel(), np.asarray(zs, dtype=np.float64).ravel()
        dirs = f + xs[:, None] * r + zs[:, None] * u
        depth_out = np.full(len(xs), np.inf)
        tri_out = np.full(len(xs), -1)
        rel = self.tris - origin
        depth = rel @ f
        ahead = depth.max(axis=1) > near
        rel, depth, index = rel[ahead], depth[ahead], np.nonzero(ahead)[0]
        if not len(index) or not len(xs):
            return depth_out, tri_out
        straddle = depth.min(axis=1) <= 1e-9
        safe = np.where(depth > 1e-9, depth, 1e-9)
        px, pz = (rel @ r) / safe, (rel @ u) / safe
        lo_x, hi_x = np.where(straddle, -np.inf, px.min(axis=1)), np.where(straddle, np.inf, px.max(axis=1))
        lo_z, hi_z = np.where(straddle, -np.inf, pz.min(axis=1)), np.where(straddle, np.inf, pz.max(axis=1))
        ex = np.linspace(xs.min(), xs.max(), tiles + 1)
        ez = np.linspace(zs.min(), zs.max(), tiles + 1)
        ix = np.clip(np.searchsorted(ex, xs, side='right') - 1, 0, tiles - 1)
        iz = np.clip(np.searchsorted(ez, zs, side='right') - 1, 0, tiles - 1)
        tile_of = ix * tiles + iz
        order = np.argsort(tile_of, kind='stable')
        bounds = np.searchsorted(tile_of[order], np.arange(tiles * tiles + 1))
        for tile in range(tiles * tiles):
            rays = order[bounds[tile]:bounds[tile + 1]]
            if not len(rays):
                continue
            x0, x1 = xs[rays].min(), xs[rays].max()
            z0, z1 = zs[rays].min(), zs[rays].max()
            cand = index[(hi_x >= x0) & (lo_x <= x1) & (hi_z >= z0) & (lo_z <= z1)]
            if len(cand):
                depth_out[rays], tri_out[rays] = self._first(origin, dirs[rays], cand, near)
        return depth_out, tri_out

    def _first(self, origin, dirs, cand, near):
        """dirs: f-normalised (dir . f = 1) => t = depth along f."""
        v0, e1, e2 = self.v0[cand], self.e1[cand], self.e2[cand]
        tv = origin - v0
        q = np.cross(tv, e1)
        tq = np.einsum('tk,tk->t', e2, q)
        best_t = np.full(len(dirs), np.inf)
        best_i = np.full(len(dirs), -1)
        step = max(1, CHUNK // len(cand))
        for s in range(0, len(dirs), step):
            d = dirs[s:s + step]
            p = np.cross(d[:, None], e2)
            det = np.einsum('rtk,tk->rt', p, e1)
            ok = np.abs(det) > 1e-14
            inv = np.where(ok, 1 / np.where(ok, det, 1), 0)
            uu = np.einsum('rtk,tk->rt', p, tv) * inv
            vv = (d @ q.T) * inv
            t = tq[None] * inv
            ok &= (uu >= 0) & (uu <= 1) & (vv >= 0) & (uu + vv <= 1) & (t > near)
            t = np.where(ok, t, np.inf)
            j = np.argmin(t, axis=1)
            rows = np.arange(len(j))
            best_t[s:s + step] = t[rows, j]
            best_i[s:s + step] = np.where(np.isfinite(t[rows, j]), cand[j], -1)
        return best_t, best_i


def eye(rear, front, up, cheek):
    f, _, _ = basis(np.subtract(front, rear), up)
    rear = np.asarray(rear, dtype=np.float64)
    return rear if cheek is None else rear + f * np.dot(np.subtract(cheek, rear), f)


def near_cut(mesh, at, f, mpu):
    """ViewmodelRenderer.clearance: deepest centre-ray hit within BLOCK_NEAR + BLOCK_MARGIN, else HAND_NEAR. m."""
    hits = [t for t, _ in mesh.along(at, f) if t * mpu <= BLOCK_NEAR]
    return max(hits) * mpu + BLOCK_MARGIN if hits else HAND_NEAR


def bisect(test, lo, hi):
    """Vectorised edge search: test(lo) False, test(hi) True per element -> lo end of the final bracket (test
    False there)."""
    lo, hi = np.array(lo, dtype=np.float64), np.array(hi, dtype=np.float64)
    for _ in range(REFINE):
        mid = (lo + hi) / 2
        hit = test(mid)
        lo, hi = np.where(hit, lo, mid), np.where(hit, mid, hi)
    return lo


class View:
    """Rays from the eye; depth classes: rear sight = within REAR_DEPTH of the nearest occluder around the line."""

    def __init__(self, mesh, at, f, u, r, near, mpu, front=None, post_hint=None):
        self.mesh, self.at, self.f, self.u, self.r, self.near, self.mpu = mesh, at, f, u, r, near / mpu, mpu
        self.front, self.post_hint = front, post_hint
        self.rear_depth = None

    def depth(self, xs, zs):
        return self.mesh.fan(self.at, self.f, self.u, self.r, xs, zs, self.near)

    def is_rear(self, xs, zs):
        d, _ = self.depth(xs, zs)
        return d < self.rear_depth + REAR_DEPTH / self.mpu

    def far(self):
        """Depth past which nothing is front sight: FRONT_REACH beyond the sight_front frame (muzzle brake behind a
        short-radius post fills the post profile)."""
        return np.inf if self.front is None else float(np.dot(np.subtract(self.front, self.at), self.f)) \
            + FRONT_REACH / self.mpu

    def is_front(self, xs, zs):
        d, _ = self.depth(xs, zs)
        return np.isfinite(d) & (d >= self.rear_depth + REAR_DEPTH / self.mpu) & (d <= self.far())


def rear_sight(view, kind=None):
    """Radial walks from the line: nearest occluder = rear sight. Closed => aperture centre (`kind` notch: notch under
    the frame's lower edge over the line); open side(s) => notch (centre across the opening; open up => height = lower
    shoulder top). Tangents; None axis = unbounded."""
    angles = 2 * np.pi * np.arange(WALK_ANGLES) / WALK_ANGLES
    radii = np.tan(np.linspace(0, WINDOW, WALK_SAMPLES + 1)[1:])
    ca, sa = np.cos(angles)[:, None], np.sin(angles)[:, None]
    depth, _ = view.depth((ca * radii).ravel(), (sa * radii).ravel())
    depth = depth.reshape(len(angles), len(radii))
    if not np.isfinite(depth).any():
        return {'status': 'none'}
    # Nearest layer per direction (the rear sight hides what lies beyond it); median over directions that see one.
    nearest = depth.min(axis=1)
    view.rear_depth = float(np.median(nearest[np.isfinite(nearest)]))
    if view.front is not None and view.rear_depth > float(np.dot(np.subtract(view.front, view.at), view.f)) \
            - FRONT_HOOD / view.mpu:
        # nearest layer = the front sight (rear wider than WINDOW: UMP45 U) => no rear sight seen, not a hood "aperture"
        return {'status': 'none'}
    limit = view.rear_depth + REAR_DEPTH / view.mpu
    rear = depth < limit
    found = rear.any(axis=1)
    k = np.argmax(rear, axis=1)
    lo = np.where(k > 0, radii[np.maximum(k - 1, 0)], 0.0)
    edge = np.full(len(angles), np.inf)
    if found.any():
        a = np.nonzero(found)[0]
        edge[a] = bisect(lambda rho: view.is_rear(np.cos(angles[a]) * rho, np.sin(angles[a]) * rho),
                         lo[a], radii[k[a]])
    half = WALK_ANGLES // 2
    out = {'status': 'ok', 'depth': view.rear_depth, 'clear': float(edge[found].min()) if found.any() else None,
           'open': sorted({('right', 'up', 'left', 'down')[int(((x + np.pi / 4) % (2 * np.pi)) // (np.pi / 2))]
                           for x, ok in zip(angles, found) if not ok})}
    centre_d, _ = view.depth([0.0], [0.0])
    if centre_d[0] < limit:
        out['status'] = 'blocked'
        out['depth'] = view.rear_depth = float(centre_d[0])
        out['openings'] = openings(view, float(np.dot(np.subtract(view.front, view.at), view.f)))
        return out
    pairs = [i for i in range(half) if found[i] and found[i + half]]
    if not out['open'] and kind != 'notch':
        mids = np.array([(edge[i] - edge[i + half]) / 2 * np.array([ca[i, 0], sa[i, 0]]) for i in pairs])
        # mean over directions of (c . d) d = c / 2
        out['kind'], out['x'], out['z'] = 'aperture', 2 * float(mids[:, 0].mean()), 2 * float(mids[:, 1].mean())
        return out
    out['kind'] = 'notch'
    up = WALK_ANGLES // 4
    out.update(notch(view, edge[up] if kind == 'notch' and found[up] else np.tan(WINDOW)))
    down = 3 * WALK_ANGLES // 4
    if out['x'] is None and (not found[down] or edge[down] > NOTCH_NEAR / view.mpu / view.rear_depth):
        # No opening at the line and not resting on the rear sight's top: looking past it.
        out['status'] = 'over'
        out['below_mm'] = edge[down] * view.rear_depth * view.mpu * 1000 if found[down] else None
        out['openings'] = openings(view, float(np.dot(np.subtract(view.front, view.at), view.f)))
    return out


def openings(view, front_depth):
    """Line blocked: everything clearly nearer than sight_front (< OPENING_NEAR x its depth) seen +-WINDOW finely
    and +-SEARCH coarsely -> candidate openings [(x, z, depth)]: enclosed holes (centre; depth = their rim's median),
    then the nearest open points (depth = the blocker's); each nearest the line first. Tangents."""
    holes, free = set(), set()
    for half, samples in ((WINDOW, 2 * WALK_SAMPLES + 1), (SEARCH, SEARCH_SAMPLES)):
        h, f = openings_in(view, half, samples, OPENING_NEAR * front_depth)
        holes.update(h)
        free.update(f)
    return [c for group in (holes, free) for c in sorted(group, key=lambda c: math.hypot(c[0], c[1]))]


def openings_in(view, half, samples, near):
    steps = np.tan(np.linspace(-half, half, samples))
    n = len(steps)
    xs, zs = np.meshgrid(steps, steps[::-1])
    depth, _ = view.depth(xs.ravel(), zs.ravel())
    depth = depth.reshape(n, n)
    solid = depth < near
    label = np.zeros((n, n), dtype=np.int64)
    out, count = [], 0
    for i in range(n):
        for j in range(n):
            if solid[i, j] or label[i, j]:
                continue
            count += 1
            label[i, j] = count
            stack, cells, border = [(i, j)], [], False
            while stack:
                a, b = stack.pop()
                cells.append((a, b))
                border |= a in (0, n - 1) or b in (0, n - 1)
                for c, d in ((a + 1, b), (a - 1, b), (a, b + 1), (a, b - 1)):
                    if 0 <= c < n and 0 <= d < n and not solid[c, d] and not label[c, d]:
                        label[c, d] = count
                        stack.append((c, d))
            if not border:
                cells = np.array(cells)
                hx, hz = xs[cells[:, 0], cells[:, 1]], zs[cells[:, 0], cells[:, 1]]
                rim = [depth[c, d] for a, b in cells for c, d in ((a + 1, b), (a - 1, b), (a, b + 1), (a, b - 1))
                       if solid[c, d]]
                out.append((float((hx.min() + hx.max()) / 2), float((hz.min() + hz.max()) / 2),
                            float(np.median(rim))))
    free = np.nonzero(~solid.ravel())[0]
    if not len(free):
        return out, []
    k = free[np.argmin(np.hypot(xs.ravel()[free], zs.ravel()[free]))]
    return out, [(float(xs.ravel()[k]), float(zs.ravel()[k]), view.rear_depth)]


def profile(view, test, xs, z_hi):
    """Per column x: highest z in [-z_hi, z_hi] where test(x, z) (scanned, then bisected); nan = none."""
    rows = np.tan(np.linspace(np.arctan(z_hi), -np.arctan(z_hi), len(xs)))
    gx, gz = np.meshgrid(xs, rows)
    hit = test(gx.ravel(), gz.ravel()).reshape(gx.shape)
    first = np.argmax(hit, axis=0)
    some = hit.any(axis=0)
    top = np.full(len(xs), np.nan)
    if some.any():
        c = np.nonzero(some)[0]
        lo = rows[first[c]]
        hi = np.where(first[c] > 0, rows[np.maximum(first[c] - 1, 0)], lo)
        top[c] = -bisect(lambda z: test(xs[c], -z), -hi, -lo)
    return top


def notch(view, z_hi=np.tan(WINDOW)):
    """Rear sight top-edge profile: notch floor = plateau reached stepping down from the line toward the nearer drop;
    its opening must come NOTCH_NEAR to the line (else no notch). Shoulders = where each wall stops climbing; centre between
    the walls SHOULDER_DROP under the lower shoulder. Tangents."""
    xs = np.tan(np.linspace(-WINDOW, WINDOW, 2 * WALK_SAMPLES + 1))
    top = profile(view, view.is_rear, xs, z_hi)
    open_below = -1e3  # column with no rear sight at all
    p = np.nan_to_num(top, nan=open_below)
    wall = NOTCH_WALL / view.mpu / view.rear_depth
    origin = c = len(xs) // 2
    reach = NOTCH_NEAR / view.mpu / view.rear_depth
    # Notch floor: from the line, plateau by plateau down toward the drop nearer the line.
    while True:
        a = b = c
        while a > 0 and abs(p[a - 1] - p[c]) < 1e-12:
            a -= 1
        while b < len(p) - 1 and abs(p[b + 1] - p[c]) < 1e-12:
            b += 1
        if a == 0 or b == len(p) - 1:
            return {'x': None, 'z': None}
        drops = [k for k in (a - 1, b + 1) if p[k] < p[c]]
        if not drops:
            break
        c = min(drops, key=lambda k: abs(k - origin))

    def shoulder(direction):
        """Out of the floor: climbing, floor bumps (under NOTCH_WALL) passed; stops where the wall climbs less
        steeply than SHOULDER_SLOPE. None = no wall."""
        i = a if direction < 0 else b
        while 0 <= i + direction < len(p) and (p[i] < p[c] + wall or p[i + direction] - p[i]
                                               > SHOULDER_SLOPE * abs(xs[i + direction] - xs[i])):
            i += direction
        return i if p[i] >= p[c] + wall else None

    li, ri = shoulder(-1), shoulder(1)
    if li is None or ri is None:
        return {'x': None, 'z': None}
    z = float(min(p[li], p[ri]))
    level = z - SHOULDER_DROP / view.mpu / view.rear_depth
    left = xs[li:c + 1][np.nonzero(p[li:c + 1] < level)[0][0] - 1] if (p[li:c + 1] < level).any() else None
    right_hits = np.nonzero(p[c:ri + 1] < level)[0]
    right = xs[c + right_hits[-1] + 1] if len(right_hits) else None
    if left is None or right is None or left > reach or right < -reach:
        return {'x': None, 'z': None}
    return {'x': float((left + right) / 2), 'z': z}


def closing(heights, width):
    """Dips narrower than `width` columns filled (grooved / split post tops); nan = nothing."""
    h = np.nan_to_num(heights, nan=-np.inf)
    pad = width // 2 + 1
    grown = np.array([h[max(i - pad, 0):i + pad + 1].max() for i in range(len(h))])
    shrunk = np.array([grown[max(i - pad, 0):i + pad + 1].min() for i in range(len(h))])
    out = np.minimum(np.maximum(shrunk, h), np.where(np.isfinite(h), np.inf, -np.inf))
    return np.where(np.isfinite(out), out, np.nan)


def peaks_of(heights, rise):
    """Plateau columns of prominent peaks: on each side the profile falls `rise` under it (or ends) before rising
    over it."""
    h = np.nan_to_num(heights, nan=-np.inf)
    n = len(h)
    peaks = []
    i = 0
    while i < n:
        if not np.isfinite(h[i]):
            i += 1
            continue
        j = i
        while j + 1 < n and abs(h[j + 1] - h[i]) < 1e-12:
            j += 1
        top = h[i]

        def falls(k, direction):
            while 0 <= k < n:
                if h[k] > top + 1e-12:
                    return False
                if h[k] < top - rise:
                    return True
                k += direction
            return True

        if falls(i - 1, -1) and falls(j + 1, 1):
            peaks.append(np.arange(i, j + 1))
        i = j + 1
    return peaks


def front_post(view):
    """Front sight beyond the rear sight, on a grid round the line. Per column: topmost front-sight top edge with
    POST_SOLID of material under it (front sight or the rear sight hiding it), so a hood's thin arc above the post
    never counts. Prominent peaks of that profile = candidates, measured (top bisected; centre / width under it);
    slanted ones dropped. Pick: align's 3D hint, else (between others first) nearest the line across, then (within
    POST_CLUSTER: a hood apex above the post) nearest it vertically. Tangents; None = nothing."""
    steps = np.tan(np.linspace(-POST_WINDOW, POST_WINDOW, POST_SAMPLES))
    n = len(steps)
    xs, zs = np.meshgrid(steps, steps[::-1])
    depth, _ = view.depth(xs.ravel(), zs.ravel())
    depth = depth.reshape(n, n)
    limit = view.rear_depth + REAR_DEPTH / view.mpu
    front = np.isfinite(depth) & (depth >= limit) & (depth <= view.far())
    if not front.any():
        return None
    front_depth = float(np.dot(np.subtract(view.front, view.at), view.f)) if view.front is not None \
        else view.rear_depth
    solid_rows = POST_SOLID / view.mpu / front_depth / (steps[1] - steps[0])
    heights = np.full(n, np.nan)
    gap = POST_GAP / view.mpu
    for j in range(n):
        for i in range(1, n):
            if front[i, j] and not front[i - 1, j]:
                # Same piece below: depth within POST_GAP of the edge's, or the rear sight hiding it.
                same = (np.abs(depth[i:, j] - depth[i, j]) <= gap) | (depth[i:, j] < limit)
                run = np.argmin(same) if not same.all() else n - i
                if run >= solid_rows or i + run == n:
                    heights[j] = zs[i, 0]
                    break
    closed = closing(heights, int(math.ceil(POST_GROOVE / view.mpu / front_depth / (steps[1] - steps[0]))))
    candidates = [m for m in (measure(view, closed, steps, cols) for cols in
                              peaks_of(closed, POST_RISE / view.mpu / front_depth)) if m is not None]
    if not candidates:
        return None
    if view.post_hint is not None:
        # Align tracks the post in 3D: near / far faces of one post trade places as the line moves.
        return min(candidates, key=lambda m: np.linalg.norm(
            view.at + (view.f + m['x'] * view.r + m['z'] * view.u) * m['depth'] - view.post_hint))
    # A post stands between its ears / legs: candidates with others on both sides first.
    inner = [m for m in candidates if any(o['x'] < m['x'] for o in candidates)
             and any(o['x'] > m['x'] for o in candidates)]
    pool = inner or candidates
    nearest = min(pool, key=lambda m: abs(m['x']))
    cluster = POST_CLUSTER / view.mpu / front_depth
    return min((m for m in pool if abs(m['x'] - nearest['x']) <= cluster), key=lambda m: abs(m['z']))


def front_ring(view):
    """Front ring beyond the rear sight: radial walks from the line, first edge each way bisected; centre = mean of
    opposite edges' midpoints (aperture rule). A way open or meeting the rear sight first, or the line on the ring =>
    None. Tangents."""
    angles = 2 * np.pi * np.arange(WALK_ANGLES) / WALK_ANGLES
    radii = np.tan(np.linspace(0, WINDOW, WALK_SAMPLES + 1)[1:])
    ca, sa = np.cos(angles)[:, None], np.sin(angles)[:, None]
    depth, _ = view.depth((ca * radii).ravel(), (sa * radii).ravel())
    depth = depth.reshape(len(angles), len(radii))
    hit = np.isfinite(depth)
    k = np.argmax(hit, axis=1)
    if not hit.any(axis=1).all() or (k == 0).any():
        return None
    first = depth[np.arange(len(angles)), k]
    if (first < view.rear_depth + REAR_DEPTH / view.mpu).any():
        return None
    edge = bisect(lambda rho: np.isfinite(view.depth(np.cos(angles) * rho, np.sin(angles) * rho)[0]), radii[k - 1],
                  radii[k])
    half = WALK_ANGLES // 2
    mids = np.array([(edge[i] - edge[i + half]) / 2 * np.array([ca[i, 0], sa[i, 0]]) for i in range(half)])
    return {'kind': 'ring', 'x': 2 * float(mids[:, 0].mean()), 'z': 2 * float(mids[:, 1].mean()),
            'radius': float(edge.mean()), 'depth': float(np.median(first)), 'part': None}


def front_sight(view, kind):
    if kind not in FRONT_KINDS:
        raise ValueError('%s %r: one of %s' % (FRONT_KEY, kind, FRONT_KINDS))
    return front_ring(view) if kind == 'ring' else front_post(view)


def measure(view, heights, steps, columns):
    """One peak's top (bisected), centre / width under it, depth; None = slanted edge or unmeasurable."""
    n = len(steps)
    step = steps[1] - steps[0]
    tops = -bisect(lambda z: view.is_front(steps[columns], -z), -(heights[columns] + step), -heights[columns])
    k = int(np.argmax(tops))
    top = float(tops[k])
    d, tri = view.depth([steps[columns[k]]], [top - step * 2.0 ** -REFINE])
    distance = float(d[0])
    if not np.isfinite(distance):
        return None
    inside = steps[columns[k]]
    j = columns[k]

    def sides(depth_under):
        """Edges at the deepest level <= depth_under (m) under the top where the post still shows (a notch hides it
        lower down): out along the profile while it stands over that level, then bisected. -> (left, right, level)"""
        levels = top - depth_under / view.mpu / distance * 0.5 ** np.arange(8)
        shows = view.is_front(np.full(len(levels), inside), levels)
        level = levels[np.argmax(shows)] if shows.any() else top - step * 2.0 ** -REFINE
        lo, hi = j, j
        while lo > 0 and heights[lo - 1] >= level - step:
            lo -= 1
        while hi < n - 1 and heights[hi + 1] >= level - step:
            hi += 1
        at = np.array([level])
        return (bisect(lambda x: ~view.is_front(x, at), [inside], [steps[max(lo - 1, 0)]])[0],
                bisect(lambda x: ~view.is_front(x, at), [inside], [steps[min(hi + 1, n - 1)]])[0], level)

    left, right, _ = sides(POST_CENTRE_AT)
    wide_l, wide_r, _ = sides(POST_WIDTH_AT)
    # Slanted band (not a post): centre drifts with depth under the tip, measured clear of the cut tip.
    upper_l, upper_r, upper = sides(POST_SLANT_AT[0])
    lower_l, lower_r, lower = sides(POST_SLANT_AT[1])
    if upper - lower > 0.5 * (POST_SLANT_AT[1] - POST_SLANT_AT[0]) / view.mpu / distance \
            and abs((lower_l + lower_r) - (upper_l + upper_r)) / 2 > POST_SLANT * (upper - lower):
        return None
    return {'kind': 'post', 'x': float((left + right) / 2), 'z': top, 'width': float(wide_r - wide_l),
            'depth': distance, 'part': view.mesh.owners[int(tri[0])] if tri[0] >= 0 else None}


def check(mesh, rear, rear_up, front, cheek, breech, muzzle, mpu, post_hint=None, front_kind='post', rear_kind=None):
    """Report: line, bore comparison, rear sight + front sight (`post`: post / ring by `front_kind`) as seen from the
    eye (tangents x / z; mm / mrad keys)."""
    rear, front = np.asarray(rear, dtype=np.float64), np.asarray(front, dtype=np.float64)
    length = float(np.linalg.norm(front - rear))
    if length < 1e-6:
        raise ValueError('sight frames coincide')
    f, u, r = basis(front - rear, rear_up)
    at = eye(rear, front, rear_up, cheek)
    mm = 1000 * mpu
    out = {'length_mm': length * mm, 'direction': f.tolist(), 'eye': at.tolist()}
    if breech is not None and muzzle is not None:
        bf, bu, br = basis(np.subtract(muzzle, breech), rear_up)
        pitch = math.atan2(np.dot(f, bu), np.dot(f, bf))
        yaw = math.atan2(np.dot(f, br), np.dot(f, bf))
        height = float(np.dot(at - breech, bu))
        out.update(pitch_mrad=pitch * 1e3, yaw_mrad=yaw * 1e3, height_mm=height * mm,
                   side_mm=float(np.dot(at - breech, br)) * mm,
                   cross_m=-height / math.tan(pitch) * mpu if pitch < -1e-9 and height > 0 else None)
    near = near_cut(mesh, at, f, mpu)
    out['near_mm'] = near * 1000
    view = View(mesh, at, f, u, r, near, mpu, front, post_hint)
    rs = rear_sight(view, rear_kind)
    if rs['status'] != 'none':
        rs['depth_mm'] = rs['depth'] * mm
        for axis in ('x', 'z'):
            if rs.get(axis) is not None:
                rs[axis + '_mrad'] = math.atan(rs[axis]) * 1e3
    out['rear'] = rs
    fp = front_sight(view, front_kind) if rs['status'] != 'none' else None
    if fp is not None:
        fp.update(x_mrad=math.atan(fp['x']) * 1e3, z_mrad=math.atan(fp['z']) * 1e3, depth_mm=fp['depth'] * mm,
                  x_mm=fp['x'] * fp['depth'] * mm, z_mm=fp['z'] * fp['depth'] * mm)
        fp.update({k + '_mm': fp[k] * fp['depth'] * mm for k in ('width', 'radius') if k in fp})
    out['post'], out['front_kind'] = fp, front_kind
    return out


def problems(report):
    """(errors, warnings) of the sight picture."""
    errors, warnings = [], []
    rs, fp = report['rear'], report['post']
    if rs['status'] == 'none':
        warnings.append('nothing around the line within %.0f mrad (no rear sight)' % (WINDOW * 1e3))
        return errors, warnings
    if rs['status'] == 'blocked':
        errors.append('line of sight hits the rear sight (%.0f mm from the eye)' % rs['depth_mm'])
        return errors, warnings
    if rs['status'] == 'over':
        errors.append('line of sight passes %s the rear sight, through no opening'
                      % ('%.1f mm over' % rs['below_mm'] if rs['below_mm'] is not None else 'beside'))
        return errors, warnings
    # Notch height vs the line = picture style (post top at the line is the aim either way): reported, not gated.
    axes = ('x', 'z') if rs['kind'] == 'aperture' else ('x',)
    if rs['kind'] == 'notch' and rs.get('x') is None:
        warnings.append('no notch at the line (rear sight top flat there)')
    elif max(abs(rs.get(a + '_mrad') or 0.0) for a in axes) > REAR_TOL * 1e3:
        errors.append('%s centre %s mrad off the line (Align irons)'
                      % (rs['kind'], fmt_xz({a + '_mrad': rs.get(a + '_mrad') for a in axes})))
    if fp is None and report['front_kind'] == 'ring':
        errors.append('no front ring closed round the line within %.0f mrad' % (WINDOW * 1e3))
    elif fp is None:
        warnings.append('no front post seen within %.0f mrad of the line' % (POST_WINDOW * 1e3))
    elif max(abs(fp['x_mrad']), abs(fp['z_mrad'])) > POST_TOL * 1e3:
        errors.append('front %s %s mrad off the line (Align irons)'
                      % ('ring centre' if fp['kind'] == 'ring' else 'post top', fmt_xz(fp)))
    return errors, warnings


def fmt_xz(feature):
    return ', '.join(s for s in ('%+.2f right' % feature['x_mrad'] if feature.get('x_mrad') is not None else '',
                                 '%+.2f up' % feature['z_mrad'] if feature.get('z_mrad') is not None else '') if s)


def lines(report):
    out = ['line %.1f mm, dir (%.4f, %.4f, %.4f)' % (report['length_mm'], *report['direction'])]
    if 'pitch_mrad' in report:
        out.append('vs bore: pitch %+.2f mrad, yaw %+.2f mrad' % (report['pitch_mrad'], report['yaw_mrad']))
        out.append('eye %.1f mm over bore, %+.1f mm right%s' % (
            report['height_mm'], report['side_mm'],
            '; line crosses bore %.1f m out' % report['cross_m'] if report['cross_m'] else ''))
    else:
        out.append('no breech + muzzle: bore comparison skipped')
    if report['near_mm'] > HAND_NEAR * 1000:
        out.append('near plane cut at %.1f mm (centre-ray blocker)' % report['near_mm'])
    rs, fp = report['rear'], report['post']
    if rs['status'] == 'none':
        out.append('rear sight: none within %.0f mrad' % (WINDOW * 1e3))
    elif rs['status'] == 'blocked':
        out.append('rear sight: LINE BLOCKED at %.0f mm' % rs['depth_mm'])
    elif rs['status'] == 'over':
        out.append('rear sight %.0f mm out: line passes %s it' % (
            rs['depth_mm'], '%.1f mm over' % rs['below_mm'] if rs['below_mm'] is not None else 'beside'))
    else:
        out.append('rear %s %.0f mm out: %s %s mrad%s%s' % (
            rs['kind'], rs['depth_mm'], 'centre' if rs['kind'] == 'aperture' else 'centre / shoulders',
            fmt_xz(rs) or '-', ', clear %.1f mrad' % (math.atan(rs['clear']) * 1e3)
            if rs['clear'] else '', ', open ' + '/'.join(rs['open']) if rs['open'] else ''))
    if fp is None:
        out.append('%s: none seen within %.0f mrad' % (('ring', WINDOW * 1e3) if report['front_kind'] == 'ring'
                                                        else ('post', POST_WINDOW * 1e3)))
    elif fp['kind'] == 'ring':
        out.append('ring %.0f mm out: centre %+.2f right, %+.2f up mrad (%+.2f, %+.2f mm), radius %.1f mm'
                   % (fp['depth_mm'], fp['x_mrad'], fp['z_mrad'], fp['x_mm'], fp['z_mm'], fp['radius_mm']))
    else:
        out.append('post %.0f mm out: top %+.2f mrad (%+.2f mm), centre %+.2f mrad (%+.2f mm), width %.2f mm'
                   % (fp['depth_mm'], fp['z_mrad'], fp['z_mm'], fp['x_mrad'], fp['x_mm'], fp['width_mm']))
    return out


def align(mesh, rear, rear_up, front, cheek, breech, muzzle, mpu, move_rear=True, move_front=True, front_kind='post',
          rear_kind=None):
    """Line onto rear sight centre (notch: lateral + shoulder height when open up) and post top (ring: its centre), each
    frame kept at its own depth along f; repeated (the eye follows the line). move_rear False => line pivots about sight_rear, front
    False => about sight_front. Returns (rear, front, report, passes); ValueError when a feature is missing."""
    rear, front = np.array(rear, dtype=np.float64), np.array(front, dtype=np.float64)
    report = hint = None
    for passes in range(1, ALIGN_PASSES + 1):
        report = check(mesh, rear, rear_up, front, cheek, breech, muzzle, mpu, hint, front_kind, rear_kind)
        rs, fp = report['rear'], report['post']
        if rs['status'] == 'none':
            raise ValueError('no rear sight around the line')
        f, u, r = basis(front - rear, rear_up)
        at = np.asarray(report['eye'])
        if rs['status'] in ('blocked', 'over'):
            rear = through_opening(mesh, rear, rear_up, front, cheek, breech, muzzle, mpu, rs, at, f, u, r, front_kind,
                                   rear_kind)
            continue
        if fp is None and move_rear:
            # Rear centred first (front kept); the post may come into view.
            new = rear_centred(rear, front, rs, at, f, u, r)
            if np.linalg.norm(new - rear) * mpu < ALIGN_DONE:
                raise ValueError('no front %s seen around the line' % front_kind)
            rear = new
            continue
        if fp is None:
            raise ValueError('no front %s seen around the line' % front_kind)
        p = hint = at + (f + fp['x'] * r + fp['z'] * u) * fp['depth']
        a = rear_point(rs, at, f, u, r)
        if not move_rear:
            a = rear
        if not move_front:
            p = front
        new = along(a, p, (rear, front), at, f)
        moved = max(np.linalg.norm(new[0] - rear), np.linalg.norm(new[1] - front))
        rear, front = new
        if moved * mpu < ALIGN_DONE:
            break
    return rear, front, check(mesh, rear, rear_up, front, cheek, breech, muzzle, mpu, hint, front_kind), passes


def rear_point(rs, at, f, u, r):
    """Rear sight centre in space (notch: at line height)."""
    z = (rs.get('z') or 0.0) if rs['kind'] == 'aperture' else 0.0
    return at + (f + (rs.get('x') or 0.0) * r + z * u) * rs['depth']


def along(a, p, frames, at, f):
    """Frames moved onto line a -> p, each kept at its own depth along f."""
    line = unit(p - a)
    return [a + line * (np.dot(x - at, f) - np.dot(a - at, f)) / np.dot(line, f) for x in frames]


def rear_centred(rear, front, rs, at, f, u, r):
    return along(rear_point(rs, at, f, u, r), front, (rear,), at, f)[0]


def through_opening(mesh, rear, rear_up, front, cheek, breech, muzzle, mpu, rs, at, f, u, r, front_kind,
                    rear_kind=None):
    """Blocked line: sight_rear moved (at its depth, front kept) through the nearest opening that, once centred on,
    shows the front sight (post: plausible width)."""
    for x, z, depth in rs['openings']:
        trial = along(at + (f + x * r + z * u) * depth, front, (rear,), at, f)[0]
        for _ in range(ALIGN_PASSES):
            report = check(mesh, trial, rear_up, front, cheek, breech, muzzle, mpu, front_kind=front_kind,
                           rear_kind=rear_kind)
            if report['rear']['status'] != 'ok':
                break
            tf, tu, tr = basis(front - trial, rear_up)
            new = rear_centred(trial, front, report['rear'], np.asarray(report['eye']), tf, tu, tr)
            if np.linalg.norm(new - trial) * mpu < ALIGN_DONE:
                break
            trial = new
        post = report['post']
        if report['rear']['status'] == 'ok' and post is not None and (post['kind'] == 'ring' or (
                abs(post['x']) < 0.8 * math.tan(POST_WINDOW) and POST_MIN <= post['width_mm'] / 1000 <= POST_MAX)):
            return trial
    raise ValueError('line of sight hits the rear sight; no opening within %.0f mrad shows a front %s'
                     % (SEARCH * 1e3, front_kind))


def picture(mesh, rear, rear_up, front, cheek, mpu, half=0.04, size=161, front_kind='post', rear_kind=None):
    """Sight picture from the eye (near cut applied), +-half rad: RGB uint8 (size, size, 3). Rear sight dark, beyond
    grey (nearer = darker), nothing white, line of sight red cross."""
    f, u, r = basis(np.subtract(front, rear), rear_up)
    at = eye(rear, front, rear_up, cheek)
    view = View(mesh, at, f, u, r, near_cut(mesh, at, f, mpu), mpu, np.asarray(front, dtype=np.float64))
    rs = rear_sight(view, rear_kind)
    steps = np.tan(np.linspace(-half, half, size))
    xs, zs = np.meshgrid(steps, steps[::-1])
    depth, _ = view.depth(xs, zs)
    depth = depth.reshape(size, size)
    image = np.full((size, size, 3), 255, np.uint8)
    hit = np.isfinite(depth)
    limit = view.rear_depth + REAR_DEPTH / mpu if rs['status'] != 'none' else -np.inf
    far = hit & (depth >= limit)
    if far.any():
        lo, hi = depth[far].min(), depth[far].max()
        image[far] = (110 + 110 * (depth[far] - lo) / max(hi - lo, 1e-9)).astype(np.uint8)[:, None]
    image[hit & ~far] = 45
    c = size // 2
    image[c, :] = image[:, c] = (220, 30, 30)
    fp = front_sight(view, front_kind) if rs['status'] == 'ok' else None
    scale = (size - 1) / 2 / math.tan(half)
    for feature, colour in ((rs if rs['status'] == 'ok' else None, (40, 90, 255)), (fp, (20, 200, 40))):
        if feature is None:
            continue
        x, z = feature.get('x'), feature.get('z')
        col = c + round((x if x is not None else 0) * scale)
        row = c - round((z if z is not None else 0) * scale)
        rows = slice(max(row - 3, 0), row + 4) if z is not None else slice(None)
        cols = slice(max(col - 3, 0), col + 4) if x is not None else slice(None)
        if x is not None and z is not None:
            image[row, cols] = image[rows, col] = colour
        elif x is not None:
            image[:, col] = colour
        elif z is not None:
            image[row, :] = colour
    return image


# ---------------------------------------------------------------- glTF


def reference_time(definition):
    """(clip, seconds) of the game's reference pose: `aim` end, else `idle` start; None = rest."""
    animations = definition.get('animations') or {}
    for action, key in (('aim', 'end'), ('idle', 'start')):
        value = animations.get(action)
        value = value[0] if isinstance(value, list) and value else value
        if isinstance(value, dict) and value.get('clip') not in (None, '*'):
            return value['clip'], float(value.get(key, 0.0))
    return None


def model_mesh(model, world, hide=()):
    """Mesh primitives' triangles in model space at `world` (Gltf.world), skinned by their joints; subtrees of the
    `hide` node names and nodes outside the scene (not drawn) left out (gun `hide`: hidden by default)."""
    tris, owners = [], []
    doc = model.doc
    hidden = {d for name in hide for slot in model.by_name.get(name, []) for d in model.descendants(slot)}
    drawn = {d for root in doc['scenes'][doc.get('scene', 0)]['nodes'] for d in model.descendants(root)}
    for slot, node in enumerate(model.nodes):
        if 'mesh' not in node or slot in hidden or slot not in drawn:
            continue
        for prim in doc['meshes'][node['mesh']]['primitives']:
            if prim.get('mode', 4) != 4:
                continue
            points = model.accessor(prim['attributes']['POSITION'])
            homogeneous = np.c_[points, np.ones(len(points))]
            if 'skin' in node and 'JOINTS_0' in prim['attributes']:
                skin = doc['skins'][node['skin']]
                joints = skin['joints']
                inverse = (model.accessor(skin['inverseBindMatrices']).reshape(-1, 4, 4).transpose(0, 2, 1)
                           if 'inverseBindMatrices' in skin else np.tile(np.eye(4), (len(joints), 1, 1)))
                palette = np.array([world[j] for j in joints]) @ inverse
                index = model.accessor(prim['attributes']['JOINTS_0']).astype(np.int64)
                weight = model.accessor(prim['attributes']['WEIGHTS_0'])
                weight = weight / np.maximum(weight.sum(axis=1, keepdims=True), 1e-12)
                blend = np.einsum('vj,vjab->vab', weight, palette[index])
                placed = np.einsum('vab,vb->va', blend, homogeneous)[:, :3]
            else:
                placed = (homogeneous @ world[slot].T)[:, :3]
            index = (model.accessor(prim['indices']).astype(np.int64).reshape(-1, 3) if 'indices' in prim
                     else np.arange(len(placed)).reshape(-1, 3))
            tris.append(placed[index])
            owners += [node.get('name') or 'node %d' % slot] * len(index)
    return Mesh(np.concatenate(tris) if tris else np.zeros((0, 3, 3)), owners)


def model_rear_kind(model):
    """sight_rear node's REAR_KEY extra, None = by shape."""
    return next(((n.get('extras') or {}).get(REAR_KEY) for n in model.nodes
                 if (n.get('extras') or {}).get('mineassaultRole') == 'sight_rear'), None)


def model_front_kind(model):
    """sight_front node's FRONT_KEY extra, default post."""
    return next(((n.get('extras') or {}).get(FRONT_KEY, 'post') for n in model.nodes
                 if (n.get('extras') or {}).get('mineassaultRole') == 'sight_front'), 'post')


def model_frames(model, world):
    """Role -> (position, up) in model space; up = frame +Y (glTF)."""
    out = {}
    for slot, node in enumerate(model.nodes):
        role = (node.get('extras') or {}).get('mineassaultRole')
        if isinstance(role, str) and 'mineassaultInterface' not in (node.get('extras') or {}):
            out[role] = (world[slot][:3, 3].copy(), unit(world[slot][:3, 1]))
    return out


def ladder_level(model, world, frames, lift=0.0):
    """`ads.ladder` irons on the bore-parallel line through sight_front turned `lift` rad (notch up) about the post:
    `sight_leaf` subtree turned about its X through its origin (leaf_turn), else sight_rear subtree slid along its
    parent's +Y onto it. -> world."""
    role = lambda r: next((i for i, n in enumerate(model.nodes) if (n.get('extras') or {}).get('mineassaultRole') == r
                           and 'mineassaultInterface' not in n['extras']), None)  # noqa: E731
    rear, rear_up = frames['sight_rear']
    forward, bore_up, _ = basis(frames['muzzle'][0] - frames['breech'][0], rear_up)
    post = frames['sight_front'][0]
    back = -forward * np.cos(lift) + bore_up * np.sin(lift)
    out = [m.copy() for m in world]
    leaf = role('sight_leaf')
    if leaf is not None:
        turn = leaf_turn(world[leaf], rear, post, back)
        for d in model.descendants(leaf):
            out[d] = turn @ out[d]
        return out
    slot = role('sight_rear')
    travel = unit(world[model.parents[slot]][:3, 1])
    b = np.dot(travel, back)
    w = rear - post
    shift = travel * (b * np.dot(back, w) - np.dot(travel, w)) / (1 - b * b)
    for d in model.descendants(slot):
        out[d][:3, 3] += shift
    return out


def leaf_turn(leaf, notch, at, direction):
    """Model-space turn of a tangent leaf (`leaf` world: origin = hinge, X = axis) putting `notch` on the line `at` +
    s `direction`, both projected along the axis; root nearest the rest (game ViewmodelMath.leafAngle). -> 4x4."""
    axis = unit(leaf[:3, 0])
    hinge = leaf[:3, 3]
    flat = lambda v: v - np.dot(v, axis) * axis  # noqa: E731
    r0, p, f = flat(notch - hinge), flat(at - hinge), flat(direction)
    a, b, c = np.dot(f, f), np.dot(p, f), np.dot(p, p) - np.dot(r0, r0)
    root = np.sqrt(max(b * b - a * c, 0))
    angles = [np.arctan2(np.dot(np.cross(r0, p + t * f), axis), np.dot(r0, p + t * f))
              for t in ((-b - root) / a, (-b + root) / a)]
    angle = min(angles, key=abs)
    k = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
    turn = np.eye(4)
    turn[:3, :3] = np.eye(3) + np.sin(angle) * k + (1 - np.cos(angle)) * k @ k
    turn[:3, 3] = hinge - turn[:3, :3] @ hinge
    return turn


def check_model(model, definition, mpu, lift=0.0):
    """(report, mesh, frames, pose) for a gun model with an iron line; None without sight_rear + sight_front.
    `lift`: ladder line turn (ladder_level)."""
    pose = reference_time(definition)
    try:
        world = model.world(*pose) if pose else model.world()
    except ValueError:
        pose, world = None, model.world()
    frames = model_frames(model, world)
    if 'sight_rear' not in frames or 'sight_front' not in frames or model_front_kind(model) == 'none':
        return None
    if (definition.get('ads') or {}).get('ladder'):
        world = ladder_level(model, world, frames, lift)
        frames = model_frames(model, world)
    mesh = model_mesh(model, world, definition.get('hide', ()))
    get = lambda role: frames[role][0] if role in frames else None  # noqa: E731
    rear, rear_up = frames['sight_rear']
    report = check(mesh, rear, rear_up, get('sight_front'), get('cheek'), get('breech'), get('muzzle'), mpu,
                   front_kind=model_front_kind(model), rear_kind=model_rear_kind(model))
    return report, mesh, frames, pose
