#!/usr/bin/env python3
"""Makes and publishes the live-sky packs for the Bing pictures the launcher can show (docs/live-sky.md).

Run on the home PC (hourly timer; a picture already done is skipped):
    tools/sky/.venv/bin/python tools/sky/make_packs.py            # all new pictures, then upload
    tools/sky/.venv/bin/python tools/sky/make_packs.py --only BrownSloth --no-upload
It yields to games: with a game running (ollama-gate's yield file) it stops before the next edit. It waits
out tg-intel's OCR batch (up to 30 min), which holds the VRAM ComfyUI needs.
"""

import argparse
import base64
import io
import json
import os
import shlex
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import comfy
import layers

ARCHIVE = "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&idx=0&mkt=en-US"
WORK = Path(os.getenv("SKY_WORK_DIR", Path.home() / ".cache/cleanyourtv-sky"))
HOST = os.getenv("TV_PUBLISH_HOST", "root@80.241.209.41")
REMOTE = os.getenv("TV_PUBLISH_DIR", "/opt/tg-intel/data/tv") + "/sky"
OLLAMA = os.getenv("OLLAMA_URL", "http://localhost:11434")
VISION = os.getenv("SKY_VISION_MODEL", "huihui_ai/qwen3-vl-abliterated:8b-instruct")
YIELD = (
    Path(os.getenv("XDG_RUNTIME_DIR", f"/run/user/{os.getuid()}")) / "ollama-gate.yield"
)
FULL = (3840, 2160)
SCREEN = (1920, 1080)
EDIT_MEGAPIXELS = 8.0
# An edit that re-frames the scene ghosts in the blend; the night's own ECC sits near 0.55-0.6.
MIN_ECC = 0.45
TRIES = 3
# An OCR batch takes about 15 minutes; a longer one leaves the picture for the next hourly run.
OCR_WAIT_S = 30 * 60
VARIANTS = ("day", *comfy.PROMPTS)


def picture_id(urlbase: str) -> str:
    """The launcher's DailyWallpaper.id: "/th?id=OHR.BrownSloth_EN-US6816754257" to "BrownSloth"."""
    name = urlbase.split("OHR.", 1)[-1]
    return name.split("_", 1)[0]


def pictures() -> dict[str, str]:
    with urllib.request.urlopen(ARCHIVE, timeout=30) as r:
        images = json.loads(r.read())["images"]
    return {
        picture_id(i["urlbase"]): "https://www.bing.com" + i["urlbase"] + "_UHD.jpg"
        for i in images
    }


def game_running() -> bool:
    try:
        return YIELD.read_text().startswith("game:")
    except OSError:
        return False


def ocr_running() -> bool:
    """tg-intel's OCR batch (uocr-sgl, an sglang server) holds most of the VRAM while it runs."""
    for comm in Path("/proc").glob("[0-9]*/cmdline"):
        try:
            if comm.read_bytes().startswith(b"sglang::scheduler"):
                return True
        except OSError:
            continue
    return False


def gpu_free(wait_s: int = OCR_WAIT_S) -> bool:
    """False with a game running; an OCR batch is waited out for up to wait_s."""
    deadline = time.time() + wait_s
    told = False
    while not game_running():
        if not ocr_running():
            return True
        if not told:
            print(
                f"OCR batch holds the GPU, waiting up to {wait_s // 60} min", flush=True
            )
            told = True
        if time.time() > deadline:
            print("OCR batch still runs, the GPU stays busy", flush=True)
            return False
        time.sleep(30)
    print("a game runs", flush=True)
    return False


