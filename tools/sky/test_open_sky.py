"""Snow is not sky: on a snow picture only the open sky counts (FLEET-597, FLEET-600, FLEET-622).
No head or beak of a body takes the sky's depth 0 (FLEET-597).

tools/sky/.venv/bin/python -m pytest tools/sky/test_open_sky.py
"""

import sys
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import layers

SKY_BLUE = (190, 205, 230)


def picture(
    *dark: tuple[slice, slice], white: tuple[slice, slice] | None = None
) -> Image.Image:
    """A 60x40 picture of pale sky, black where dark says and white where white says."""
    rgb = np.empty((40, 60, 3), np.uint8)
    rgb[:] = SKY_BLUE
    for region in dark:
        rgb[region] = 0
    if white:
        rgb[white] = 255
    return Image.fromarray(rgb)


def depth(monkeypatch, rel: np.ndarray) -> None:
    monkeypatch.setattr(layers, "relative_depth", lambda _day: rel)


def test_sky_under_land_is_land(monkeypatch):
    sky = np.full((40, 60), 255, np.uint8)
    sky[10:20, :40] = 0  # penguins' heads and the land: sky above, a white belly below
    sky[0, 20] = 0  # a speck of land in the sky holds back no sky
    rel = np.full((40, 60), 0.11, np.float32)
    rel[10:, :40] = 0.8  # the heads and the bellies under them are near
    depth(monkeypatch, rel)

    out = layers.open_sky(
        sky,
        picture((slice(10, 20), slice(0, 40)), white=(slice(20, None), slice(0, 40))),
    )

    assert out[1:10, :40].all() and not out[20:, :40].any()
    assert out[:, 46:].all()


def test_near_rim_read_as_sky_is_land(monkeypatch):
    """The segmenter reads the dark rim of a wing as sky; the depth model puts it near (FLEET-600)."""
    sky = np.full((40, 60), 255, np.uint8)
    sky[10:, 30:] = 0  # the body
    rel = np.full((40, 60), 0.11, np.float32)
    rel[10:, 22:] = 0.76  # body and wing, as the depth model sees them
    depth(monkeypatch, rel)

    out = layers.open_sky(sky, picture((slice(10, None), slice(22, None))))

    assert not out[10:, 22:].any()
    assert out[:10].all() and out[:, :15].all()


def test_sky_under_a_beak_stays_sky(monkeypatch):
    """A column under an overhang is not land: cut there, it was a block of land tint in the sky (FLEET-622)."""
    sky = np.full((40, 60), 255, np.uint8)
    sky[10:, 10:20] = 0  # the head and body
    sky[10:12, 20:30] = 0  # a thin beak, sky under it
    rel = np.where(sky == 0, 0.8, 0.11).astype(np.float32)
    depth(monkeypatch, rel)

    out = layers.open_sky(
        sky, picture((slice(10, None), slice(10, 20)), (slice(10, 12), slice(20, 30)))
    )

    assert out[14:, 22:30].all()
    assert not out[10:, 10:20].any() and not out[10:12, 20:30].any()


def test_sky_coloured_rim_of_the_depth_edge_is_sky(monkeypatch):
    """The depth model's edge lies two pixels outside the head; those pixels have the sky's colour (FLEET-622)."""
    sky = np.full((40, 60), 255, np.uint8)
    sky[20:, 20:40] = 0
    rel = np.full((40, 60), 0.11, np.float32)
    rel[18:, 18:42] = 0.8  # the head, and a rim of two pixels round it
    depth(monkeypatch, rel)

    out = layers.open_sky(sky, picture((slice(20, None), slice(20, 40))))

    assert out[18:20, 18:42].all() and out[25:, 18:20].all() and out[25:, 40:42].all()
    assert not out[21:, 21:39].any()


def test_a_head_read_as_sky_keeps_its_depth(monkeypatch):
    """A head the segmenter half reads as sky keeps the body's depth: the cut below the first land row (its
    median over 15 columns) left that sky, depth 0 through head and beak, and the head stayed behind (FLEET-597)."""
    sky = np.full((40, 60), 255, np.uint8)
    sky[30:] = 0  # the snow field
    sky[20:, 15:45] = 0  # the body
    sky[14:20, 28:33] = 0  # a head five columns wide; its top read as sky
    rel = np.full((40, 60), 0.11, np.float32)
    rel[30:] = np.linspace(0.5, 0.7, 10)[:, None]
    rel[20:, 15:45] = 0.8
    rel[8:20, 28:33] = 0.78
    depth(monkeypatch, rel)
    day = picture(
        (slice(20, None), slice(15, 45)),
        (slice(8, 20), slice(28, 33)),
        white=(slice(30, None), slice(0, 15)),
    )

    open_ = layers.open_sky(sky, day)
    out = layers.flat_bodies(layers.depth_map(day, open_), open_)

    assert (out[8:, 28:33] > 0).all()
    assert (out[:8] == 0).all() and (out[:20, :20] == 0).all()
