"""Contact-relative motion assets (canonicalFrame mineassault-v2) and their source trajectories."""
from __future__ import annotations

import json
from pathlib import Path
import re
import subprocess

import numpy as np

from malib.axes import source_to_canonical_basis
from malib.gltf import Gltf, Writer, decompose, quaternion_from_rotation, quaternion_matrix, translation
from malib.rig import ROOT, Pose, load_def, mag_base, metres_per_unit

CANONICAL_FRAME = 'mineassault-v2'
# part channel -> the contact a hand rides it by (Java MotionChannel.grab): with it, the loader needs the part's origin
GRABS = {'charging_handle': 'charging_grab', 'bolt': 'bolt_grab', 'cover': 'cover_grab', 'pump': 'pump_grab', 'round': 'load_socket',
         'mag_release': 'mag_release_grab', 'forward_assist': 'forward_assist_grab'}
PIVOT = 'grip_right'
KEY_STEP = 1 / 30  # s
EASE_STEP = 1 / 60  # s
HANDS = ('hand_right', 'hand_left')


def canonical_matrix(forward, up):
    result = np.eye(4)
    result[:3, :3] = source_to_canonical_basis(forward, up)
    return result


# swing reprofiles, u in [0, 1] -> share of the run: `heavy` = minimum jerk (loaded frame swung by hand: eases out of
# rest, eases onto its stop); `latch` = same on u^1.4 (slow pick-up, peak late, short continuous arrival at the catch)
MIN_JERK = lambda u: u ** 3 * (10 - 15 * u + 6 * u * u)
EASES = {'heavy': MIN_JERK, 'latch': lambda u: MIN_JERK(u ** 1.4)}

SPLICE_GAP = 1 / 30
SPLICE_STEP = 1 / 30


def slerp(a, b, f):
    b = -b if np.dot(a, b) < 0 else b
    angle = np.arccos(np.clip(np.dot(a, b), -1, 1))
    if angle < 1e-6:
        return a + (b - a) * f
    return (np.sin((1 - f) * angle) * a + np.sin(f * angle) * b) / np.sin(angle)


def ease_splices(times, series, splices):
    """Smoothstep keys inside each splice gap (index of the run's first key): linear across a gap => constant
    speed between rest-to-rest runs => jolt at both ends."""
    out_times, out_series = list(times), [list(samples) for samples in series]
    for index in reversed(splices):
        a, b = times[index - 1], times[index]
        count = int(round((b - a) / SPLICE_STEP)) - 1
        for k in range(count, 0, -1):
            f = k / (count + 1)
            f = f * f * (3 - 2 * f)
            out_times.insert(index, a + (b - a) * k / (count + 1))
            for samples, out in zip(series, out_series):
                (ta, ra, sa), (tb, rb, sb) = samples[index - 1], samples[index]
                # part hidden on either side => hidden across (lerped scale = a ghost the binding shows at full)
                scale = sa + (sb - sa) * f if np.any(sa) and np.any(sb) else np.zeros(3)
                out.insert(index, (ta + (tb - ta) * f, slerp(ra, rb, f), scale))
    return np.array(out_times), out_series


TIME_REF = re.compile(r'([A-Za-z_]\w*)(\.end)?([+-][\d.]+)?')
SOUND_REF = re.compile(r'([A-Za-z]+)\.([A-Za-z_]\w*)((?:\.\d+)?)')


def segment_index(spec: dict, action: str, name: str) -> int:
    names = [s.get('name') for s in spec['actions'][action]]
    if names.count(name) != 1:
        raise ValueError(f'{action}: {names.count(name)} segments named {name!r}')
    return names.index(name)


def segment_time(spec: dict, action: str, ref) -> float:
    """Time ref -> source s: number as is; `<name>[.end][+-s]` = start (end) of `action`'s segment `name` + offset."""
    if not isinstance(ref, str):
        return ref
    m = TIME_REF.fullmatch(ref)
    if m is None:
        raise ValueError(f'{action}: bad time ref {ref!r}')
    segment = spec['actions'][action][segment_index(spec, action, m[1])]
    return segment['end' if m[2] else 'start'] + float(m[3] or 0)


def resolved(spec: dict, action: str) -> dict:
    """Copy of `spec`, `action`'s time refs ({@link segment_time}) -> source s: parts (theirs + byAction) keys /
    restAt / hide, reaches keys, commits, bridges."""
    spec = json.loads(json.dumps(spec))
    t = lambda ref: segment_time(spec, action, ref)

    def part(p: dict):
        if isinstance(p.get('keys'), list):
            p['keys'] = [[t(a), *rest] for a, *rest in p['keys']]
        if 'restAt' in p:
            p['restAt'] = [[t(a), t(b)] for a, b in p['restAt']]
        if isinstance(p.get('hide'), list):
            p['hide'] = [[t(a), t(b)] for a, b in p['hide']] if isinstance(p['hide'][0], list) else [t(v) for v in p['hide']]
    for p in spec['source'].get('parts', {}).values():
        if isinstance(p, dict) and action in p.get('actions', [action]):
            part(p)
            part(p.get('byAction', {}).get(action, {}))
    for r in spec.get('reaches', {}).get(action, ()):
        if isinstance(r['keys'], list):
            r['keys'] = [[t(a), w] for a, w in r['keys']]
    if action in spec.get('commits', {}):
        spec['commits'][action] = t(spec['commits'][action])
    for channel, span in spec.get('bridges', {}).get(action, {}).items():
        spec['bridges'][action][channel] = [t(v) for v in span]
    return spec


