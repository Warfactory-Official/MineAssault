"""Read and write glTF 2.0 binary containers without touching model semantics."""
import base64
import hashlib
import json
from pathlib import Path
import struct


MAGIC = b'glTF'
JSON = b'JSON'
BIN = b'BIN\0'


def chunks(path):
    raw = Path(path).read_bytes()
    if len(raw) < 20 or raw[:4] != MAGIC:
        raise ValueError(f'{path}: invalid GLB header')
    version, total = struct.unpack_from('<II', raw, 4)
    if version != 2 or total != len(raw):
        raise ValueError(f'{path}: invalid GLB version or length')
    pos = 12
    result = []
    while pos < len(raw):
        if pos + 8 > len(raw):
            raise ValueError(f'{path}: truncated GLB chunk header')
        size, kind = struct.unpack_from('<I4s', raw, pos)
        pos += 8
        if size % 4 or pos + size > len(raw):
            raise ValueError(f'{path}: invalid GLB chunk length')
        result.append((kind, raw[pos:pos + size]))
        pos += size
    if not result or result[0][0] != JSON:
        raise ValueError(f'{path}: JSON must be the first GLB chunk')
    return result


def read_doc(path):
    path = Path(path)
    if path.suffix == '.glb':
        return json.loads(chunks(path)[0][1].decode('utf-8'))
    return json.loads(path.read_text())


def encode(doc, binary):
    json_chunk = json.dumps(doc, separators=(',', ':'), ensure_ascii=False).encode('utf-8')
    json_chunk += b' ' * (-len(json_chunk) % 4)
    binary = bytes(binary) + b'\0' * (-len(binary) % 4)
    total = 12 + 8 + len(json_chunk) + 8 + len(binary)
    return (struct.pack('<4sII', MAGIC, 2, total)
            + struct.pack('<I4s', len(json_chunk), JSON) + json_chunk
            + struct.pack('<I4s', len(binary), BIN) + binary)


def replace_doc(path, doc):
    parts = chunks(path)
    if len(parts) != 2 or parts[1][0] != BIN:
        raise ValueError(f'{path}: expected one embedded BIN chunk')
    return encode(doc, parts[1][1])


def buffer_bytes(path, entry):
    uri = entry.get('uri')
    if not uri:
        raise ValueError(f'{path}: external glTF buffer has no URI')
    if uri.startswith('data:'):
        if ';base64,' not in uri:
            raise ValueError(f'{path}: unsupported buffer data URI')
        return base64.b64decode(uri.split(';base64,', 1)[1])
    return (Path(path).parent / uri).read_bytes()


def bake(path):
    path = Path(path)
    source = path.read_bytes()
    doc = json.loads(source)
    if doc.get('asset', {}).get('version') != '2.0':
        raise ValueError(f'{path}: not glTF 2.0')
    if not doc.get('buffers'):
        raise ValueError(f'{path}: no geometry buffers')
    data = bytearray()
    offsets = []
    for entry in doc['buffers']:
        while len(data) % 4:
            data.append(0)
        offsets.append(len(data))
        part = buffer_bytes(path, entry)
        if len(part) < entry['byteLength']:
            raise ValueError(f'{path}: buffer shorter than declared')
        data.extend(part)
    for view in doc.get('bufferViews', []):
        old = view.get('buffer', 0)
        if old < 0 or old >= len(offsets):
            raise ValueError(f'{path}: bufferView references absent buffer {old}')
        view['byteOffset'] = view.get('byteOffset', 0) + offsets[old]
        view['buffer'] = 0
    doc['buffers'] = [{'byteLength': len(data)}]
    doc.setdefault('extras', {})['mineassaultGlbSourceSha256'] = hashlib.sha256(source).hexdigest()
    result = encode(doc, data)
    # The structural round trip catches offset and chunk mistakes before staging.
    header = struct.unpack_from('<I', result, 12)[0]
    got = json.loads(result[20:20 + header].decode('utf-8'))
    if got['nodes'] != doc['nodes'] or got.get('animations') != doc.get('animations'):
        raise ValueError(f'{path}: GLB round trip changed node or animation data')
    if len(result) != struct.unpack_from('<I', result, 8)[0]:
        raise ValueError(f'{path}: GLB byte length mismatch')
    return result
