"""A new picture reaches the screens before the GPU is free (FLEET-487): the sky-quick timer publishes a quick
pack, graded on the CPU with no GPU lease, and the full pack of sky-packs later replaces it with a higher rev.

tools/sky/.venv/bin/python -m pytest tools/sky/test_quick_pack.py
"""

import json
import subprocess
import sys
import time
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_packs


def fake_run(tmp_path, monkeypatch):
    """A better job (ollama, prio 3) holds the broker, the masks are fakes that note their device, and each
    upload is recorded."""
    monkeypatch.setenv("GPU_LEASES", str(tmp_path / "leases.json"))
    monkeypatch.setenv("OLLAMA_GATE_YIELD_FILE", str(tmp_path / "yield"))
    (tmp_path / "work").mkdir()
    monkeypatch.setattr(make_packs, "WORK", tmp_path / "work")
    monkeypatch.setattr(make_packs, "QUICK", tmp_path / "work" / ".quick")
    monkeypatch.setattr(make_packs, "GPU_WAIT_S", 15)
    monkeypatch.setattr(
        make_packs, "LEASE", list(make_packs.LEASE)
    )  # main() sets the new picture's prio in it
    monkeypatch.setattr(make_packs, "pictures", lambda: {"NewPic": "https://bing/x"})
    photo = Image.fromarray(
        (np.random.default_rng(1).random((216, 384, 3)) * 255).astype(np.uint8)
    )
    monkeypatch.setattr(make_packs, "source_image", lambda pack, url, size: photo)
    devices = []

    def sky_mask(image):
        devices.append(make_packs.layers._device())
        return np.full((image.height // 4, image.width // 4), 255, np.uint8)

    monkeypatch.setattr(make_packs.layers, "sky_mask", sky_mask)
    monkeypatch.setattr(make_packs.layers, "depth_map", lambda image, sky: sky)
    monkeypatch.setattr(
        make_packs.layers, "object_matte", lambda image: np.zeros(image.size[::-1])
    )
    uploads = []

    def upload(pack, order):
        scene = json.loads((pack / "scene.json").read_text())
        uploads.append(
            (
                pack.name,
                scene["rev"],
                (pack / "wide" / "scene.json").is_file(),
                order,
                time.time(),
            )
        )
        return scene["rev"]

    monkeypatch.setattr(make_packs, "upload", upload)
    monkeypatch.setattr(sys, "argv", ["make_packs.py", "--quick"])
    real_run = subprocess.run
    broker = []

    def run(args, *rest, **kw):
        if args and args[0] == make_packs.GPU:
            broker.append(args[1])
        return real_run(args, *rest, **kw)

    monkeypatch.setattr(make_packs.subprocess, "run", run)
    return devices, uploads, broker


def test_new_picture_is_published_while_a_better_job_holds_the_gpu(
    tmp_path, monkeypatch
):
    devices, uploads, broker = fake_run(tmp_path, monkeypatch)
    ollama = [
        make_packs.GPU,
        "acquire",
        "ollama",
        "--prio",
        "3",
        "--mib",
        "14336",
        "--ttl",
        "600",
    ]
    subprocess.run(ollama, check=True)
    broker.clear()  # the patch is on the subprocess module: the line above is noted too
    start = time.time()

    make_packs.main()

    pid, rev, wide, order, at = uploads[0]
    print(
        f"quick pack published {at - start:.1f} s after the run started, the GPU held by ollama (prio 3)"
    )
    assert (pid, rev, wide, order) == ("NewPic", 2, True, ["NewPic"])
    # Not a time limit: a busy CPU makes the build itself slower than the wait (FLEET-601).
    assert "acquire" not in broker, "the quick pack does not wait for the GPU"
    assert len(uploads) == 1, "--quick builds no full pack"
    assert devices and set(devices) == {-1}, "the quick pack's masks ran on the CPU"
    quick = make_packs.QUICK / "NewPic"
    for name in make_packs.GRADE:
        assert (quick / f"{name}_4k.jpg").is_file() and (
            quick / "wide" / f"{name}_4k.jpg"
        ).is_file()
    print(
        "quick pack: day + graded dawn/dusk/blue/night, 16:9 and wide, masks on the CPU, rev 2 (1 + its wide set)"
    )


def test_the_full_pack_replaces_the_quick_one(tmp_path, monkeypatch):
    devices, uploads, _broker = fake_run(tmp_path, monkeypatch)
    quick = make_packs.quick_pack(
        "NewPic",
        make_packs.source_image(make_packs.WORK / "NewPic", "", make_packs.FULL),
    )
    make_packs.publish_scene(quick)
    quick_rev = json.loads((quick / "scene.json").read_text())["rev"]
    # The full pack with no wide set: its own rev is 1, the quick pack's is 2.
    full = make_packs.WORK / "NewPic"
    full.mkdir(parents=True, exist_ok=True)
    (full / "scene.json").write_text(
        json.dumps({"id": "NewPic", "rev": 1, "horizon": 0.5})
    )

    make_packs.publish_scene(full)

    rev = json.loads((full / "scene.json").read_text())["rev"]
    print(
        f"quick pack rev {quick_rev}, full pack rev {rev}: the screens load the full pack"
    )
    assert rev > quick_rev