def sound_key(spec: dict, key: str) -> str:
    """Gun sound key `<action>.<segment name>[.k]` -> `<action>.<index>[.k]`; others as is."""
    m = SOUND_REF.fullmatch(key)
    if m is None or m[1] not in spec['actions']:
        return key
    return f'{m[1]}.{segment_index(spec, m[1], m[2])}{m[3]}'


def window(segments: list) -> dict:
    """Action segments -> source runs [clip, start, end, gap, rate], one speed; a gap or a clip / `rate` change between
    segments starts a new run, its first key {@code blend} s (default {@code SPLICE_GAP}) after the previous run's last
    (smoothstep keys across, {@link ease_splices}). `rate`: run plays that many times faster. Segment `reverse` => its
    own run, played end -> start (rate < 0; MGL unload = load loop backward); forward segments ascend per clip."""
    speeds = {s.get('speed', 1.0) for s in segments}
    forward = [s for s in segments if not s.get('reverse')]
    if len(speeds) != 1 or any(b['clip'] == a['clip'] and b['start'] < a['end'] for a, b in zip(forward, forward[1:])):
        raise ValueError(f'motion window {segments}: needs forward segments ascending per clip, one speed')
    rate = lambda s: -s.get('rate', 1.0) if s.get('reverse') else s.get('rate', 1.0)
    runs = [[segments[0]['clip'], segments[0]['start'], segments[0]['end'], 0.0, rate(segments[0])]]
    starts, out = [0.0], (segments[0]['end'] - segments[0]['start']) / abs(rate(segments[0]))
    for s in segments[1:]:
        last = runs[-1]
        if s['clip'] == last[0] and s['start'] == last[2] and rate(s) == last[4] > 0:
            if 'blend' in s:
                raise ValueError(f'segment {s}: blend only after a gap')
            last[2] = s['end']
        else:
            runs.append([s['clip'], s['start'], s['end'], s.get('blend', SPLICE_GAP), rate(s)])
            out += runs[-1][3]
        starts.append(out)
        out += (s['end'] - s['start']) / abs(rate(s))
    return {'clip': segments[0]['clip'], 'start': segments[0]['start'], 'end': segments[-1]['end'],
            'speed': speeds.pop(), 'runs': runs, 'starts': starts}


def out_time(segment: dict, time: float, clip: str | None = None) -> float:
    """Source clip time inside {@code segment['runs']} (first run of `clip`, default any) -> motion clip time (runs
    concatenated)."""
    offset = 0.0
    for c, start, end, gap, rate in segment['runs']:
        offset += gap
        if (clip is None or c == clip) and start - 1e-4 <= time <= end + 1e-4:
            return offset + ((time - start) if rate > 0 else (end - time)) / abs(rate)
        offset += (end - start) / abs(rate)
    raise ValueError(f'time {time} outside {segment["runs"]}')


def keyed_mag_base(gun: dict) -> np.ndarray | None:
    """Reference gun's `mineassaultMagBase` turned into its root axes (metres)."""
    body = Gltf(ROOT / gun['model'])
    world = body.world()
    role = {(n.get('extras') or {}).get('mineassaultRole'): i for i, n in enumerate(body.nodes)}
    base = body.nodes[role['mag_socket']]['extras'].get('mineassaultMagBase') if 'mag_socket' in role else None
    if base is None:
        return None
    turn = (np.linalg.inv(world[role['root']]) @ world[role['mag_socket']])[:3, :3]
    return turn / np.linalg.norm(turn, axis=0) @ np.asarray(base, float)


