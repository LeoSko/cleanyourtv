"""An edit that paints another scene (FLEET-413), or a sun at dawn or dusk (FLEET-354), is not a time-of-day
variant: the pack gets the graded photo.

tools/sky/.venv/bin/python -m pytest tools/sky/test_scene_gate.py
"""

import io
import sys
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import edits
import make_packs


class Editor:
    """Stands in for ComfyUI: each edit hands back the day picture, so ECC passes."""

    def __init__(self, day: Image.Image):
        self.day = day
        self.edits = 0

    def free(self):
        pass

    def edit(self, *_args) -> bytes:
        self.edits += 1
        buf = io.BytesIO()
        self.day.save(buf, "PNG")
        return buf.getvalue()


def run(tmp_path, monkeypatch, same: bool, sun: bool = False):
    ramp = np.linspace(40, 220, 96, dtype=np.float32)
    day = Image.fromarray(
        np.stack([np.tile(ramp, (54, 1))] * 3, axis=2).astype(np.uint8)
    )
    monkeypatch.setattr(make_packs, "gpu_yield", lambda: False)
    monkeypatch.setattr(edits, "same_scene", lambda _day, _variant: same)
    monkeypatch.setattr(edits, "shows_sun", lambda _variant: sun)
    monkeypatch.setattr(make_packs.layers, "align", lambda edited, _day: (edited, 1.0))
    sky = np.full((54, 96), 255, np.uint8)
    monkeypatch.setattr(make_packs.layers, "sky_mask", lambda _image: sky)
    monkeypatch.setattr(make_packs.layers, "depth_map", lambda _image, _sky: sky)
    monkeypatch.setattr(
        make_packs.layers, "object_matte", lambda image: np.zeros(image.size[::-1])
    )
    server = Editor(day)
    make_packs.finish(tmp_path, day, "day.jpg", server)
    return np.asarray(day, np.float32), server


def test_an_edit_with_another_scene_gives_the_graded_photo(tmp_path, monkeypatch):
    day, server = run(tmp_path, monkeypatch, same=False)
    assert server.edits == make_packs.TRIES * len(make_packs.GRADE)
    night = np.asarray(Image.open(tmp_path / "night_4k.jpg"), np.float32)
    graded = day * make_packs.GRADE["night"]
    assert np.abs(night - graded).mean() < 12


def test_an_edit_with_the_same_scene_is_kept_at_the_first_seed(tmp_path, monkeypatch):
    day, server = run(tmp_path, monkeypatch, same=True)
    assert server.edits == len(make_packs.GRADE)
    night = np.asarray(Image.open(tmp_path / "night_4k.jpg"), np.float32)
    assert np.abs(night - day).mean() < 12


def test_a_dawn_or_dusk_edit_that_paints_a_sun_gives_the_graded_photo(
    tmp_path, monkeypatch
):
    day, server = run(tmp_path, monkeypatch, same=True, sun=True)
    sunless = len(make_packs.SUNLESS)
    assert server.edits == make_packs.TRIES * sunless + len(make_packs.GRADE) - sunless
    dusk = np.asarray(Image.open(tmp_path / "dusk_4k.jpg"), np.float32)
    assert np.abs(dusk - day * make_packs.GRADE["dusk"]).mean() < 12
    night = np.asarray(Image.open(tmp_path / "night_4k.jpg"), np.float32)
    assert np.abs(night - day).mean() < 12, "a night edit is not asked about the sun"


def test_megaptera_edits_with_another_scene_are_rejected(monkeypatch):
    """Megaptera's dawn (0.482), dusk (0.454) and night (0.365) edits showed another scene; the vision model
    passed the dusk. Under MIN_ECC no seed gives an edit and none asks the vision model; over it the vision
    model's 'different' still rejects each seed."""
    day = np.zeros((54, 96, 3), np.uint8)
    for score, same, questions in (
        (0.482, True, 0),
        (0.454, True, 0),
        (0.365, True, 0),
        (0.6, False, edits.TRIES),
    ):
        asked = []
        monkeypatch.setattr(
            edits, "same_scene", lambda _day, _variant: asked.append(1) or same
        )
        monkeypatch.setattr(edits, "shows_sun", lambda _variant: False)
        monkeypatch.setattr(edits.layers, "align", lambda edited, _day: (edited, score))
        server = Editor(Image.fromarray(day))
        assert edits.best_edit(server, "", "", 1, day) is None
        assert server.edits == edits.TRIES
        assert len(asked) == questions
