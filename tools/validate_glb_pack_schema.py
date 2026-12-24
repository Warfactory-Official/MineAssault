#!/usr/bin/env python3
"""Run the upstream pack schema validator on GLB packs without changing it.

Read-only upstream = pre-canonical schema. Divergences: GLB reading, display-model extension check, canonical schema
(physical geometry from semantic frames, verify_baked_assets.inspect), canonical gun / slot / attachment checks.
"""
import argparse
import copy
import importlib.util
import json
from pathlib import Path
import sys

from glb_format import read_doc
from verify_baked_assets import inspect, inspect_motion_metadata


ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = ROOT.parent / 'modular-archive-gltf/tools/validate_pack.py'
spec = importlib.util.spec_from_file_location('mineassault_upstream_validator', UPSTREAM)
up = importlib.util.module_from_spec(spec)
spec.loader.exec_module(up)
up.TYPES = (*up.TYPES, 'motions')
up.ACTIONS = (*up.ACTIONS, 'charge', 'unjam', 'barrelChange', 'barrelAssist', 'cookOff', 'beltFeed', 'beltFeedOpen', 'magCheck')
up.SOUND_KEYS = (*up.SOUND_KEYS, 'jam')
up.ITEMLESS = (*up.ITEMLESS, 'motions')

up.GUN_FIELDS['pose'] = up.obj({'hip': up.obj({'offset': up.VEC3}), 'hold': up.enum('pistol', 'shoulder')})
up.GUN_FIELDS['ads'] = up.obj({'time': up.POS, 'zoom': up.num(1), 'zeros': up.zeros, 'ladder': up.rl}, ('time',))
del up.GUN_FIELDS['viewmodel']
up.PLACEMENT = up.obj({'hide': up.lst(up.string), 'show': up.lst(up.string)})
up.SLOT = up.obj({'accepts': up.lst(up.rl, nonempty=True, unique=True), 'default': up.rl,
                  'placement': up.mapof(up.rl, up.PLACEMENT), 'rail': up.string}, ('accepts',))
up.GUN_FIELDS['slots'] = up.mapof(up.enum(*up.SLOTS), up.SLOT)
up.GUN_FIELDS['magazineRender'] = up.mapof(up.rl, up.obj({'hide': up.lst(up.string), 'show': up.lst(up.string)}))
up.SEGMENT = up.obj({'clip': up.string, 'start': up.NONNEG, 'end': up.NONNEG, 'speed': up.POS,
                     'reverse': up.boolean}, ('clip', 'start', 'end'))
up.ANIM_SEGMENT = up.obj({'clip': up.string, 'start': up.NONNEG, 'end': up.NONNEG, 'speed': up.POS,
                          'nodes': up.lst(up.string, nonempty=True, unique=True),
                          'phase': up.enum('time', 'move'), 'reverse': up.boolean}, ('clip', 'start', 'end'))
up.GUN_FIELDS['animations'] = up.mapof(up.enum(*up.ACTIONS),
                                       up.either(up.ANIM_SEGMENT, up.lst(up.SEGMENT, nonempty=True)))
up.GUN_FIELDS['operations'] = up.lst(up.enum('pump', 'charging_handle', 'bolt', 'bolt_manipulation',
                                              'single_round_load', 'slide', 'trigger', 'selector'), unique=True)
up.GUN_FIELDS['animationFamily'] = up.rl
up.GUN_FIELDS['rails'] = up.mapof(up.string, up.obj({'eye': up.num(), 'seat': up.NONNEG}))
_attachment = next(c.cell_contents for c in up.ATTACHMENT.__closure__ if isinstance(c.cell_contents, dict))
del _attachment['mount']
_attachment['rear'] = up.num()
_attachment['hostUnits'] = up.boolean
_attachment['slots'] = up.mapof(up.enum(*up.SLOTS), up.SLOT)
_attachment['sight'] = up.obj({'zoom': up.lst(up.num(1), nonempty=True), 'pip': up.boolean, 'reticle': up.rl,
                               'mask': up.rl, 'zeros': up.zeros, 'eyeRelief': up.num(0, lo_open=True),
                               'reticleSize': up.POS, 'reticleColor': up.RGB, 'collimated': up.boolean, 'fullscreen': up.boolean,
                               'channels': up.lst(up.SIGHT_CHANNEL, nonempty=True),
                               'sensors': up.lst(up.enum('nvg', 'thermal'), unique=True), 'reticleZoom': up.num(1),
                               'rangefinder': up.obj({'mode': up.enum('passive', 'active'), 'maxRange': up.POS},
                                                     ('mode',))},
                              ('zoom', 'channels'))