class Source:
    """Authoritative gun + hands animation of one spec action, sampled at its own key times inside the window.

    Reference pose = {@code source.reference} ({clip, time}; default window start): contacts + pivot measured there,
    weapon motion relative to it => a window starting mid-action (gun turned, hands off the grips) still starts from
    idle contacts and keeps its start offset.
    """

    def __init__(self, spec: dict, action: str):
        spec = self.spec = resolved(spec, action)
        self.action = action
        source = spec['source']
        self.gltf = Gltf(ROOT / source['model'])
        self.definition = load_def(ROOT / source['def'])
        self.metres = metres_per_unit(self.definition)
        self.elbows = source.get('elbows', {})
        self.segment = window(spec['actions'][action])
        # tail: keys past the action end, played under the end-of-action fade
        self.tail = spec.get('tails', {}).get(action, 0.0)
        self.segment['runs'][-1][2] += self.tail
        self.canonical = canonical_matrix(source['forward'], source['up'])
        self.animation = self.segment['clip']
        runs, clips = [], []
        for clip, start, end, _, rate in self.segment['runs']:
            times = np.array([start]) if start == end else self.gltf.key_times(clip, start, end)
            if abs(rate) < 1:  # slowed run: keys every KEY_STEP of output time (source keys too sparse for synthesized keys)
                times = np.unique(np.r_[times, np.arange(start, end, KEY_STEP * abs(rate))])
            for part in source.get('parts', {}).values():  # reprofiled swing: keys every EASE_STEP (sparse source)
                for c, a, b, _ in (part.get('ease', ()) if isinstance(part, dict) else ()):
                    if c == clip and a < end and b > start:
                        dense = np.arange(max(a, start), min(b, end), EASE_STEP)
                        times = np.unique(np.r_[times, dense[np.abs(dense[:, None] - times).min(1) > EASE_STEP / 4]])
            if abs(times[0] - start) > 1e-4 or abs(times[-1] - end) > 1e-4:
                raise ValueError(f'action window {clip} {start}..{end} is not keyed at both ends')
            runs.append(times if rate > 0 else times[::-1])
            clips += [clip] * len(times)
        self.times = np.concatenate(runs)
        self.clips = clips
        self.splices = np.cumsum([len(r) for r in runs])[:-1]
        out, offset = [], 0.0
        for (_, start, end, gap, rate), times in zip(self.segment['runs'], runs):
            offset += gap
            out += [offset + ((t - start) if rate > 0 else (end - t)) / abs(rate) for t in times]
            offset += (end - start) / abs(rate)
        self.out_times = np.array(out)
        if len(self.times) == 1:  # static pose (idleEmpty): held SPLICE_GAP, motion defs need end > start
            self.times = np.repeat(self.times, 2)
            self.clips = self.clips * 2
            self.out_times = np.array([0.0, SPLICE_GAP])
        self.first = self.pose(self.times[0], self.clips[0])
        reference = source.get('reference')
        self.reference = self.first if reference is None else Pose(self.gltf, self.canonical, reference['clip'],
                                                                   reference['time'])
        self.carry = self.first.node(source['weapon']) @ np.linalg.inv(self.reference.node(source['weapon']))

    def pose(self, time, clip: str | None = None) -> Pose:
        return Pose(self.gltf, self.canonical, clip or self.animation, time)

    def pivot(self):
        """Reference pivot frame: {@code grip_right} point, canonical axes."""
        return translation(*self.reference_contact(PIVOT)[:3, 3])

    def frames(self):
        """Per key: (time, F(t) pivot frame, hand frames, elbow pole directions, posed scene); source units."""
        source = self.spec['source']
        gun_inverse = np.linalg.inv(self.reference.node(source['weapon']))
        pivot = self.pivot()
        for k, (time, clip) in enumerate(zip(self.times, self.clips)):
            pose = self.first if k == 0 else self.pose(time, clip)
            delta = pose.node(source['weapon']) @ gun_inverse
            hands = {channel: pose.hand(arm) for channel, arm in source['hands'].items()}
            poles = {f'pole_{channel.split("_", 1)[1]}': pose.point(node) - hands[channel][:3, 3]
                     for channel, node in self.elbows.items()}
            yield time, delta @ pivot, hands, poles, pose

    def part(self, channel: str) -> dict:
        """Spec part: node name, or {node, origin (contact role, rotation centre; default node origin), reference
        ({clip, time} coincident with the seated rest; default source reference), seat (node whose reference pose is
        the rest: speedloader round -> its chamber), negate (canonical axes whose
        translation flips: donor clip travels the opposite way), restAt ([[a, b]] source s: held at rest), actions,
        byAction: action -> keys replaced for that action}."""
        part = self.spec['source']['parts'][channel]
        part = {'node': part} if isinstance(part, str) else part
        return {**part, **part.get('byAction', {}).get(self.action, {})}

    def parts_only(self) -> list[str] | None:
        """spec `partsOnly`: action -> part channels; listed action => no weapon keys (gun left to the base) or hands."""
        return self.spec.get('partsOnly', {}).get(self.action)

    def hands(self) -> dict:
        return {} if self.parts_only() is not None else self.spec['source']['hands']

    def poles(self) -> list[str]:
        """Elbow pole direction channels (spec `elbows`: hand channel -> donor elbow node); same gating as hands()."""
        return [] if self.parts_only() is not None \
            else [f'pole_{channel.split("_", 1)[1]}' for channel in self.elbows]

    def parts(self) -> list[str]:
        only = self.parts_only()
        return [c for c in self.spec['source'].get('parts', {})
                if self.action in self.part(c).get('actions', [self.action]) and (only is None or c in only)]

    def part_rest(self, channel: str) -> np.ndarray:
        """Part frame (`seat` node's, else its own) at its reference, carried into the source reference weapon frame;
        `carrier` => carrier at its rest."""
        part = self.part(channel)
        node = part.get('seat', part['node'])
        centre = self.mesh_centre(node) if 'seat' in part else np.eye(4)
        if 'reference' not in part:
            return self.reference.node(node) @ centre
        pose = Pose(self.gltf, self.canonical, part['reference']['clip'], part['reference']['time'])
        rest = self.undriven(pose, {'node': node})
        if 'carrier' in part:
            carrier = self.part(part['carrier'])
            rest = self.part_rest(part['carrier']) @ np.linalg.inv(self.undriven(pose, carrier)) @ rest
        return rest @ centre

    def mesh_centre(self, node: str) -> np.ndarray:
        """Translation to the node's mesh bounds centre: `seat` part vs its seat compared centre to centre (TACZ
        speedloader rounds pivot off their axis)."""
        lo, hi = np.asarray(self.gltf.mesh_bounds(self.gltf.nodes[self.gltf.slot(node)]['mesh']))
        return translation(*(lo + hi) / 2)

    def part_origin(self, channel: str) -> np.ndarray:
        """Rotation centre of {@link #part_offset}: `origin` contact, else the part's rest origin."""
        part = self.part(channel)
        return self.reference_contact(part['origin'])[:3, 3] if 'origin' in part else self.part_rest(channel)[:3, 3]

    def part_offset(self, pose: Pose, channel: str, delta, previous) -> np.ndarray:
        """Part vs its rest, gun motion {@code delta} removed -> (rigid offset: rotation about the origin, translation =
        origin displacement, source units, canonical axes; posed scale). Scale 0 => {@code previous} offset kept."""
        part = self.part(channel)
        if 'hold' in part:  # pinned at another clip's pose (drawEmpty: bolt locked back throughout)
            weapon = self.spec['source']['weapon']
            pose = Pose(self.gltf, self.canonical, part['hold']['clip'], part['hold']['time'])
            delta = pose.node(weapon) @ np.linalg.inv(self.reference.node(weapon))
        if any(a <= pose.time <= b for a, b in part.get('restAt', ())):  # [[a, b]] source s: seated (donor carries it)
            return np.eye(4), np.ones(3)
        if 'pull' in part:  # synthesized: translation keys `[[t, f]]` (source s) x `pull` (m, weapon axes)
            keys = np.asarray(by_clip(part['keys'], pose), float)
            offset = np.eye(4)
            offset[:3, 3] = np.interp(pose.time, keys[:, 0], keys[:, 1]) * np.asarray(part['pull']) / self.metres
            return offset, np.ones(3)
        now = np.linalg.inv(delta) @ pose.node(part['node'])
        if 'seat' in part:  # scale relative to the node's at `reference` (TACZ speedloader rounds: x10)
            ref = Pose(self.gltf, self.canonical, part['reference']['clip'], part['reference']['time'])
            now = now @ self.mesh_centre(part['node']) @ np.diag(
                [*1 / np.linalg.norm(ref.node(part['node'])[:3, :3], axis=0), 1])
        if 'carrier' in part:  # target node nested under that channel's part: its swing not stacked twice
            carrier = np.linalg.inv(delta) @ pose.node(self.part(part['carrier'])['node'])
            now = self.part_rest(part['carrier']) @ np.linalg.inv(carrier) @ now
        rest = self.part_rest(channel)
        if 'turn' in part:  # source part's swing angle x `gain` about weapon axis `turn` (target hinge = rest origin)
            angle = self.swing(now, rest)
            for clip, a, b, shape in part.get('ease', ()):  # run [a, b] source s reprofiled: EASES[shape](u)
                if a <= pose.time <= b:
                    ends = [self.swing(self.undriven(Pose(self.gltf, self.canonical, clip, t), part), rest)
                            for t in (a, b)]
                    angle = ends[0] + (ends[1] - ends[0]) * EASES[shape]((pose.time - a) / (b - a))
            angle *= part.get('gain', 1.0)
            axis = np.asarray(part['turn'], float) / np.linalg.norm(part['turn'])
            k = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
            offset = np.eye(4)
            offset[:3, :3] = np.eye(3) + np.sin(angle) * k + (1 - np.cos(angle)) * k @ k
            return offset, np.ones(3)
        scale = np.linalg.norm(now[:3, :3], axis=0)
        if scale.min() < 1e-6:
            return (np.eye(4) if previous is None else previous), np.zeros(3)
        rest_rotation = rest[:3, :3] / np.linalg.norm(rest[:3, :3], axis=0)
        rotation = (now[:3, :3] / scale) @ rest_rotation.T
        origin = self.part_origin(channel)
        offset = np.eye(4)
        offset[:3, :3] = rotation
        offset[:3, 3] = now[:3, 3] + rotation @ (origin - rest[:3, 3]) - origin
        for axis in part.get('negate', ()):
            offset[:3, 3]['xyz'.index(axis)] *= -1
        return offset, scale

    @staticmethod
    def swing(now, rest) -> float:
        rotation = (now[:3, :3] / np.linalg.norm(now[:3, :3], axis=0)) @ \
            (rest[:3, :3] / np.linalg.norm(rest[:3, :3], axis=0)).T
        return float(np.arccos(np.clip((np.trace(rotation) - 1) / 2, -1, 1)))

    def undriven(self, pose, part) -> np.ndarray:
        """Part node at `pose`, gun motion removed (weapon frame)."""
        weapon = self.spec['source']['weapon']
        delta = pose.node(weapon) @ np.linalg.inv(self.reference.node(weapon))
        return np.linalg.inv(delta) @ pose.node(part['node'])

    def reference_contact(self, role):
        """Contact frame at the reference pose: hand frame for a hand contact (grip roles carry hand orientation)."""
        spec = self.spec['source']['contacts'][role]
        if 'hand' in spec:
            return self.reference.hand(self.spec['source']['hands'][spec['hand']])
        if spec.get('oriented'):  # node frame = hand frame (helper node of a held pose)
            frame = self.reference.node(spec['node']).copy()
            frame[:3, :3] /= np.linalg.norm(frame[:3, :3], axis=0)
            return frame
        return translation(*self.reference.feature(spec, self.metres))

    def contact(self, role):
        """{@link #reference_contact} carried by the weapon to the window start."""
        return self.carry @ self.reference_contact(role)

    def contact_point(self, role):
        return self.contact(role)[:3, 3]


