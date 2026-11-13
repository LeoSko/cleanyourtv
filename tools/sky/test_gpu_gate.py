"""make_packs yields the GPU: with the OCR batch busy, no ComfyUI edit runs (FLEET-351).

tools/sky/.venv/bin/python -m pytest tools/sky/test_gpu_gate.py
"""

import sys
from pathlib import Path

from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_packs


class FakeComfy:
    def __init__(self):
        self.edits = 0

    def upload(self, _path):
        return "x.jpg"

    def edit(self, *_args):
        self.edits += 1
        raise AssertionError("an edit ran while the OCR batch held the GPU")


def test_busy_gpu_stops_every_edit(tmp_path, monkeypatch):
    monkeypatch.setattr(make_packs, "WORK", tmp_path)
    monkeypatch.setattr(make_packs, "ocr_running", lambda: True)
    monkeypatch.setattr(make_packs, "game_running", lambda: False)
    monkeypatch.setattr(make_packs, "OCR_WAIT_S", 0)
    monkeypatch.setattr(make_packs.gpu_free, "__defaults__", (0,))
    (tmp_path / "Pic").mkdir()
    image = Image.new("RGB", (64, 36), "orange")
    server = FakeComfy()
    for daylight in (False, True):
        assert make_packs.make("Pic", image, daylight, server) is None
    assert server.edits == 0


def test_free_gpu_goes_on(monkeypatch):
    monkeypatch.setattr(make_packs, "ocr_running", lambda: False)
    monkeypatch.setattr(make_packs, "game_running", lambda: False)
    assert make_packs.gpu_free(0)
