"""Rigid glTF triangle soup in world (rest) space + node lookup; no skins."""
import struct
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).parent))
import glb_format  # noqa: E402

COMP = {5120: 'b', 5121: 'B', 5122: 'h', 5123: 'H', 5125: 'I', 5126: 'f'}
NCOMP = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4, 'MAT4': 16}


class Glb:
    def __init__(self, path):
        parts = glb_format.chunks(path)
        import json
        self.doc = json.loads(parts[0][1].decode('utf-8'))
        self.bin = parts[1][1] if len(parts) > 1 else b''
        self.path = Path(path)

    def accessor(self, i):
        a = self.doc['accessors'][i]
        bv = self.doc['bufferViews'][a['bufferView']]
        n = NCOMP[a['type']]
        fmt = COMP[a['componentType']]
        size = struct.calcsize(fmt)
        stride = bv.get('byteStride', n * size)
        base = bv.get('byteOffset', 0) + a.get('byteOffset', 0)
        out = np.empty((a['count'], n), dtype=np.dtype(fmt).newbyteorder('<'))
        raw = np.frombuffer(self.bin, dtype=np.uint8)
        for c in range(n):
            idx = base + c * size + np.arange(a['count']) * stride
            col = np.stack([raw[idx + k] for k in range(size)], 1).copy().view(np.dtype(fmt).newbyteorder('<'))
            out[:, c] = col[:, 0]
        if a.get('normalized'):
            out = out.astype(np.float32) / np.iinfo(np.dtype(fmt)).max
        return out

    def world(self):
        nodes = self.doc['nodes']
        mats = {}

        def local(n):
            if 'matrix' in n:
                return np.array(n['matrix'], dtype=np.float64).reshape(4, 4).T
            t = np.array(n.get('translation', [0, 0, 0]), dtype=np.float64)
            q = n.get('rotation', [0, 0, 0, 1])
            s = np.array(n.get('scale', [1, 1, 1]), dtype=np.float64)
            x, y, z, w = q
            r = np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                          [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                          [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])
            m = np.eye(4)
            m[:3, :3] = r * s
            m[:3, 3] = t
            return m

        def walk(i, parent):
            m = parent @ local(nodes[i])
            mats[i] = m
            for c in nodes[i].get('children', []):
                walk(c, m)

        for r in self.doc['scenes'][self.doc.get('scene', 0)]['nodes']:
            walk(r, np.eye(4))
        return mats

    def role(self, role):
        for i, n in enumerate(self.doc['nodes']):
            if n.get('extras', {}).get('mineassaultRole') == role:
                return i
        return None

    def skinned(self, skin, mats, at, pos, nrm):
        ibm = self.accessor(skin['inverseBindMatrices']).reshape(-1, 4, 4).transpose(0, 2, 1)
        joint = np.stack([mats[j] @ ibm[k] for k, j in enumerate(skin['joints'])])
        ji = self.accessor(at['JOINTS_0']).astype(int)
        wt = self.accessor(at['WEIGHTS_0']).astype(np.float64)
        m = np.einsum('nk,nkab->nab', wt, joint[ji])
        p = np.einsum('nab,nb->na', m[:, :3, :3], pos) + m[:, :3, 3]
        n = np.einsum('nab,nb->na', m[:, :3, :3], nrm)
        return p, n

    def triangles(self):
        """-> pos (N,3,3), nrm (N,3,3), uv (N,3,2), mat (N,) world space."""
        mats = self.world()
        P, N, U, M = [], [], [], []
        for i, n in enumerate(self.doc['nodes']):
            if 'mesh' not in n or i not in mats:
                continue
            skin = self.doc['skins'][n['skin']] if 'skin' in n else None
            w = np.eye(4) if skin else mats[i]
            nm = np.linalg.inv(w[:3, :3]).T
            for p in self.doc['meshes'][n['mesh']]['primitives']:
                if p.get('mode', 4) != 4:
                    continue
                at = p['attributes']
                pos = self.accessor(at['POSITION']).astype(np.float64)
                nrm = self.accessor(at['NORMAL']).astype(np.float64) if 'NORMAL' in at else np.zeros_like(pos)
                if skin:
                    pos, nrm = self.skinned(skin, mats, at, pos, nrm)
                else:
                    pos = pos @ w[:3, :3].T + w[:3, 3]
                    nrm = nrm @ nm.T
                uv = self.accessor(at['TEXCOORD_0']).astype(np.float64) if 'TEXCOORD_0' in at else np.zeros((len(pos), 2))
                idx = self.accessor(p['indices'])[:, 0].astype(np.int64) if 'indices' in p else np.arange(len(pos))
                idx = idx.reshape(-1, 3)
                P.append(pos[idx])
                N.append(nrm[idx])
                U.append(uv[idx])
                M.append(np.full(len(idx), p.get('material', -1)))
        return np.concatenate(P), np.concatenate(N), np.concatenate(U), np.concatenate(M)
