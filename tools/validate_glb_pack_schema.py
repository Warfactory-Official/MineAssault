#!/usr/bin/env python3
"""Run the upstream pack schema validator on GLB packs without changing it.

The read-only upstream validator knows separate glTF JSON. This adapter keeps
its schema/cross-reference checks and swaps only GLB document reading and the
display-model extension check.
"""
import argparse
import copy
import importlib.util
import json
from pathlib import Path
import sys

from glb_format import read_doc
from verify_baked_assets import inspect_motion_metadata, inspect_semantic


ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = ROOT.parent / 'modular-archive-gltf/tools/validate_pack.py'
spec = importlib.util.spec_from_file_location('mineassault_upstream_validator', UPSTREAM)
up = importlib.util.module_from_spec(spec)
spec.loader.exec_module(up)
up.TYPES = (*up.TYPES, 'motions')
up.ITEMLESS = (*up.ITEMLESS, 'motions')

# The read-only upstream schema predates the unified anchors switch.
_old_meta = up.MCMETA
def _meta_with_anchors(value, path, errors):
    normalized = copy.deepcopy(value)
    ma = normalized.get('mineassault') if isinstance(normalized, dict) else None
    if isinstance(ma, dict) and 'anchors' in ma:
        if not isinstance(ma['anchors'], bool):
            errors.append(f'{path}.mineassault.anchors: expected bool')
        ma.pop('anchors')
    if isinstance(ma, dict):
        for old in ('bakedAnchors', 'sightHints'):
            if old in ma:
                errors.append(f'{path}.mineassault.{old}: use anchors')
                ma.pop(old)
    _old_meta(normalized, path, errors)
up.MCMETA = _meta_with_anchors

# The upstream validator predates the weapon pose schema. Add the fields this
# adapter's Java pack parser accepts so preview candidates remain schema-checked.
up.GUN_FIELDS['pose'] = up.obj({
    'hip': up.obj({'offset': up.VEC3, 'gripNode': up.string}),
    'ads': up.obj({'eyeRelief': up.num(0.02, 0.4)}),
    'hold': up.enum('pistol', 'shoulder'),
})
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
up.GUN_FIELDS['centerOfMass'] = up.VEC3
up.GUN_FIELDS['inertia'] = up.VEC3
up.MAGAZINE = up.obj(dict(up.COMMON, calibre=up.rl, capacity=up.num(1, integer=True),
                          feed=up.enum('box', 'belt'), maxLinks=up.num(1, integer=True), massKg=up.NONNEG,
                          hudShape=up.polygon, coupled=up.num(1, 8, integer=True), roundNodes=up.NODE_COUNTS,
                          centerOfMass=up.VEC3, inertia=up.VEC3), ('calibre', 'capacity'))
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
    errors = Validator(packs).run()
    motion_families = {}
    for pack in packs:
        for (kind, ident), definition in pack.defs.items():
            semantic = inspect_semantic(kind, ident, pack.root, definition)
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
