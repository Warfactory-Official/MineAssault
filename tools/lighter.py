#!/usr/bin/env python3
"""
The flip-top lighter that lights a `LiveGrenade.lit` wick: assets/mineassault/{models,textures}/props/lighter.*

Metres, front face +Z, case centre at the origin. Nodes `lid` (hinge; open = +Z rotation) and `wheel` (striker, spins
about Z) are posed by grenade/client/Lighter.

  python3 tools/lighter.py
"""
from grenades import ROOT, Doc, Mesh, box, cylinder, quat_axis, swatch_png

OUT = ROOT / 'src/main/resources/assets/mineassault'
STEEL, SHADE, HOLE, WHEEL = 0, 1, 2, 3
W, D, CASE, LID = 0.019, 0.0065, 0.019, 0.019  # half width, half depth, half case height, lid height


def main():
    swatch_png(OUT / 'textures/props/lighter.png', [0xA7A8AC, 0x7C7E84, 0x24140C, 0x57534D])
    doc = Doc('MineAssault tools/lighter.py')
    rl = 'textures/props/lighter.png'
    mat = doc.material(f'mineassault:{rl}', f'../../{rl}')
    root = doc.node('lighter', role='root')

    case = Mesh()
    box(case, (-W, -CASE, -D), (W, CASE, D), STEEL)
    box(case, (-W * 0.92, CASE, -D * 0.92), (W * 0.92, CASE + 0.0008, D * 0.92), SHADE)  # insert deck
    # chimney with its eight air holes, front and back
    box(case, (-0.009, CASE, -0.0052), (0.0085, CASE + 0.0165, 0.0052), STEEL)
    for x, y in ((-0.0065, 0.004), (-0.0002, 0.004), (0.006, 0.004), (-0.0033, 0.0085), (0.0028, 0.0085),
                 (-0.0065, 0.013), (-0.0002, 0.013), (0.006, 0.013)):
        for z0, z1 in ((0.0052, 0.0055), (-0.0055, -0.0052)):
            box(case, (x - 0.0013, CASE + y - 0.0013, z0), (x + 0.0013, CASE + y + 0.0013, z1), HOLE)
    box(case, (-0.0065, CASE + 0.0165, -0.0015), (0.006, CASE + 0.0168, 0.0015), HOLE)  # wick mouth
    box(case, (0.0085, CASE, -0.0035), (0.0125, CASE + 0.011, 0.0035), SHADE)  # wheel bracket
    doc.node('case_mesh', root, mesh=doc.mesh(case, mat, 'case'))

    # the wheel: a disc on a Z axle, teeth so the spin reads
    wheel = Mesh()
    for k in range(4):
        half = 0.0045 if k % 2 == 0 else 0.0038
        box(wheel, (-half, -half, -0.0026 + k * 0.0013), (half, half, -0.0013 + k * 0.0013), WHEEL)
    box(wheel, (-0.0012, -0.0012, -0.0038), (0.0012, 0.0012, 0.0038), SHADE)
    spin = doc.node('wheel', root, t=[0.0132, CASE + 0.0112, 0])
    doc.node('wheel_mesh', spin, mesh=doc.mesh(wheel, mat, 'wheel'))

    # lid, modelled closed and hung from its hinge on the left edge: a shell, so its mouth shows when open
    lid = Mesh()
    t = 0.0012
    box(lid, (0, LID - t, -D), (2 * W, LID, D), STEEL)
    box(lid, (0, 0, D - t), (2 * W, LID - t, D), STEEL)
    box(lid, (0, 0, -D), (2 * W, LID - t, -D + t), STEEL)
    box(lid, (0, 0, -D + t), (t, LID - t, D - t), SHADE)
    box(lid, (2 * W - t, 0, -D + t), (2 * W, LID - t, D - t), SHADE)
    hinge = doc.node('lid', root, t=[-W, CASE, 0])
    doc.node('lid_mesh', hinge, mesh=doc.mesh(lid, mat, 'lid'))
    knuckle = Mesh()
    cylinder(knuckle, 0.0016, -0.003, 0.003, SHADE, seg=8)
    doc.node('knuckle', root, t=[-W, CASE, 0], r=quat_axis([1, 0, 0], 90), mesh=doc.mesh(knuckle, mat, 'knuckle'))

    doc.write(OUT / 'models/props/lighter.glb')


if __name__ == '__main__':
    main()
