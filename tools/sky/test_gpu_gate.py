"""make_packs takes the GPU from the broker (FLEET-353): a better job's lease stops every edit.

tools/sky/.venv/bin/python -m pytest tools/sky/test_gpu_gate.py
"""

import subprocess
import sys
from pathlib import Path

import pytest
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
        raise AssertionError("an edit ran while a better job asked for the GPU")


@pytest.fixture
def broker(tmp_path, monkeypatch):
    """The real broker on a lease file of this test, with no game."""
    monkeypatch.setenv("GPU_LEASES", str(tmp_path / "leases.json"))
    monkeypatch.setenv("OLLAMA_GATE_YIELD_FILE", str(tmp_path / "yield"))
    return tmp_path


def test_better_job_stops_every_edit(broker, monkeypatch):
    monkeypatch.setattr(make_packs, "WORK", broker)
    ocr = [
        make_packs.GPU,
        "acquire",
        "uocr",
        "--prio",
        "4",
        "--mib",
        "9216",
        "--ttl",
        "60",
    ]
    subprocess.run(ocr, check=True)
    (broker / "Pic").mkdir()
    image = Image.new("RGB", (64, 36), "orange")
    server = FakeComfy()
    for daylight in (False, True):
        assert make_packs.make("Pic", image, daylight, server) is None
    assert server.edits == 0


def test_free_gpu_goes_on(broker):
    assert not make_packs.gpu_yield()


def test_game_stops_it(broker):
    (broker / "yield").write_text("game: E:\\Games\\fake.exe")
    assert make_packs.gpu_yield()


def test_new_picture_goes_ahead_of_the_kizforge_batch(broker, monkeypatch):
    kizforge = [
        make_packs.GPU,
        "acquire",
        "kizforge",
        "--prio",
        "5",
        "--mib",
        "12000",
        "--ttl",
        "60",
    ]
    subprocess.run(kizforge, check=True)
    assert make_packs.gpu_yield()
    lease = list(make_packs.LEASE)
    lease[2] = make_packs.NEW_PICTURE_PRIO
    monkeypatch.setattr(make_packs, "LEASE", lease)
    assert not make_packs.gpu_yield()
