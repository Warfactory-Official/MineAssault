import json
from pathlib import Path
import sys

import numpy as np
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

from malib.sketchfab import SKETCH  # noqa: E402
from malib.sketchfab_attachments import Model  # noqa: E402

SPEC = json.loads((Path(__file__).parent / 'malib/specs/attachments.json').read_text())


def model(key):
    entry = SPEC['attachments'][key]
    if not (SKETCH / entry['source']).is_dir():
        pytest.skip('skech-models corpus not on disk')
    return Model(key, entry)


def test_rail_footprint_skips_lever_and_points_forward():
    m = model('romeo_8t')
    mount, end = m.frames['mount'][:3, 3], m.frames['mount_end'][:3, 3]
    assert np.allclose(mount, 0)
    assert end[2] < -0.05 and abs(end[1]) < 1e-9
    assert m.frames['sight_lens'][2, 3] < m.frames['sight_eye'][2, 3]


def test_grip_hangs_below_its_clamp():
    m = model('magpul_afg')
    assert m.all()[:, 1].max() <= 1e-9
    assert m.mount_mm() > 140