up.GUN_FIELDS['centerOfMass'] = up.VEC3
_ramp = up.obj({'from': up.num(), 'to': up.num(), 'value': up.NONNEG}, ('from', 'to', 'value'))
up.GUN_FIELDS['barrel'] = up.obj({'type': up.rl, 'perShot': up.NONNEG, 'tau': up.num(1), 'max': up.num(),
                                  'spread': _ramp, 'jam': up.obj({'base': up.num(0, 1), 'ramp': _ramp}),
                                  'cookOff': _ramp, 'swap': up.obj({'self': up.NONNEG, 'coop': up.NONNEG}),
                                  'wear': up.obj({'from': up.num(), 'life': up.num(1), 'spread': up.NONNEG,
                                                  'jam': up.num(0, 1)})})
up.GUN_FIELDS['inertia'] = up.VEC3
up.MAGAZINE = up.obj(dict(up.COMMON, calibre=up.rl, capacity=up.num(1, integer=True),
                          feed=up.enum('box', 'belt'), maxLinks=up.num(1, integer=True), massKg=up.NONNEG,
                          hudShape=up.polygon, coupled=up.num(1, 8, integer=True), roundNodes=up.NODE_COUNTS,
                          centerOfMass=up.VEC3, inertia=up.VEC3, loadSecondsPerRound=up.POS,
                          load=up.obj(dict(at=up.VEC3, up=up.VEC3, nose=up.VEC3), ('at',))),
                     ('calibre', 'capacity'))
_old_attachment = up.ATTACHMENT
def _attachment_with_mass_properties(value, path, errors):
    if not isinstance(value, dict):
        _old_attachment(value, path, errors)
        return
    normalized = {key: child for key, child in value.items() if key not in ('centerOfMass', 'inertia')}
    _old_attachment(normalized, path, errors)
    if ('centerOfMass' in value) != ('inertia' in value):
        errors.append(f'{path}: centerOfMass and inertia must be authored together')
    if 'centerOfMass' in value:
        up.VEC3(value['centerOfMass'], path + '.centerOfMass', errors)
    if 'inertia' in value:
        up.VEC3(value['inertia'], path + '.inertia', errors)
up.ATTACHMENT = _attachment_with_mass_properties
up.SCHEMA['magazines'] = up.MAGAZINE
up.SCHEMA['attachments'] = up.ATTACHMENT
up.MOTION = up.obj({'family': up.rl, 'action': up.enum(*up.ACTIONS), 'model': up.rl, 'clip': up.string,
                    'start': up.NONNEG, 'end': up.POS, 'speed': up.POS}, ('family', 'action', 'model', 'clip', 'end'))
up.SCHEMA['motions'] = up.MOTION


