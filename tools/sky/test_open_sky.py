"""Snow is not sky: on a snow picture only the sky above the land counts (FLEET-597).

tools/sky/.venv/bin/python -m pytest tools/sky/test_open_sky.py
"""

import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import layers


def test_sky_under_land_is_land():
    sky = np.full((40, 60), 255, np.uint8)
    sky[10:20, :40] = 0  # penguins' heads and the land: sky above, a white belly below
    sky[0, 20] = 0  # a speck of land in the sky cuts no column

    out = layers.open_sky(sky)

    assert out[1:10, :40].all() and not out[20:, :40].any()
    assert out[:, 46:].all()