BELT_REST_M = 0.005
BELT_STILL_MPS = 0.05
BELT_OUT_M = 0.05


def belt_held(source: Source) -> list[float] | None:
    """Spec `source.belt {lead, actions, lift}`: `actions` [grab, lay] motion s = lead link's last run moving (body
    frame) ending at its reference pose (tray); walk back stops at a splice or a still key. `lift` (belt leaves with
    the box: unload) [off, out] = lead's first key off the tray, first key the magazine part is {@link BELT_OUT_M} out."""
    belt = source.spec['source'].get('belt')
    if belt is None or source.action not in belt['actions'] + belt.get('lift', []):
        return None
    weapon, lead = source.spec['source']['weapon'], belt['lead']

    def local(pose, node=lead):
        return (np.linalg.inv(pose.node(weapon)) @ pose.node(node))[:3, 3] * source.metres

    rest = local(source.reference)
    at = [local(source.pose(t, c)) for t, c in zip(source.times, source.clips)]
    seated = [float(np.linalg.norm(p - rest)) < BELT_REST_M for p in at]
    base = source.out_times[0]
    if source.action in belt.get('lift', []):
        box = source.spec['source']['parts']['magazine']['node']
        seat = local(source.reference, box)
        off = next(i for i, s in enumerate(seated) if not s) - 1
        out = next(i for i in range(off, len(at))
                   if np.linalg.norm(local(source.pose(source.times[i], source.clips[i]), box) - seat) >= BELT_OUT_M)
        return [round(float(source.out_times[off] - base), 6), round(float(source.out_times[out] - base), 6)]
    lay = len(at) - 1
    while lay > 0 and seated[lay - 1]:
        lay -= 1
    if not seated[lay] or lay == 0:
        raise ValueError(f'{source.action}: belt lead {lead} never comes to rest in the tray')
    splices = set(int(i) for i in source.splices)
    grab = lay
    while grab > 0 and grab not in splices:
        dt = source.out_times[grab] - source.out_times[grab - 1]
        if dt > 0 and np.linalg.norm(at[grab] - at[grab - 1]) / dt < BELT_STILL_MPS:
            break
        grab -= 1
    return [round(float(source.out_times[grab] - base), 6), round(float(source.out_times[lay] - base), 6)]