class Validator(up.Validator):
    def gltf(self, path):
        if path not in self.gltf_cache:
            g = read_doc(path)
            if self.gltf_patch:
                g = copy.deepcopy(g)
                self.gltf_patch(path, g)
            nodes = {n.get('name') for n in g.get('nodes', []) if n.get('name')}
            anims = [a.get('name') for a in g.get('animations', [])]
            base = glow = None
            def image(t):
                img = g['images'][g['textures'][t['index']]['source']]
                return (img.get('extras') or {}).get('resourceLocation')
            for material in g.get('materials', []):
                texture = (material.get('pbrMetallicRoughness') or {}).get('baseColorTexture')
                if texture is not None:
                    base = image(texture)
                    if material.get('emissiveTexture') is not None:
                        glow = image(material['emissiveTexture'])
                    break
            self.gltf_cache[path] = (nodes, anims, {'texture': base, 'glow': glow or base}, g)
        return self.gltf_cache[path]

    def check_display(self, pack, rid, definition):
        ns, path = rid.split(':', 1)
        item = self.owner_of_asset(f'{ns}:models/item/{path}.json')
        if 'model' not in definition:
            if 'skins' in definition:
                self.err(pack, rid, 'skins without model')
            if item is None:
                self.err(pack, rid, f'no model and no item model {ns}:models/item/{path}.json')
                return
            layer = json.loads(item.asset(f'{ns}:models/item/{path}.json').read_text()).get('textures', {}).get('layer0')
            if not layer or not self.owner_of_asset(f'{layer if ":" in layer else "minecraft:" + layer}.png', 'textures'):
                self.err(pack, rid, f'item model layer0 {layer} texture missing')
            return
        if item is not None:
            self.err(pack, rid, 'item model shadows the GLB item renderer')
        owner = self.owner_of_asset(definition['model'])
        if owner is None or not definition['model'].endswith(('.gltf', '.glb')):
            self.err(pack, rid, f'model {definition["model"]} missing')
            return
        self.ref(pack, f'{rid} model', owner)
        nodes, anims, base, gltf = self.gltf(owner.asset(definition['model']))
        for resource in gltf.get('buffers', []) + gltf.get('images', []):
            location = (resource.get('extras') or {}).get('resourceLocation')
            if location and not owner.asset(location).is_file():
                self.err(pack, rid, f'model file {location} missing')
        sizes = {}
        for key, location in base.items():
            texture_owner = location and self.owner_of_asset(location)
            sizes[key] = texture_owner and up.png_size(texture_owner.asset(location))
        for skin in definition.get('skins', []):
            for key in ('texture', 'glow'):
                if key not in skin:
                    continue
                texture_owner = self.owner_of_asset(skin[key])
                if texture_owner is None:
                    self.err(pack, rid, f'skin {skin["name"]} {key} {skin[key]} missing')
                    continue
                self.ref(pack, f'{rid} skin', texture_owner)
                if sizes[key] and up.png_size(texture_owner.asset(skin[key])) != sizes[key]:
                    self.err(pack, rid, f'skin {skin["name"]} {key} size differs from GLB image {sizes[key]}')

    def check_attachments(self, p, rid, d, by_id, calibres):
        integrated = (d.get('magnifier') or {}).get('channel')
        if 'magnifier' in d and integrated is None and d['slot'] != 'magnifier':
            self.err(p, rid, f'magnifier: slot {d["slot"]} (magnifier slot only)')
        if integrated is not None and (d['slot'] == 'magnifier' or integrated not in
                                       [c.get('id') for c in d.get('sight', {}).get('channels', [])]):
            self.err(p, rid, f'magnifier.channel: {integrated} not a sight channel')
        s = d.get('sight', {})
        for where, sight in (('sight', s), *((f'sight.channels[{i}]', c) for i, c in enumerate(s.get('channels', [])))):
            for k in ('reticle', 'mask'):
                if k not in sight:
                    continue
                if sight[k].startswith('mineassault:'):
                    if sight[k] not in up.BUILTIN_RETICLES:
                        self.err(p, rid, f'{where}.{k}: {sight[k]} not built in')
                elif not self.owner_of_asset(sight[k]):
                    self.err(p, rid, f'{where}.{k}: {sight[k]} missing')
        if 'mask' in s and not s.get('pip'):
            self.err(p, rid, 'sight.mask without pip')
        if s.get('sensors') and not s.get('pip'):
            self.err(p, rid, 'sight.sensors without pip')
        if s.get('pip') and 'reticleColor' in s:
            self.err(p, rid, 'sight.reticleColor with pip')
        if 'reticleZoom' in s and not (s.get('pip') and 'reticleSize' in s):
            self.err(p, rid, 'sight.reticleZoom needs pip + reticleSize')
        if s.get('pip') and s.get('collimated') is False:
            self.err(p, rid, 'sight.collimated false with pip')
        info = self.model_info(d)
        self.check_slots(p, rid, d.get('slots', {}), {}, info[0] if info else None, by_id)

    def check_slots(self, p, rid, slots, rails, nodes, by_id):
        """Rail footprints need model frames: Java loader only."""
        def node(n, where):
            if nodes is not None and n not in nodes:
                self.err(p, rid, f'{where}: node {n!r} not in model')
        for slot, sd in slots.items():
            if 'rail' in sd and sd['rail'] not in rails:
                self.err(p, rid, f'slots.{slot}.rail: no rail {sd["rail"]!r}')
            for a in sd['accepts']:
                t = by_id.get(a)
                if not t or t[0] != 'attachments':
                    self.err(p, rid, f'slots.{slot}.accepts {a}: no such attachment')
                elif t[2]['slot'] != slot:
                    self.err(p, rid, f'slots.{slot}.accepts {a}: attachment slot {t[2]["slot"]}')
                else:
                    self.ref(p, f'{rid} slot {slot}', t[1])
            if 'default' in sd and sd['default'] not in sd['accepts']:
                self.err(p, rid, f'slots.{slot}.default not in accepts')
            for a, pl in sd.get('placement', {}).items():
                if a not in sd['accepts']:
                    self.err(p, rid, f'slots.{slot}.placement {a} not in accepts')
                for n in pl.get('hide', []) + pl.get('show', []):
                    node(n, f'slots.{slot}.placement.{a} hide/show')

    def check_guns(self, p, rid, d, by_id, calibres):
        (fk, fv), = d['feed'].items()
        if fk == 'internal':
            for c in fv['calibres']:
                self.reachable_round(p, rid, c, calibres, by_id, f'feed.internal calibre {c}')
        else:
            for m in self.members(p, rid, fv['accepts']):
                t = by_id.get(m)
                if not t or t[0] != 'magazines':
                    self.err(p, rid, f'feed.{fk}.accepts {m}: no such magazine')
                    continue
                if t[2].get('feed', 'box') != ('belt' if fk == 'belt' else 'box'):
                    self.err(p, rid, f'feed.{fk}.accepts {m}: magazine feed {t[2].get("feed", "box")}')
                self.ref(p, f'{rid} feed', t[1])
                self.reachable_round(p, rid, t[2]['calibre'], calibres, by_id, f'feed.{fk}.accepts {m}')
        if fk != 'internal':
            for k in ('guided', 'disposable'):
                if d.get(k):
                    self.err(p, rid, f'{k} needs feed.internal')
        if 'spent' in d and not d.get('disposable'):
            self.err(p, rid, 'spent without disposable')
        if d.get('disposable') and d.get('coopReload') is True:
            self.err(p, rid, 'coopReload on a disposable launcher (never reloads)')
        if 'spent' in d:
            t = by_id.get(d['spent'])
            if t is not None:
                if t[0] in up.ITEMLESS:
                    self.err(p, rid, f'spent {d["spent"]}: {t[0]} def has no item')
                self.ref(p, f'{rid} spent', t[1])
            elif d['spent'].split(':', 1)[0] in {r.split(':', 1)[0] for r in by_id}:
                self.err(p, rid, f'spent {d["spent"]}: no def in its namespace')
        g = d.get('guided', {})
        if isinstance(g.get('missile'), dict):
            wh = g['missile'].get('warhead')
            if wh and wh not in up.WARHEADS:
                self.err(p, rid, f'guided.missile.warhead {wh} unknown')
        if 'burst' in d and 'burst' not in d['fireModes']:
            self.err(p, rid, 'burst without burst fire mode')
        if 'mechanism' not in d['recoil']:
            self.err(p, rid, 'recoil.mechanism missing')
        info = self.model_info(d)
        nodes = info[0] if info else None

        def node(n, where):
            if nodes is not None and n not in nodes:
                self.err(p, rid, f'{where}: node {n!r} not in model')
        for n in d.get('hide', []):
            node(n, 'hide')
        if 'camera' in d:
            node(d['camera']['node'], 'camera.node')
        for k in ('roundNodes', 'shellNodes'):
            for n in d.get(k, {}):
                node(n, k)
        mags = set() if fk == 'internal' else set(self.members(p, rid, fv['accepts']))
        for m, r in d.get('magazineRender', {}).items():
            if m not in mags:
                self.err(p, rid, f'magazineRender.{m}: not an accepted magazine')
                continue
            for n in r.get('hide', []) + r.get('show', []):
                node(n, f'magazineRender.{m} hide/show')
        if 'reloadQuick' in d.get('animations', {}) and not any(
                by_id.get(m, (None, None, {}))[2].get('coupled', 1) > 1 for m in mags):
            self.err(p, rid, 'animations.reloadQuick without a coupled magazine')
        pose = d.get('thirdPerson', {}).get('animation')
        if pose and pose.removeprefix('mineassault:') not in up.POSE_SETS:
            if not up.RL.match(pose) or pose.startswith('mineassault:'):
                self.err(p, rid, f'thirdPerson.animation {pose!r}: not a built-in set nor <ns>:<path>')
            else:
                owner = self.owner_of_asset(f'{pose}.glb', 'animations')
                if owner is None:
                    self.err(p, rid, f'thirdPerson.animation {pose}: no pose set assets/<ns>/animations/<path>.glb')
                self.ref(p, f'{rid} thirdPerson.animation', owner)
        self.check_slots(p, rid, d.get('slots', {}), d.get('rails', {}), nodes, by_id)
        for act, v in d.get('animations', {}).items():
            segs = v if isinstance(v, list) else [v]
            for i, seg in enumerate(segs):
                if seg['end'] < seg['start']:
                    self.err(p, rid, f'animations.{act}[{i}]: end < start')
                if info and seg['clip'] != '*' and seg['clip'] not in info[1]:
                    self.err(p, rid, f'animations.{act}[{i}]: clip {seg["clip"]!r} not in model {info[1]}')
            for k in ('nodes', 'phase'):
                if k in segs[0] and act != 'sprint':
                    self.err(p, rid, f'animations.{act}.{k}: sprint only')
            for n in segs[0].get('nodes', []) if info else []:
                if n not in info[0]:
                    self.err(p, rid, f'animations.{act}.nodes: {n!r} not in model')
            if act in up.LAYERS and len({seg['clip'] for seg in segs}) > 1:
                self.err(p, rid, f'animations.{act}: additive layer: one clip (base = its first frame)')
        state_layers = d.get('layers', {})
        if len(state_layers) > 8:
            self.err(p, rid, 'layers: at most 8 persistent state layers')
        for name, definition in state_layers.items():
            if not any(k in definition for k in ('enter', 'loop')):
                self.err(p, rid, f'layers.{name}: needs enter or loop motion')
            for part in (k for k in ('enter', 'loop', 'exit') if k in definition):
                motion = definition[part]
                if motion['end'] < motion['start']:
                    self.err(p, rid, f'layers.{name}.{part}: end < start')
                if info and motion['clip'] != '*' and motion['clip'] not in info[1]:
                    self.err(p, rid, f'layers.{name}.{part}: clip {motion["clip"]!r} not in model {info[1]}')
        if 'selector' in d.get('animations', {}) and len(d.get('fireModes', [])) < 2:
            self.err(p, rid, 'animations.selector: needs 2+ fireModes')
        self.check_sounds(p, rid, d, d.get('animations', {}))

    def check_motions(self, pack, rid, definition, by_id, calibres):
        self.check_display(pack, rid, definition)
        owner = self.owner_of_asset(definition.get('model', ''))
        if owner is None:
            return
        _, _, _, gltf = self.gltf(owner.asset(definition['model']))
        if definition.get('clip') not in {animation.get('name') for animation in gltf.get('animations', [])}:
            self.err(pack, rid, f"clip {definition.get('clip')!r} is not in the motion model")