def crop_16_9(image: Image.Image) -> Image.Image:
    w, h = image.size
    cw, ch = min(w, h * 16 // 9), min(h, w * 9 // 16)
    left, top = (w - cw) // 2, (h - ch) // 2
    return image.crop((left, top, left + cw, top + ch)).resize(FULL, Image.LANCZOS)


def save_jpg(pack: Path, name: str, rgb: np.ndarray):
    image = Image.fromarray(rgb)
    image.save(pack / f"{name}_4k.jpg", quality=90)
    image.resize(SCREEN, Image.LANCZOS).save(pack / f"{name}.jpg", quality=88)


def source_image(pid: str, url: str) -> Image.Image:
    """The Bing picture, downloaded once into WORK/<pid>, cropped to 16:9 at FULL size."""
    pack = WORK / pid
    pack.mkdir(parents=True, exist_ok=True)
    source = pack / "source.jpg"
    if not source.is_file():
        urllib.request.urlretrieve(url, source)
    return crop_16_9(Image.open(source).convert("RGB"))


def in_daylight(image: Image.Image) -> bool:
    """Whether the photo shows full day, by the local vision model; a sunrise photo would look early all day."""
    small = image.copy()
    small.thumbnail((512, 512))
    buf = io.BytesIO()
    small.save(buf, "JPEG", quality=85)
    question = (
        "When was this photo taken? Look at the light in the sky and on the land. Answer with one word:"
        " day (sun well above the horizon, daylight), sunrise, sunset, twilight (blue hour), or night."
    )
    body = {
        "model": VISION,
        "stream": False,
        "keep_alive": 0,
        "options": {"temperature": 0, "num_predict": 8},
        "messages": [
            {
                "role": "user",
                "content": question,
                "images": [base64.b64encode(buf.getvalue()).decode()],
            }
        ],
    }
    request = urllib.request.Request(
        f"{OLLAMA}/api/chat",
        json.dumps(body).encode(),
        {"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=900) as r:
        answer = json.loads(r.read())["message"]["content"].strip().lower()
    return answer.startswith("day")


def make(
    pid: str, day_image: Image.Image, daylight: bool, server: comfy.Comfy
) -> Path | None:
    """Builds WORK/<pid>; None when a game started and the picture waits for the next run.

    The day variant is the photo itself when it shows full day, else an edit of it to midday light.
    """
    pack = WORK / pid
    day = np.asarray(day_image)
    edit_input = pack / f"{pid}_edit.jpg"
    day_image.save(edit_input, quality=95)
    uploaded = server.upload(edit_input)
    if not (pack / "day.jpg").is_file():
        if daylight:
            save_jpg(pack, "day", day)
        elif not gpu_free():
            return None
        else:
            aligned, score = best_edit(server, uploaded, comfy.DAYLIGHT, 0, day)
            print(f"{pid}: daylight aligned, ECC {score:.3f}", flush=True)
            save_jpg(pack, "day", aligned)
    for seed, (name, prompt) in enumerate(comfy.PROMPTS.items(), start=1):
        if (pack / f"{name}.jpg").is_file():
            continue
        if not gpu_free():
            print(f"{pid}: a game or OCR holds the GPU, {name} waits", flush=True)
            return None
        aligned, score = best_edit(server, uploaded, prompt, seed, day)
        print(f"{pid}: {name} aligned, ECC {score:.3f}", flush=True)
        save_jpg(pack, name, aligned)
    sky = layers.sky_mask(day_image)
    Image.fromarray(sky).save(pack / "sky.png")
    Image.fromarray(layers.depth_map(day_image, sky)).save(pack / "depth.png")
    old = pack / "scene.json"
    rev = json.loads(old.read_text())["rev"] + 1 if old.is_file() else 1
    old.write_text(
        json.dumps({"id": pid, "rev": rev, "horizon": round(layers.horizon(sky), 4)})
    )
    return pack


def best_edit(
    server: comfy.Comfy, uploaded: str, prompt: str, seed: int, day: np.ndarray
):
    """The edit that keeps the framing best: up to TRIES seeds, stopping at the first with ECC >= MIN_ECC."""
    best = None
    for attempt in range(TRIES):
        edited = np.asarray(
            Image.open(
                io.BytesIO(
                    server.edit(uploaded, prompt, seed + 10 * attempt, EDIT_MEGAPIXELS)
                )
            ).convert("RGB")
        )
        aligned, score = layers.align(edited, day)
        if best is None or score > best[1]:
            best = (aligned, score)
        if score >= MIN_ECC:
            break
    return best


def upload(pack: Path, newest_first: list[str]):
    """Copies the pack into a temp directory on contabo, renames it into place and lists it in index.json.

    index.json "order" lists the packs by Bing's days, newest first: the screens start a new day on order[0]
    and Next walks the list (tg-intel dash_tv.sky_next).
    """
    pid = pack.name
    files = [
        p
        for p in pack.iterdir()
        if p.name in {"scene.json", "sky.png", "depth.png"}
        or p.stem.split("_")[0] in comfy.PROMPTS.keys() | {"day"}
    ]
    tmp = f"{REMOTE}/.{pid}.part"
    subprocess.run(["ssh", HOST, f"rm -rf {tmp} && mkdir -p {tmp}"], check=True)
    subprocess.run(["scp", "-q", *map(str, files), f"{HOST}:{tmp}/"], check=True)
    rev = json.loads((pack / "scene.json").read_text())["rev"]
    script = (
        "import json, os, shutil, sys\n"
        "root, pid, rev, bing = sys.argv[1], sys.argv[2], int(sys.argv[3]), json.loads(sys.argv[4])\n"
        "shutil.rmtree(f'{root}/{pid}', ignore_errors=True)\n"
        "os.rename(f'{root}/.{pid}.part', f'{root}/{pid}')\n"
        "path = f'{root}/index.json'\n"
        "index = json.load(open(path)) if os.path.exists(path) else {'packs': {}}\n"
        "index['packs'][pid] = rev\n"
        "old = [p for p in index.get('order', []) if p not in bing]\n"
        "index['order'] = [p for p in bing + old if p in index['packs']]\n"
        "open(path + '.tmp', 'w').write(json.dumps(index))\n"
        "os.replace(path + '.tmp', path)\n"
    )
    subprocess.run(
        [
            "ssh",
            HOST,
            "python3",
            "-",
            REMOTE,
            pid,
            str(rev),
            shlex.quote(json.dumps(newest_first)),
        ],
        input=script,
        text=True,
        check=True,
    )
    print(f"{pid}: published rev {rev}", flush=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--only", help="one picture id")
    ap.add_argument("--no-upload", action="store_true")
    args = ap.parse_args()
    bing = pictures()
    todo = {pid: url for pid, url in bing.items() if args.only in (None, pid)}
    todo = {
        pid: url
        for pid, url in todo.items()
        if args.only
        or not all((WORK / pid / f"{v}.jpg").is_file() for v in VARIANTS)
        or not (WORK / pid / "scene.json").is_file()
    }
    if not todo or not gpu_free():
        return
    # The vision model runs before ComfyUI starts: both do not fit in VRAM at once.
    images = {pid: source_image(pid, url) for pid, url in todo.items()}
    daylight = {
        pid: (WORK / pid / "day.jpg").is_file() or in_daylight(image)
        for pid, image in images.items()
    }
    if not gpu_free():
        return
    with comfy.Comfy() as server:
        for pid, image in images.items():
            pack = make(pid, image, daylight[pid], server)
            if pack is None:
                return
            if not args.no_upload:
                upload(pack, list(bing))


if __name__ == "__main__":
    main()
