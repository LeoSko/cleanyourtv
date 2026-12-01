"""A body on a flat field takes one depth, so the parallax moves it as one piece (FLEET-597).

tools/sky/.venv/bin/python -m pytest tools/sky/test_flat_bodies.py
"""

import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import layers


def test_a_body_takes_one_depth_and_the_ground_keeps_its_ramp():
    height = 200
    sky = np.zeros((height, 300), np.uint8)
    sky[:40] = 255
    rows = np.arange(height, dtype=np.float32)[:, None]
    rel = np.repeat(0.1 + 0.8 * np.clip(rows - 40, 0, None) / 160, 300, axis=1)
    # A penguin with its feet at row 160: its head 0.06 farther than its belly, a bulge in the middle.
    foot = rel[160, 0]
    body = (slice(60, 160), slice(100, 160))
    rel[body] = foot - 0.06 * (160 - rows[60:160]) / 100
    rel[100:140, 120:140] += 0.02
    depth = (rel * 255).astype(np.uint8)

    out = layers.flat_bodies(depth, sky)

    # The feet, within BODY_LIFT of the ground, stay on the ramp.
    inner = out[64:150, 104:156]
    assert np.ptp(inner) == 0
    assert abs(int(inner[0, 0]) - int(np.median(depth[body]))) <= 1
    np.testing.assert_array_equal(out[:, :80], depth[:, :80])
