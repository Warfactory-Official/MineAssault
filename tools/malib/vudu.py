"""TACZ Vudu: semantic sight overlay, Blender sight-frame workbench, frame export."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess

from apply_anchor_frames import merge as merge_frames
from glb_format import read_doc, replace_doc

ROOT = Path(__file__).resolve().parents[2]
BLENDER = Path('/var/lib/flatpak/app/org.blender.Blender/x86_64/stable/active/files/blender/blender')
WORK = ROOT / 'anchor-work/tz_tacz/attachment/scope_vudu'
BLEND = WORK / 'workbench.blend'
PREVIEW = WORK / 'preview-sight-frames.json'
CLIENT_MODEL = ROOT / 'content/client/tz_tacz.tacz_default_gun/assets/tz_tacz/models/attachment/scope_vudu.glb'
NAMES = 'socket_scope_view_2,socket_scope_view'
PACK = 'tz_tacz.tacz_default_gun'
MODEL = Path('assets/tz_tacz/models/attachment/scope_vudu.glb')
DEFINITION = Path('mineassault/tz_tacz/attachments/attachment/scope_vudu.json')
INTERFACES = {
    'socket_scope_view_2': ('sight_eye', 'main'),
    'socket_scope_view': ('sight_eye', 'side'),
    'ocular_scope_2': ('sight_lens', 'main'),
    'ocular_sight': ('sight_lens', 'side'),
}
SINGLETON_ROLES = {'bb_main': 'root', 'socket_mount': 'mount'}
# Converter's identity root / mount of multi-view optics; the reviewed frames above replace them.
GENERIC_FRAMES = ('mineassault_root', 'mineassault_mount')
FRAME_PATCH = ROOT / 'anchor-work/vudu_sight_frames.json'
# Side red dot = the TACZ Deltapoint (pistol) reticle at its converted size.
SIDE_RETICLE_MOA = 52.76


def check_or_write(path, expected, verify):
    if verify:
        if path.read_bytes() != expected:
            raise ValueError(f'{path}: Vudu sight overlay missing or modified')
    else:
        path.write_bytes(expected)


def overlay(root, verify, pack_name=PACK):
    pack = root / pack_name
    glb = pack / MODEL
    patch = None
    if FRAME_PATCH.is_file():
        patch = json.loads(FRAME_PATCH.read_text())
        if patch.get('gunId') != 'tz_tacz:attachment/scope_vudu' or \
                set(patch.get('anchors', {})) != {'socket_scope_view_2', 'socket_scope_view', 'socket_mount'}:
            raise ValueError(f'{FRAME_PATCH}: expected two Vudu sight frames and one mount frame')
        _, merged, _ = merge_frames(glb, patch)
        if verify and merged != glb.read_bytes():
            size = int.from_bytes(merged[12:16], 'little')
            if json.loads(merged[20:20 + size]) != read_doc(glb):
                raise ValueError(f'{glb}: Blender sight frame patch is not staged')
        if not verify:
            glb.write_bytes(merged)
    doc = read_doc(glb)
    found = set()
    for node in doc['nodes']:
        name = node.get('name')
        if name in GENERIC_FRAMES:
            node.pop('extras', None)
        role = SINGLETON_ROLES.get(name)
        if role is not None:
            node.setdefault('extras', {})['mineassaultRole'] = role
        interface = INTERFACES.get(name)
        if interface is not None:
            role, interface_id = interface
            extras = node.setdefault('extras', {})
            extras['mineassaultRole'] = role
            extras['mineassaultInterface'] = interface_id
            found.add(name)
    if found != set(INTERFACES):
        raise ValueError(f'{glb}: missing sight nodes {set(INTERFACES) - found}')
    check_or_write(glb, replace_doc(glb, doc), verify)

    definition = pack / DEFINITION
    data = json.loads(definition.read_text())
    data['sight'].pop('aimNode', None)
    data['sight'].pop('lensNode', None)
    data['sight']['channels'] = [
        {'id': 'main', 'zoom': [6.5, 1.35], 'pip': True},
        {'id': 'side', 'zoom': [1.0], 'pip': False,
         'reticle': 'tz_tacz:textures/reticle/sight_deltapoint_pistol.png', 'reticleSize': SIDE_RETICLE_MOA},
    ]
    check_or_write(definition, (json.dumps(data, separators=(',', ':')) + '\n').encode(), verify)

    meta = pack / 'pack.mcmeta'
    data = json.loads(meta.read_text())
    data['mineassault']['anchors'] = True
    check_or_write(meta, (json.dumps(data, indent=2) + '\n').encode(), verify)
    print(f'{root.name}: TACZ Vudu main PiP + 45-degree collimated side dot {"verified" if verify else "staged"}')



def overlay_command(root, verify, pack_name):
    overlay(root, verify, pack_name)
    report = ROOT / 'reports/GLB_conversion.json'
    if root.resolve() == (ROOT / 'content/client').resolve() and report.is_file():
        data = json.loads(report.read_text())
        rel = (Path(pack_name) / MODEL).as_posix()
        raw = (root / rel).read_bytes()
        digest = hashlib.sha256(raw).hexdigest()
        row = data['models'][rel]
        if verify:
            if row['sha256'] != digest or row['bytes'] != len(raw):
                raise ValueError('Vudu GLB conversion manifest differs from staged overlay')
        else:
            data['glbBytes'] += len(raw) - row['bytes']
            row['sha256'] = digest
            row['bytes'] = len(raw)
            report.write_text(json.dumps(data, indent=2) + '\n')


def prepare():
    """Packed Blender workbench for the two Vudu sight Empty frames."""
    if not BLENDER.is_file():
        raise ValueError(f'Blender binary missing: {BLENDER}')
    doc = read_doc(CLIENT_MODEL)
    base = doc.get('extras', {}).get('mineassaultGlbSourceSha256')
    if not base:
        raise ValueError('Vudu GLB lacks its converter source hash')
    WORK.mkdir(parents=True, exist_ok=True)
    manifest = WORK / 'workbench.json'
    manifest.write_text(json.dumps({
        'id': 'tz_tacz:attachment/scope_vudu', 'model': str(CLIENT_MODEL),
        'blend': str(BLEND), 'baseSourceSha256': base,
        'nodeNames': [n.get('name') for n in doc['nodes'] if n.get('name')],
        'missingAnchors': [],
    }, indent=2) + '\n')
    subprocess.run([str(BLENDER), '-b', '--python', str(ROOT / 'tools/blender_prepare_anchor_workbench.py'),
                    '--', str(manifest)], check=True)
    print(BLEND)


def export(write_run):
    """Export only the two Blender sight frames; {@code write_run} also restages the client overlay."""
    if not BLEND.is_file():
        raise ValueError(f'{BLEND} missing; run tools/ma.py tacz vudu prepare first')
    prior = FRAME_PATCH.read_bytes() if FRAME_PATCH.is_file() else None
    if write_run and prior is not None:
        backup = WORK / 'patch-backups' / (hashlib.sha256(prior).hexdigest()[:16] + '.json')
        backup.parent.mkdir(parents=True, exist_ok=True)
        if not backup.exists():
            shutil.copy2(FRAME_PATCH, backup)
    subprocess.run([str(BLENDER), '-b', str(BLEND), '--python',
                    str(ROOT / 'tools/blender_export_anchor_frames.py'), '--', str(PREVIEW), NAMES], check=True)
    patch = json.loads(PREVIEW.read_text())
    if prior is not None:
        mount = json.loads(prior).get('anchors', {}).get('socket_mount')
        if mount is not None:
            patch.setdefault('anchors', {})['socket_mount'] = mount
    _, _, report = merge_frames(CLIENT_MODEL, patch)
    print(json.dumps(report, indent=2))
    if not write_run:
        print('Preview only. Use --write-run after checking both sight frames; only the linked content source is changed.')
        return
    FRAME_PATCH.write_bytes(PREVIEW.read_bytes())
    try:
        overlay_command(ROOT / 'content/client', False, PACK)
    except Exception:
        if prior is None:
            FRAME_PATCH.unlink(missing_ok=True)
        else:
            FRAME_PATCH.write_bytes(prior)
        raise
