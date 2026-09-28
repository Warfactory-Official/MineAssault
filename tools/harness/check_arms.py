#!/usr/bin/env python3
"""Skin-tone pixels in a first-person screenshot's lower half (default Steve / Alex skins): arms drawn with the skin."""
import sys
import numpy as np
from PIL import Image

a = np.asarray(Image.open(sys.argv[1]).convert('RGB')).astype(int)
h = a.shape[0]
r, g, b = (a[h // 2:, :, i] for i in range(3))
skin = (r > 140) & (g > 90) & (g < 190) & (b > 60) & (b < 160) & (r > g) & (g > b) & (r - b > 45)
n = int(skin.sum())
print('SKIN_PX', n)
sys.exit(0 if n >= int(sys.argv[2]) else 1)
