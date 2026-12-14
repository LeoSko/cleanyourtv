"""A picture without sky is a still pack: each variant is the photo in the light of its time (FLEET-371).

tools/sky/.venv/bin/python -m pytest tools/sky/test_still_pack.py
"""

import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_packs
from fake_masks import masks


def test_a_still_pack_gets_graded_variants_of_the_photo(tmp_path, monkeypatch):
    rng = np.random.default_rng(1)
    noise = (rng.random((27, 48, 3)) * 255).astype(np.uint8)
    day = Image.fromarray(noise).resize((384, 216), Image.BILINEAR)
    no_sky = np.zeros((54, 96), np.uint8)
    masks(monkeypatch, lambda _image: no_sky)
    for name in make_packs.GRADE:
        Image.new("RGB", day.size, "red").save(tmp_path / f"{name}.jpg")

    make_packs.finish(tmp_path, day, "", None)

    assert json.loads((tmp_path / "scene.json").read_text())["still"]
    photo = np.asarray(day, float)
    for name, gain in make_packs.GRADE.items():
        variant = np.asarray(Image.open(tmp_path / f"{name}_4k.jpg"), float)
        assert np.allclose(variant.mean((0, 1)) / photo.mean((0, 1)), gain, atol=0.03)
        assert np.corrcoef(variant.mean(-1).ravel(), photo.mean(-1).ravel())[0, 1] > 0.9
    night = np.asarray(Image.open(tmp_path / "night_4k.jpg"), float).mean()
    assert night < 0.6 * photo.mean()


def test_the_still_decision_holds_when_a_later_mask_reads_over_the_line(
    tmp_path, monkeypatch
):
    # FLEET-372: DiwaliLamps read under 2 % sky on one run and over it on the next
    day = Image.new("RGB", (384, 216), "gray")
    skies = iter([np.zeros((54, 96), np.uint8), np.full((54, 96), 255, np.uint8)])
    masks(monkeypatch, lambda _image: next(skies))
    make_packs.finish(tmp_path, day, "", None)
    first = json.loads((tmp_path / "scene.json").read_text())
    make_packs.finish(
        tmp_path, day, "", None
    )  # server None: an AI edit would fail here
    second = json.loads((tmp_path / "scene.json").read_text())
    assert (first["still"], second["still"], second["rev"]) == (True, True, 2), (
        first,
        second,
    )


def test_a_pack_with_sky_records_that_it_is_not_still(tmp_path, monkeypatch):
    day = Image.new("RGB", (384, 216), "gray")
    for name in make_packs.GRADE:
        Image.new("RGB", day.size, "red").save(tmp_path / f"{name}.jpg")
    masks(monkeypatch, lambda _image: np.full((54, 96), 255, np.uint8))
    make_packs.finish(tmp_path, day, "", None)
    assert json.loads((tmp_path / "scene.json").read_text())["still"] is False


def test_a_photo_from_above_moves_as_one_piece_and_is_asked_once(tmp_path, monkeypatch):
    # SKY-78: the depth model drew a slope and a ridge on the sea of a drone photo, and it moved like rubber
    day = Image.new("RGB", (384, 216), "gray")
    masks(monkeypatch, lambda _image: np.zeros((54, 96), np.uint8))
    ramp = np.tile(np.linspace(20, 230, 54, dtype=np.uint8)[:, None], (1, 96))
    monkeypatch.setattr(make_packs.layers, "depth_map", lambda _image, _sky: ramp)
    asked = []
    monkeypatch.setattr(
        make_packs, "from_above", lambda _image: asked.append(1) or True
    )
    make_packs.finish(tmp_path, day, "", object())
    make_packs.finish(tmp_path, day, "", object())
    depth = np.asarray(Image.open(tmp_path / "depth.png"))
    assert (depth == make_packs.FLAT_DEPTH).all()
    assert json.loads((tmp_path / "scene.json").read_text())["flat"] is True
    assert len(asked) == 1
