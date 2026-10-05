"""Per-action clips: every gun segment window -> its own glTF animation named by the action; source animations dropped.

Exact under GemRender sampling: in-window keys kept, boundary keys sampled as GemRender does (clamp, binary-search
STEP, slerp with its epsilon), channel set = source clip's (driven-node masks unchanged).
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from malib.canonical import write_bytes, write_json
from malib.glbedit import Glb
from malib.gltf import Gltf

GAP = 0.05
STAR = '*'
KINDS = {'translation': 'VEC3', 'rotation': 'VEC4', 'scale': 'VEC3'}


def clip_map(g: Gltf):
    """GemRender `GltfImporter`: name -> glTF index; empty skipped, unnamed `animation<n>`, duplicate => last value."""
    out = {}
    for index, a in enumerate(g.doc.get('animations', [])):
        if not any(c.get('target', {}).get('node') is not None for c in a.get('channels', [])):
            continue
        name = a.get('name') or f'animation{len(out)}'
        out[name] = index
    return out


def tracks(g: Gltf, clips, name):
    """(node, path) -> (times f32, values f32, interpolation); `*` = every clip, later drivers win."""
    if name != STAR:
        found = g.animation(clips[name])
    else:
        found = {}
        for index in clips.values():
            for key, track in g.animation(index).items():
                found.pop(key, None)
                found[key] = track
    out = {}
    for key, (times, values, interpolation) in found.items():
        if interpolation not in ('LINEAR', 'STEP'):
            raise ValueError(f'{g.path}: {interpolation} unsupported')
        values = values.astype(np.float32)
        if key[1] == 'rotation':
            values = values / np.linalg.norm(values.astype(np.float64), axis=1, keepdims=True).astype(np.float32)
        out[key] = (times.astype(np.float32), values, interpolation)
    return out


def compute_index(t, times):
    """`InterpolatedChannel.computeIndex`: exact hit => that key, else insertion point - 1, >= 0."""
    hit = np.flatnonzero(times == t)
    if len(hit):
        return int(hit[0])
    return max(0, int(np.searchsorted(times, t, side='left')) - 1)


def sample(times, values, interpolation, t):
    """GemRender channel at `t` (float32 maths where it matters)."""
    if interpolation == 'STEP':
        return values[compute_index(t, times)]
    if t <= times[0]:
        return values[0]
    if t >= times[-1]:
        return values[-1]
    lo = compute_index(t, times)
    delta = np.float32(times[lo + 1] - times[lo])
    alpha = np.float32(np.float32(t - times[lo]) / delta) if delta > 0 else np.float32(0)
    a, b = values[lo].astype(np.float64), values[lo + 1].astype(np.float64)
    if len(a) != 4:
        return (a + float(alpha) * (b - a)).astype(np.float32)
    dot = float(np.dot(a, b))
    if dot < 0:
        b, dot = -b, -dot
    if 1.0 - dot > 1e-6:
        omega = np.arccos(dot)
        s0, s1 = np.sin((1 - alpha) * omega) / np.sin(omega), np.sin(alpha * omega) / np.sin(omega)
    else:
        s0, s1 = 1 - alpha, alpha
    return (s0 * a + s1 * b).astype(np.float32)


def window(track, s, e, start, end):
    """Keys of source [s, e] placed on [start, end] (decimals; def bounds == key times as float32)."""
    times, values, interpolation = track
    first, last = np.float32(start), np.float32(end)
    inner = (times > s) & (times < e)
    shifted = (start + (times[inner].astype(np.float64) - float(s))).astype(np.float32)
    keep = (shifted > first) & (shifted < last)
    ts = [first] + list(shifted[keep])
    vs = [sample(times, values, interpolation, s)] + list(values[inner][keep])
    if e > s:
        ts.append(last)
        vs.append(sample(times, values, interpolation, e))
    return ts, vs


class Bake:
    """One action clip under construction."""

    def __init__(self, source_tracks):
        self.keys = {key: ([], []) for key in source_tracks}
        self.interp = {key: track[2] for key, track in source_tracks.items()}
        self.offset = 0.0
        self.last = None

    def add(self, source_tracks, clip, s, e):
        if source_tracks.keys() != self.keys.keys():
            raise ValueError(f'segment of {clip} drives other channels than the action clip')
        contiguous = self.last == (clip, s)
        start = self.offset if contiguous or self.last is None else round(self.offset + GAP, 6)
        end = round(start + float(e - s), 6)
        for key, track in source_tracks.items():
            ts, vs = window(track, s, e, start, end)
            times, values = self.keys[key]
            if contiguous:
                ts, vs = ts[1:], vs[1:]
            times.extend(ts)
            values.extend(vs)
        self.offset = end
        self.last = (clip, e)
        return start, end

    def write(self, glb: Glb, name, inputs):
        samplers, channels = [], []
        for (node, path), (times, values) in self.keys.items():
            values = np.asarray(values, dtype=np.float32)
            times = np.asarray(times, dtype=np.float32)
            if np.all(values == values[0]):
                times, values = times[:1], values[:1]
            raw = times.tobytes()
            if raw not in inputs:
                inputs[raw] = glb.accessor(times.reshape(-1, 1), 'SCALAR', times[:1], times[-1:])
            samplers.append({'input': inputs[raw], 'output': glb.accessor(values, KINDS[path]),
                             'interpolation': self.interp[(node, path)]})
            channels.append({'sampler': len(samplers) - 1, 'target': {'node': node, 'path': path}})
        glb.doc['animations'].append({'name': name, 'channels': channels, 'samplers': samplers})


def segments(value):
    return value if isinstance(value, list) else [value]


def split_model(path: Path, defs):
    """`defs`: [(def path, def json)] sharing the model; returns rewritten defs + report row."""
    g = Gltf(path)
    clips = clip_map(g)
    source = {}

    def tracks_of(clip):
        if clip not in source:
            if clip != STAR and clip not in clips:
                raise ValueError(f'{path}: clip {clip!r} missing or empty')
            source[clip] = tracks(g, clips, clip)
        return source[clip]

    glb = Glb(path)
    glb.doc['animations'] = []
    inputs = {}
    baked = {}
    names = set()
    rewritten = []
    for def_path, d in defs:
        d = json.loads(json.dumps(d))
        refs = [(d['animations'], action, action) for action in d.get('animations', {})]
        for layer_name, layer in d.get('layers', {}).items():
            refs += [(layer, part, f'{layer_name}.{part}') for part in ('enter', 'loop', 'exit') if part in layer]
        for holder, key, name in refs:
            segs = segments(holder[key])
            signature = json.dumps([[x['clip'], x['start'], x['end']] for x in segs])
            if signature not in baked:
                clip_name = name if name not in names else f'{name}@{Path(def_path).stem}'
                names.add(clip_name)
                bake = Bake(tracks_of(segs[0]['clip']))
                bounds = [bake.add(tracks_of(x['clip']), x['clip'], np.float32(x['start']), np.float32(x['end']))
                          for x in segs]
                bake.write(glb, clip_name, inputs)
                baked[signature] = (clip_name, bounds)
            clip_name, bounds = baked[signature]
            out = []
            for x, (start, end) in zip(segs, bounds):
                y = dict(x)
                y.update(clip=clip_name, start=start, end=end)
                out.append(y)
            holder[key] = out if isinstance(holder[key], list) else out[0]
        rewritten.append((def_path, d))
    before = path.stat().st_size
    compact(glb)
    write_bytes(path, glb.encode())
    return rewritten, {'sourceClips': len(g.doc.get('animations', [])), 'clips': len(glb.doc['animations']),
                       'bytes': [before, path.stat().st_size]}


def compact(glb: Glb):
    """Drops accessors / buffer views / bytes nothing references; one buffer."""
    doc = glb.doc
    if len(doc.get('buffers', [])) != 1 or doc.get('extensionsUsed'):
        raise ValueError(f'{glb.path}: one buffer, no extensions expected')
    accessors = set()
    for mesh in doc.get('meshes', []):
        for p in mesh.get('primitives', []):
            accessors.update(p.get('attributes', {}).values())
            accessors.update(v for t in p.get('targets', []) for v in t.values())
            if 'indices' in p:
                accessors.add(p['indices'])
    for skin in doc.get('skins', []):
        if 'inverseBindMatrices' in skin:
            accessors.add(skin['inverseBindMatrices'])
    for a in doc.get('animations', []):
        for s in a['samplers']:
            accessors.update((s['input'], s['output']))
    amap = {old: new for new, old in enumerate(sorted(accessors))}
    doc['accessors'] = [doc['accessors'][old] for old in sorted(accessors)]
    views = {a['bufferView'] for a in doc['accessors'] if 'bufferView' in a}
    if any('sparse' in a for a in doc['accessors']):
        raise ValueError(f'{glb.path}: sparse accessors unsupported')
    views.update(i['bufferView'] for i in doc.get('images', []) if 'bufferView' in i)
    vmap, binary = {}, bytearray()
    kept = []
    for old in sorted(views):
        view = dict(doc['bufferViews'][old])
        while len(binary) % 8:
            binary.append(0)
        start = view.get('byteOffset', 0)
        data = glb.binary[start:start + view['byteLength']]
        view['byteOffset'] = len(binary)
        binary.extend(data)
        vmap[old] = len(kept)
        kept.append(view)
    doc['bufferViews'] = kept
    glb.binary = binary
    for a in doc['accessors']:
        if 'bufferView' in a:
            a['bufferView'] = vmap[a['bufferView']]
    for i in doc.get('images', []):
        if 'bufferView' in i:
            i['bufferView'] = vmap[i['bufferView']]
    for mesh in doc.get('meshes', []):
        for p in mesh.get('primitives', []):
            p['attributes'] = {k: amap[v] for k, v in p['attributes'].items()}
            if 'targets' in p:
                p['targets'] = [{k: amap[v] for k, v in t.items()} for t in p['targets']]
            if 'indices' in p:
                p['indices'] = amap[p['indices']]
    for skin in doc.get('skins', []):
        if 'inverseBindMatrices' in skin:
            skin['inverseBindMatrices'] = amap[skin['inverseBindMatrices']]
    for a in doc.get('animations', []):
        for s in a['samplers']:
            s['input'], s['output'] = amap[s['input']], amap[s['output']]


def asset(pack: Path, rl: str) -> Path:
    namespace, path = rl.split(':', 1)
    return pack / 'assets' / namespace / path


def split_pack(pack: Path):
    """In place on a candidate pack: every gun model's animations -> per-action clips."""
    by_model = {}
    for f in sorted((pack / 'mineassault').glob('*/guns/**/*.json')):
        d = json.loads(f.read_text(encoding='utf-8'))
        model = d.get('model')
        if model and (d.get('animations') or d.get('layers')):
            by_model.setdefault(model, []).append((f, d))
    report = {'models': 0, 'sourceClips': 0, 'clips': 0, 'bytes': [0, 0]}
    for model, defs in by_model.items():
        rewritten, row = split_model(asset(pack, model), defs)
        for f, d in rewritten:
            write_json(f, d, 1)
        report['models'] += 1
        for k in ('sourceClips', 'clips'):
            report[k] += row[k]
        report['bytes'] = [a + b for a, b in zip(report['bytes'], row['bytes'])]
    return report
