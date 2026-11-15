"""The widened picture's sides must continue the 16:9 picture (FLEET-366).

tools/sky/.venv/bin/python -m pytest tools/sky/test_wide_match.py
"""

import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter, ImageOps

sys.path.insert(0, str(Path(__file__).resolve().parent))
import layers
import make_packs

SIDE = (make_packs.WIDE[0] - make_packs.FULL[0]) // 2


def leaves(width: int, seed: int, tint=(200, 60, 50)) -> Image.Image:
    """Red, detailed texture at FULL height: a stand-in for a frost close-up."""
    rng = np.random.default_rng(seed)
    small = rng.random((make_packs.FULL[1] // 16, width // 16, 1))
    grain = np.asarray(tint, float) * (0.5 + small)
    return Image.fromarray(grain.clip(0, 255).astype(np.uint8)).resize(
        (width, make_packs.FULL[1]), Image.NEAREST
    )


def widened(day16: Image.Image, left: Image.Image, right: Image.Image) -> Image.Image:
    wide = Image.new("RGB", make_packs.WIDE)
    wide.paste(left, (0, 0))
    wide.paste(day16, (SIDE, 0))
    wide.paste(right, (SIDE + day16.width, 0))
    return wide


def test_sides_of_the_same_scene_match():
    day16 = leaves(make_packs.FULL[0], 1)
    assert (
        layers.wide_mismatch(widened(day16, leaves(SIDE, 2), leaves(SIDE, 3)), day16)
        == ""
    )


def test_a_different_scene_is_rejected():
    day16 = leaves(make_packs.FULL[0], 1)
    lake = leaves(SIDE, 2, tint=(40, 110, 160))
    assert "colours" in layers.wide_mismatch(widened(day16, lake, lake), day16)


def test_the_blurred_bands_handed_back_are_rejected():
    day16 = leaves(make_packs.FULL[0], 1)
    blur = leaves(SIDE, 2).filter(ImageFilter.GaussianBlur(200))
    assert layers.wide_mismatch(widened(day16, blur, blur), day16) != ""


def test_a_mirror_of_the_picture_is_rejected():
    day16 = leaves(make_packs.FULL[0], 1)
    left = ImageOps.mirror(day16.crop((0, 0, SIDE, day16.height)))
    right = ImageOps.mirror(
        day16.crop((day16.width - SIDE, 0, day16.width, day16.height))
    )
    assert "mirror" in layers.wide_mismatch(widened(day16, left, right), day16)