def by_clip(value, pose):
    """Spec keys / hide: list, or {clip: list} (composed action: source times repeat across clips) => `pose`'s clip's;
    clip absent => []."""
    return value.get(pose.clip, []) if isinstance(value, dict) else value


def reach(hand, spec: dict, contact, pose):
    """Spec `reaches.<action>[]` {hand, contact, at (m, weapon axes, from contact), point (hand +Y onto this weapon
    axis), keys [[t, w]] (source s; {clip: ..} => per clip), carry [part channels], ride (part channel | [inner .. outer])}: hand (pivot frame, m) moved w of the
    way to `contact + at`, +Y turned w toward `point` -> (hand, shift m). `ride`: `contact` = the posed one (rides that
    part like the binding's grab rider); hand contact (`oriented`) => hand turned w onto its frame."""
    keys = np.asarray(by_clip(spec['keys'], pose), float)
    w = float(np.interp(pose.time, keys[:, 0], keys[:, 1], left=0.0, right=0.0)) if len(keys) else 0.0
    out = hand.copy()
    shift = w * (contact[:3, 3] + np.asarray(spec['at'], float) - hand[:3, 3])
    out[:3, 3] += shift
    if 'ride' in spec and spec.get('oriented') and w > 0:
        out[:3, :3] = quaternion_matrix(slerp(quaternion_from_rotation(hand[:3, :3]),
                                              quaternion_from_rotation(contact[:3, :3]), w))
    if 'point' in spec and w > 0:
        y = hand[:3, 1] / np.linalg.norm(hand[:3, 1])
        goal = np.asarray(spec['point'], float) / np.linalg.norm(spec['point'])
        axis = np.cross(y, goal)
        angle = np.arctan2(np.linalg.norm(axis), np.dot(y, goal)) * w
        if np.linalg.norm(axis) > 1e-9:
            k = axis / np.linalg.norm(axis)
            k = np.array([[0, -k[2], k[1]], [k[2], 0, -k[0]], [-k[1], k[0], 0]])
            out[:3, :3] = (np.eye(3) + np.sin(angle) * k + (1 - np.cos(angle)) * k @ k) @ hand[:3, :3]
    return out, shift


def ridden(source, contact, channel: str, offset) -> np.ndarray:
    """Contact (pivot frame, m) carried by part `channel` at `offset` ({@link Source#part_offset}): O + d + R (K - O)."""
    origin = (source.part_origin(channel) - source.pivot()[:3, 3]) * source.metres
    out = contact.copy()
    out[:3, :3] = offset[:3, :3] @ contact[:3, :3]
    out[:3, 3] = origin + offset[:3, 3] * source.metres + offset[:3, :3] @ (contact[:3, 3] - origin)
    return out


