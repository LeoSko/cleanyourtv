"""Snow is not sky: on a snow picture only the sky above the land counts (FLEET-597).

tools/sky/.venv/bin/python -m pytest tools/sky/test_open_sky.py
"""

import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import layers


def test_sky_under_land_is_land(monkeypatch):
    monkeypatch.setattr(
        layers, "relative_depth", lambda _day: np.zeros((40, 60), np.float32)
    )
    sky = np.full((40, 60), 255, np.uint8)
    sky[10:20, :40] = 0  # penguins' heads and the land: sky above, a white belly below
    sky[0, 20] = 0  # a speck of land in the sky cuts no column

    out = layers.open_sky(sky, None)

    assert out[1:10, :40].all() and not out[20:, :40].any()
    assert out[:, 46:].all()


def test_near_rim_read_as_sky_is_land(monkeypatch):
    """The segmenter reads the dark rim of a wing as sky; the depth model puts it near (FLEET-600)."""
    sky = np.full((40, 60), 255, np.uint8)
    sky[10:, 30:] = 0  # the body
    rel = np.full((40, 60), 0.11, np.float32)
    rel[10:, 22:] = 0.76  # body and wing, as the depth model sees them
    monkeypatch.setattr(layers, "relative_depth", lambda _day: rel)

    out = layers.open_sky(sky, None)

    assert not out[10:, 22:].any()
    assert out[:10].all() and out[:, :15].all()
