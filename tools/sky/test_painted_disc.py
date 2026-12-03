"""An edit that paints a disc in the sky, a moon or a sun, is no variant at any time of day (FLEET-682).
The pictures are the live variants at 480 px wide: Megaptera's blue edit painted a green disc, the others
hold the cloud blobs that came closest to one. They are Bing photos and AI edits of them, so they stay out of
this public repo: SKY_TESTDATA (default ~/.cache/cleanyourtv-testdata/sky); the test skips without them.

tools/sky/.venv/bin/python -m pytest tools/sky/test_painted_disc.py
"""

import os
import sys
from pathlib import Path

import numpy as np
import pytest
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import edits
from test_scene_gate import Editor

DATA = Path(os.environ.get("SKY_TESTDATA", Path.home() / ".cache/cleanyourtv-testdata/sky"))
pytestmark = pytest.mark.skipif(not (DATA / "Megaptera/blue.jpg").exists(), reason=f"no test pictures in {DATA}")
GOOD = [
    ("QuiraingSkye", "blue"),
    ("QuiraingSkye", "dawn"),
    ("QuiraingSkye", "night"),
    ("TrianaSpain", "blue"),
    ("BlueHK", "night"),
    ("NorthWindowWide", "blue"),
]


def rgb(pack: str, name: str) -> np.ndarray:
    return np.asarray(Image.open(DATA / pack / f"{name}.jpg").convert("RGB"))


def test_megaptera_blue_shows_a_painted_disc():
    assert edits.painted_disc(rgb("Megaptera", "day"), rgb("Megaptera", "blue"))


@pytest.mark.parametrize(("pack", "name"), GOOD)
def test_clouds_are_no_painted_disc(pack, name):
    assert not edits.painted_disc(rgb(pack, "day"), rgb(pack, name))


def test_the_gate_rejects_megaptera_blue_at_each_seed(monkeypatch):
    """A blue edit is not asked about a sun; the disc check alone rejects it, before the vision model."""
    day = rgb("Megaptera", "day")
    asked = []
    monkeypatch.setattr(edits, "same_scene", lambda _day, _variant: asked.append(1) or True)
    monkeypatch.setattr(edits, "shows_sun", lambda _variant: False)
    monkeypatch.setattr(edits.layers, "align", lambda edited, _day: (edited, 1.0))
    server = Editor(Image.open(DATA / "Megaptera" / "blue.jpg"))
    assert edits.best_edit(server, "", "", 1, day) is None
    assert server.edits == edits.TRIES
    assert not asked