def extract(spec: dict, action: str) -> tuple[bytes, dict]:
    """Motion GLB + motion def for {@code action} of {@code spec}; translations in metres, pivot-relative."""
    source = Source(spec, action)
    spec = source.spec
    metres = source.metres
    frames = list(source.frames())
    pivot_inverse = np.linalg.inv(source.pivot())
    contacts = {}
    turns = {}
    for role in spec['source']['contacts']:
        frame = pivot_inverse @ source.reference_contact(role)
        frame[:3, 3] *= metres
        if role in spec.get('contactRotations', {}):  # contact turned to the family's; its hand turns with it
            target = np.asarray(spec['contactRotations'][role], float)
            turns[spec['source']['contacts'][role]['hand']] = frame[:3, :3].T @ target
            frame[:3, :3] = target
        contacts[role] = frame
    if np.linalg.norm(contacts[PIVOT][:3, 3]) > 1e-6:
        raise ValueError(f'{PIVOT} contact must be the pivot')
    parts = source.parts()
    reaches = spec.get('reaches', {}).get(action, [])
    weapon, hands = [], {channel: [] for channel in [*source.hands(), *source.poles(), *parts]}
    offsets = {channel: None for channel in parts}
    pivot = source.pivot()
    for _, frame, hand_frames, pole_dirs, pose in frames:
        w = pivot_inverse @ frame
        w[:3, 3] *= metres
        weapon.append(decompose(w))
        frame_inverse = np.linalg.inv(frame)
        carried, posed = {}, {}
        for channel in parts:
            offsets[channel], posed[channel] = source.part_offset(pose, channel, frame @ pivot_inverse, offsets[channel])
        for channel, hand in hand_frames.items():
            if channel not in hands:
                continue
            h = frame_inverse @ hand
            h[:3, 3] *= metres
            if channel in turns:
                h[:3, :3] = h[:3, :3] @ turns[channel]
            for r in reaches:
                if r['hand'] == channel:
                    contact = contacts[r['contact']]
                    for ride in ([r['ride']] if isinstance(r.get('ride'), str) else r.get('ride', ())):
                        contact = ridden(source, contact, ride, offsets[ride])
                    h, shift = reach(h, {**r, 'oriented': 'hand' in spec['source']['contacts'][r['contact']]}, contact,
                                     pose)
                    for part in r.get('carry', ()):
                        carried[part] = carried.get(part, 0) + shift
            hands[channel].append(decompose(h))
        for channel, direction in pole_dirs.items():
            if channel not in hands:
                continue
            d = frame_inverse[:3, :3] @ direction
            hands[channel].append((d * metres, np.array([0.0, 0.0, 0.0, 1.0]), np.ones(3)))
        for channel in parts:
            scale = posed[channel]
            hide = by_clip(source.part(channel).get('hide'), pose)  # [a, b] | [[a, b], ..] source s: scale 0 (part stowed)
            if hide and any(a <= pose.time <= b for a, b in (hide if isinstance(hide[0], list) else [hide])):
                scale = np.zeros(3)
            t, r, _ = decompose(offsets[channel])
            hands[channel].append((t * metres + carried.get(channel, 0), r, scale))
    for channel in parts:  # hidden key before a shown one: at its pose (scale-in in place, not a streak from the last)
        keys = hands[channel]
        for i in range(len(keys) - 2, -1, -1):
            if not np.any(keys[i][2]) and np.any(keys[i + 1][2]):
                keys[i] = (keys[i + 1][0], keys[i + 1][1], keys[i][2])

    channels = ['weapon', *source.hands(), *source.poles(), *parts]
    doc = {'asset': {'version': '2.0', 'generator': 'MineAssault tools/ma.py motion extract'}, 'scene': 0,
           'nodes': [{'name': 'motion_weapon', 'extras': {'mineassaultMotionChannel': 'weapon'}, 'children': []}]}
    for channel in channels[1:]:
        doc['nodes'][0]['children'].append(len(doc['nodes']))
        extras = {'mineassaultMotionChannel': channel}
        if channel in parts and ('pull' not in source.part(channel)
                                 or GRABS.get(channel, f'{channel}_grab') in contacts):  # grab contact => origin
            origin = (pivot_inverse @ np.r_[source.part_origin(channel), 1])[:3] * metres
            extras['mineassaultMotionOrigin'] = [float(v) for v in origin]
        mag = spec['source']['contacts'].get('mag_socket', {})
        if channel in ('magazine', 'magazine_drop') and 'meshes' in mag:
            gun = source.reference.node(spec['source']['weapon'])  # insert axis: weapon frame
            points = source.reference.mesh_points(mag['meshes'])
            seated = (np.c_[points, np.ones(len(points))] @ np.linalg.inv(gun).T)[:, :3]
            base = (gun @ np.r_[mag_base(seated, mag.get('insert', '+Y')), 1])[:3]
            extras['mineassaultMotionMagBase'] = [float(v) for v in
                                                  pivot_inverse[:3, :3] @ (base - source.part_origin(channel)) * metres]
        elif channel == 'magazine' and 'keyed' in spec and (seat := keyed_mag_base(spec['keyed']['gun'])) is not None:
            turn = pivot_inverse[:3, :3] / np.linalg.norm(pivot_inverse[:3, :3], axis=0)
            extras['mineassaultMotionMagBase'] = [round(float(v), 5) for v in turn @ seat]
        doc['nodes'].append({'name': f'motion_{channel}', 'extras': extras})
    for role, frame in contacts.items():
        doc['nodes'][0]['children'].append(len(doc['nodes']))
        node = {'name': f'contact_{role}', 'extras': {'mineassaultMotionContact': role}}
        t, r, _ = decompose(frame)
        if np.linalg.norm(t) > 0:
            node['translation'] = [float(v) for v in t]
        if abs(r[3]) < 1 - 1e-12:
            node['rotation'] = [float(v) for v in r]
        doc['nodes'].append(node)
    doc['scenes'] = [{'nodes': [0, len(doc['nodes'])]}]
    doc['nodes'].append({'name': 'motion_asset_marker', 'mesh': 0, 'scale': [0, 0, 0]})
    doc['extras'] = {
        'mineassaultMotionNormalization': {
            'canonicalFrame': CANONICAL_FRAME, 'sourceForwardAxis': spec['source']['forward'],
            'sourceUpAxis': spec['source']['up'],
            'sourceToCanonicalMatrix': source.canonical[:3, :3].reshape(-1).tolist()},
        'mineassaultMotionSource': {
            'model': spec['source']['model'], 'def': spec['source']['def'], 'action': action,
            'animation': source.animation, 'start': source.segment['start'], 'end': source.segment['end'],
            'sourceMetresPerUnit': metres, 'keys': len(frames)},
    }
    writer = Writer(doc)
    times, series = ease_splices(source.out_times - source.out_times[0],
                                 [weapon, *[hands[c] for c in channels[1:]]], source.splices)
    weapon, hands = series[0], dict(zip(channels[1:], series[1:]))
    time_accessor = writer.accessor(times[:, None], 'SCALAR', [0], [float(times[-1])])
    bridges = {channel: [out_time(source.segment, t) - source.out_times[0] for t in span]
               for channel, span in spec.get('bridges', {}).get(action, {}).items()}
    if set(bridges) - set(channels):
        raise ValueError(f'{action}: bridges {set(bridges) - set(channels)} not channels')
    samplers, animation_channels = [], []
    for slot, (channel, samples) in enumerate(zip(channels, [weapon, *[hands[c] for c in channels[1:]]])):
        if slot == 0 and source.parts_only() is not None or channel in spec.get('absent', {}).get(action, ()):
            continue
        channel_times = time_accessor
        if channel in bridges:
            # keys strictly inside the bridge dropped => interpolated across it
            a, b = bridges[channel]
            keep = [i for i, t in enumerate(times) if not a + 1e-4 < t < b - 1e-4]
            samples = [samples[i] for i in keep]
            channel_times = writer.accessor(times[keep][:, None], 'SCALAR', [0], [float(times[-1])])
        for path, column, kind in (('translation', 0, 'VEC3'), ('rotation', 1, 'VEC4'), ('scale', 2, 'VEC3')):
            output = writer.accessor([s[column] for s in samples], kind)
            animation_channels.append({'sampler': len(samplers), 'target': {'node': slot, 'path': path}})
            samplers.append({'input': channel_times, 'output': output, 'interpolation': 'LINEAR'})
    positions = writer.accessor([[-0.001, 0, 0], [0.001, 0, 0], [0, 0.001, 0]], 'VEC3',
                                [-0.001, 0, 0], [0.001, 0.001, 0])
    normals = writer.accessor([[0, 0, 1]] * 3, 'VEC3')
    doc['meshes'] = [{'name': 'motion_asset_marker', 'primitives': [
        {'attributes': {'POSITION': positions, 'NORMAL': normals}}]}]
    doc['animations'] = [{'name': action, 'samplers': samplers, 'channels': animation_channels}]
    motion = spec['motion']
    namespace, family = motion['family'].split(':')
    definition = {'family': motion['family'], 'action': action,
                  'model': f'{namespace}:models/motions/{family}/{stem(action)}.glb', 'clip': action,
                  'start': 0.0, 'end': round(float(times[-1]) - source.tail, 6),
                  'speed': source.segment.get('speed', 1.0)}
    if source.tail:
        definition['tail'] = source.tail
    if motion.get('framed'):
        definition['framed'] = True
    segments = spec['actions'][action]
    first = out_time(source.segment, segments[0]['start'], segments[0]['clip'])
    if action in spec.get('commits', {}):
        definition['commit'] = round(out_time(source.segment, spec['commits'][action]) - first, 6)
    if len(segments) > 1:
        definition['cuts'] = [round(t, 6) for t in source.segment['starts'][1:]]
    if action in spec.get('levers', {}):
        definition['lever'] = [round(out_time(source.segment, t) - first, 6) for t in spec['levers'][action]]
    if action in spec.get('stocks', {}):
        definition['stock'] = [round(out_time(source.segment, t) - first, 6) for t in spec['stocks'][action]]
    held = [round(out_time(source.segment, t) - first, 6) for t in spec['belts'][action]] if action in spec.get('belts', {}) \
        else belt_held(source)
    if held is not None:
        definition['belt'] = {'held': held}
    return writer.encode(), definition


