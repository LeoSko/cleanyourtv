"""A pack with no widening gets a wide set from the band of its 16:9 set, upscaled to WIDE (FLEET-392).

tools/sky/.venv/bin/python -m pytest tools/sky/test_band_wide.py
"""

import io
import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_packs


class Upscaler:
    """Stands in for ComfyUI: upscale returns the uploaded picture resized to the size asked for."""

    def __init__(self):
        self.sizes = []

    def upload(self, image: Path) -> str:
        self.picture = Image.open(image).copy()
        return image.name

    def upscale(self, _uploaded: str, size: tuple[int, int]) -> bytes:
        self.sizes.append((self.picture.size, size))
        buf = io.BytesIO()
        self.picture.resize(size).save(buf, "PNG")
        return buf.getvalue()


def test_a_pack_with_no_widening_gets_the_upscaled_band(tmp_path, monkeypatch):
    monkeypatch.setattr(make_packs, "WORK", tmp_path)
    monkeypatch.setattr(make_packs, "WIDE", (768, 216))
    monkeypatch.setattr(make_packs, "gpu_yield", lambda: False)
    sky = np.full((54, 192), 255, np.uint8)
    monkeypatch.setattr(make_packs.layers, "sky_mask", lambda _image: sky)
    monkeypatch.setattr(make_packs.layers, "depth_map", lambda _image, _sky: sky)
    pack = tmp_path / "Owls"
    pack.mkdir()
    for i, name in enumerate(make_packs.VARIANTS):
        # Rows mark where they came from: the band is rows 54-161 of 216.
        rows = np.repeat(np.arange(216, dtype=np.uint8)[:, None], 384, 1) + i
        Image.fromarray(np.dstack([rows] * 3)).save(
            pack / f"{name}_4k.jpg", quality=100
        )
    server = Upscaler()

    assert make_packs.band_wide("Owls", server) == pack / "wide"

    assert server.sizes == [((384, 108), (768, 216))] * len(make_packs.VARIANTS)
    for i, name in enumerate(make_packs.VARIANTS):
        wide = np.asarray(
            Image.open(pack / "wide" / f"{name}_4k.jpg").convert("L"), float
        )
        assert wide.shape == (216, 768)
        assert (
            abs(wide[0].mean() - (54 + i)) < 3 and abs(wide[-1].mean() - (161 + i)) < 3
        )
    assert json.loads((pack / "wide" / "scene.json").read_text())["id"] == "wide"