def validate(dirs):
    packs = up.find_packs(dirs)
    if not packs:
        raise ValueError('no MineAssault packs found')
    packs += installed_requires(packs)
    errors = Validator(packs).run()
    motion_families = {}
    for pack in packs:
        for (kind, ident), definition in pack.defs.items():
            semantic = inspect(kind, ident, pack.root, definition) if kind != 'motions' else []
            if semantic:
                errors.extend(f'{pack.id}: {kind[:-1]} {ident}: semantic rig: {problem}'
                              for problem in semantic)
            motion = inspect_motion_metadata(kind, ident, pack.root, definition)
            if motion:
                errors.extend(f'{pack.id}: {kind[:-1]} {ident}: motion rig: {problem}' for problem in motion)
            if kind == 'motions':
                key = (definition.get('family'), definition.get('action'))
                motion_families[key] = pack.id
    for pack in packs:
        for (kind, ident), definition in pack.defs.items():
            if kind == 'guns' and definition.get('animationFamily') \
                    and 'inspect' not in definition.get('animations', {}) \
                    and (definition['animationFamily'], 'inspect') not in motion_families:
                errors.append(f'{pack.id}: gun {ident}: animationFamily has no inspect motion')
    return len(packs), sum(len(p.defs) for p in packs), errors


def installed_requires(packs):
    """Required packs absent from {@code packs}, from the installed tiers (a candidate is validated against them)."""
    have = {p.id for p in packs}
    out = []
    todo = [r for p in packs for r in p.meta.get('mineassault', {}).get('requires', [])]
    while todo:
        r = todo.pop()
        if r in have:
            continue
        have.add(r)
        for tier in ('T1', 'T2'):
            if (ROOT / 'content' / tier / r).is_dir():
                found = up.find_packs([ROOT / 'content' / tier / r])
                out += found
                todo += [x for f in found for x in f.meta.get('mineassault', {}).get('requires', [])]
                break
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('packs', nargs='+', type=Path)
    args = ap.parse_args()
    count, defs, errors = validate(args.packs)
    for error in errors:
        print(error)
    print(f'{count} packs, {defs} defs, {len(errors)} errors')
    if errors:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