def stem(action: str) -> str:
    """Action key -> resource path segment (lower case only): {@code loadStart -> load_start}."""
    return re.sub('([A-Z])', r'_\1', action).lower()


def motion_paths(spec: dict, action: str) -> tuple[Path, Path]:
    motion = spec['motion']
    namespace, family = motion['family'].split(':')
    pack = ROOT / motion['pack']
    return (pack / f'assets/{namespace}/models/motions/{family}/{stem(action)}.glb',
            pack / f'mineassault/{namespace}/motions/{family}/{stem(action)}.json')


def foley_event(spec: dict, event: str) -> str:
    """Source sound event -> the family pack's copy."""
    return f"{spec['motion']['family'].split(':')[0]}:{event.split(':', 1)[1]}"


def cut_sound(spec: dict, name: str) -> tuple[dict, str, str]:
    """foley `cuts` entry -> (gun sound with the family event, source rel path, family rel path)."""
    cut = spec['foley']['cuts'][name]
    sound = dict(json.loads((ROOT / spec['source']['def']).read_text())['sounds'][cut['sound']])
    rel = sound['event'].split(':', 1)[1]
    sound['event'] = f"{spec['motion']['family'].split(':')[0]}:{rel}.{stem(name)}"
    return sound, rel, f'{rel}.{stem(name)}'


def write_foley(spec: dict) -> list[Path]:
    """spec `foley`: pack.mcmeta, CREDITS.md, source sound events (`prefix`: str | list) + files copied into the
    family namespace; `cuts` {name: {sound: source def key, start, end}} => `[start, end]` s of that sound's file
    (20 ms fade out), gun sound key `name` (single-file sources: no per-segment sounds)."""
    foley = spec['foley']
    namespace = spec['motion']['family'].split(':')[0]
    pack = ROOT / spec['motion']['pack']
    source = ROOT / foley['pack']
    source_ns = foley['namespace']
    events = json.loads((source / 'assets' / source_ns / 'sounds.json').read_text())
    prefixes = tuple(foley['prefix']) if isinstance(foley['prefix'], list) else (foley['prefix'],)
    picked = {k: v for k, v in events.items() if k.startswith(prefixes) or k in foley.get('events', [])}
    out = {}
    paths = []
    for key, entry in sorted(picked.items()):
        sounds = []
        for sound in entry['sounds']:
            sound = dict(sound) if isinstance(sound, dict) else {'name': sound}
            rel = sound['name'].split(':', 1)[1]
            src = source / 'assets' / source_ns / 'sounds' / f'{rel}.ogg'
            dst = pack / 'assets' / namespace / 'sounds' / f'{rel}.ogg'
            dst.parent.mkdir(parents=True, exist_ok=True)
            dst.write_bytes(src.read_bytes())
            paths.append(dst)
            sound['name'] = f'{namespace}:{rel}'
            sounds.append(sound)
        out[key] = {**entry, 'sounds': sounds}
    for name, cut in foley.get('cuts', {}).items():
        _, rel, cut_rel = cut_sound(spec, name)
        dst = pack / 'assets' / namespace / 'sounds' / f'{cut_rel}.ogg'
        length = cut['end'] - cut['start']
        subprocess.run(['ffmpeg', '-v', 'error', '-y', '-ss', str(cut['start']), '-t', str(length),
                        '-i', str(source / 'assets' / source_ns / 'sounds' / f'{rel}.ogg'),
                        '-af', f'afade=t=out:st={max(0.0, length - 0.02):.3f}:d=0.02', '-map_metadata', '-1',
                        '-fflags', '+bitexact', '-flags:a', '+bitexact', '-c:a', 'libvorbis', '-q:a', '6', str(dst)],
                       check=True)
        paths.append(dst)
        out[cut_rel] = {'sounds': [{'name': f'{namespace}:{cut_rel}'}]}
    (pack / 'assets' / namespace / 'sounds.json').write_text(json.dumps(out, indent=1) + '\n')
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'pack_format': 34, 'description': foley['description']},
                                                  'mineassault': {'id': pack.name}}, indent=2) + '\n')
    (pack / 'CREDITS.md').write_text(foley['credits'] + '\n')
    return paths + [pack / 'assets' / namespace / 'sounds.json', pack / 'pack.mcmeta', pack / 'CREDITS.md']


def write(spec: dict) -> list[Path]:
    """Every spec action -> its motion GLB + def; spec `reversed` {action: source action} => def playing the
    source's clip backward (no GLB); spec `foley` => pack files + sounds."""
    paths = write_foley(spec) if 'foley' in spec else []
    definitions = {}
    for action in spec['actions']:
        glb, definitions[action] = extract(spec, action)
        glb_path, def_path = motion_paths(spec, action)
        glb_path.parent.mkdir(parents=True, exist_ok=True)
        def_path.parent.mkdir(parents=True, exist_ok=True)
        glb_path.write_bytes(glb)
        def_path.write_text(json.dumps(definitions[action], indent=2) + '\n')
        paths += [glb_path, def_path]
    for action, (source, at) in spec.get('splits', {}).items():
        whole = definitions[source]
        glb_path, def_path = motion_paths(spec, action)
        glb_path.unlink(missing_ok=True)
        cuts = whole.get('cuts', [])
        definition = {**whole, 'action': action, 'start': at, 'cuts': [t for t in cuts if t > at]}
        if 'commit' in whole:
            definition['commit'] = round(whole.pop('commit') - at, 6)
        for key in ('belt', 'lever'):
            definition.pop(key, None)
        whole.update(end=at, cuts=[t for t in cuts if t < at])
        whole.pop('tail', None)
        for path, value in ((motion_paths(spec, source)[1], whole), (def_path, definition)):
            path.write_text(json.dumps(value, indent=2) + '\n')
        paths.append(def_path)
    for action, source in spec.get('reversed', {}).items():
        glb_path, def_path = motion_paths(spec, action)
        glb_path.unlink(missing_ok=True)
        definition = {k: v for k, v in definitions[source].items() if k not in ('tail', 'commit')}
        definition.update(action=action, reverse=True)
        def_path.write_text(json.dumps(definition, indent=2) + '\n')
        paths.append(def_path)
    return paths


def load_spec(path) -> dict:
    return json.loads(Path(path).read_text())
