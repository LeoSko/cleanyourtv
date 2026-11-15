#!/usr/bin/env python3
"""Makes and publishes the live-sky packs for the Bing pictures the launcher can show (docs/live-sky.md).

Run on the home PC (hourly timer; a picture already done is skipped):
    tools/sky/.venv/bin/python tools/sky/make_packs.py            # all new pictures, then upload
    tools/sky/.venv/bin/python tools/sky/make_packs.py --only BrownSloth --no-upload
It takes the GPU from the home-pc broker (~/.local/bin/gpu) last: it waits up to 30 min for its turn,
and with a game or a better job asking it stops before the next edit.
"""

import argparse
import base64
import io
import json
import os
import shlex
import subprocess
import sys
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter, ImageOps

sys.path.insert(0, str(Path(__file__).resolve().parent))
import comfy
import layers

ARCHIVE = "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&idx=0&mkt=en-US"
WORK = Path(os.getenv("SKY_WORK_DIR", Path.home() / ".cache/cleanyourtv-sky"))
HOST = os.getenv("TV_PUBLISH_HOST", "root@80.241.209.41")
REMOTE = os.getenv("TV_PUBLISH_DIR", "/opt/tg-intel/data/tv") + "/sky"
OLLAMA = os.getenv("OLLAMA_URL", "http://localhost:11434")
VISION = os.getenv("SKY_VISION_MODEL", "huihui_ai/qwen3-vl-abliterated:8b-instruct")
# The home-pc GPU broker (FLEET-353): the sky packs take the GPU last (priority 6), for ComfyUI's edit
# model and the vision model before it.
GPU = os.getenv("GPU_BROKER", str(Path.home() / ".local/bin/gpu"))
LEASE = ["sky", "--prio", "6", "--mib", "14000"]
FULL = (3840, 2160)
# Two 4K screens side by side (the PCs): the wide pack in <pid>/wide.
WIDE = (7680, 2160)
EDIT_MEGAPIXELS = 8.0
# The wide outpaint runs smaller: at 8 MP the edit hands the blurred side bands back as they came.
OUTPAINT_MEGAPIXELS = 1.5
# An edit that re-frames the scene ghosts in the blend; the night's own ECC sits near 0.55-0.6.
MIN_ECC = 0.45
# Under this share of sky (a close-up, an indoor scene) a picture is a still pack: the AI time-of-day edits
# and the widening invent a sky and a scene that are not there, so every variant is the photo itself.
MIN_SKY = 0.02
TRIES = 3
# A better job's turn: an OCR batch takes about 15 minutes; a longer one leaves the pictures for the
# next hourly run.
GPU_WAIT_S = 30 * 60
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


def gpu_yield() -> bool:
    """True when a game or a better GPU job asks for the GPU: the picture waits for the next run."""
    return subprocess.run([GPU, "yield", *LEASE], check=False).returncode == 0


def crop_16_9(image: Image.Image) -> Image.Image:
    w, h = image.size
    cw, ch = min(w, h * 16 // 9), min(h, w * 9 // 16)
    left, top = (w - cw) // 2, (h - ch) // 2
    return image.crop((left, top, left + cw, top + ch)).resize(FULL, Image.LANCZOS)


def save_jpg(pack: Path, name: str, rgb: np.ndarray):
    """name_4k.jpg at full size, and name.jpg at half size for a 1080p screen."""
    image = Image.fromarray(rgb)
    image.save(pack / f"{name}_4k.jpg", quality=90)
    half = (image.width // 2, image.height // 2)
    image.resize(half, Image.LANCZOS).save(pack / f"{name}.jpg", quality=88)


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
    """Builds WORK/<pid>; None when the GPU must yield and the picture waits for the next run.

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
        elif gpu_yield():
            return None
        else:
            # The edit sometimes keeps the low warm light: the vision model rates it, and a new seed retries.
            for attempt in range(TRIES):
                aligned, score = best_edit(
                    server, uploaded, comfy.DAYLIGHT, 100 * attempt, day
                )
                ok = in_daylight(Image.fromarray(aligned))
                print(
                    f"{pid}: daylight aligned, ECC {score:.3f}, day: {ok}", flush=True
                )
                if ok:
                    break
            save_jpg(pack, "day", aligned)
    return finish(pack, day_image, uploaded, server)


def make_wide(pid: str, server: comfy.Comfy) -> Path | None:
    """Builds WORK/<pid>/wide, the pack at WIDE: the day picture widened by an AI edit, its centre the 16:9
    day picture itself, then the same variants and masks. None when a game or a better job takes the GPU."""
    pack = WORK / pid / "wide"
    pack.mkdir(exist_ok=True)
    day16 = Image.open(WORK / pid / "day_4k.jpg").convert("RGB")
    left = (WIDE[0] - day16.width) // 2
    if not (pack / "day.jpg").is_file():
        if gpu_yield():
            return None
        canvas = Image.new("RGB", WIDE)
        for x, band in (
            (0, day16.crop((0, 0, left, day16.height))),
            (
                left + day16.width,
                day16.crop((day16.width - left, 0, day16.width, day16.height)),
            ),
        ):
            canvas.paste(
                ImageOps.mirror(band).filter(ImageFilter.GaussianBlur(200)), (x, 0)
            )
        canvas.paste(day16, (left, 0))
        canvas.save(pack / f"{pid}_outpaint.jpg", quality=95)
        uploaded = server.upload(pack / f"{pid}_outpaint.jpg")
        edited = Image.open(
            io.BytesIO(
                server.edit(uploaded, comfy.OUTPAINT, 2, OUTPAINT_MEGAPIXELS, WIDE)
            )
        ).convert("RGB")
        # The edit moves the scene a little: aligned, the original in the middle lands on its own copy.
        wide = Image.fromarray(layers.align(np.asarray(edited), np.asarray(canvas))[0])
        # The middle stays the sharp original; a soft edge 160 px wide hides the join.
        edge = Image.linear_gradient("L").rotate(90).resize((160, WIDE[1]))
        mask = Image.new("L", day16.size, 255)
        mask.paste(edge, (0, 0))
        mask.paste(edge.transpose(Image.FLIP_LEFT_RIGHT), (day16.width - 160, 0))
        wide.paste(day16, (left, 0), mask)
        save_jpg(pack, "day", np.asarray(wide))
        print(f"{pid}: wide day painted", flush=True)
    day_image = Image.open(pack / "day_4k.jpg").convert("RGB")
    day_image.save(pack / f"{pid}_edit.jpg", quality=95)
    return finish(pack, day_image, server.upload(pack / f"{pid}_edit.jpg"), server)


def finish(
    pack: Path, day_image: Image.Image, uploaded: str, server: comfy.Comfy
) -> Path | None:
    """The time-of-day variants of the pack's day picture, its sky mask, depth map and scene.json."""
    day = np.asarray(day_image)
    sky = layers.sky_mask(day_image)
    still = float(sky.mean()) / 255 < MIN_SKY
    for seed, (name, prompt) in enumerate(comfy.PROMPTS.items(), start=1):
        if (pack / f"{name}.jpg").is_file():
            continue
        if still:
            save_jpg(pack, name, day)
            continue
        if gpu_yield():
            print(f"{pack}: {name} waits for the next run", flush=True)
            return None
        aligned, score = best_edit(server, uploaded, prompt, seed, day)
        print(f"{pack}: {name} aligned, ECC {score:.3f}", flush=True)
        save_jpg(pack, name, aligned)
    Image.fromarray(sky).save(pack / "sky.png")
    Image.fromarray(layers.depth_map(day_image, sky)).save(pack / "depth.png")
    old = pack / "scene.json"
    rev = json.loads(old.read_text())["rev"] + 1 if old.is_file() else 1
    old.write_text(
        json.dumps(
            {"id": pack.name, "rev": rev, "horizon": round(layers.horizon(sky), 4)}
            | ({"still": True} if still else {})
        )
    )
    return pack


def best_edit(
    server: comfy.Comfy,
    uploaded: str,
    prompt: str,
    seed: int,
    day: np.ndarray,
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


def pack_files(pack: Path) -> list[Path]:
    """The files the screens read: scene.json, the masks and each variant in both sizes."""
    return [
        p
        for p in pack.iterdir()
        if p.name in {"scene.json", "sky.png", "depth.png"}
        or p.stem.split("_")[0] in comfy.PROMPTS.keys() | {"day"}
    ]


def upload(pack: Path, newest_first: list[str]):
    """Copies the pack into a temp directory on contabo, renames it into place and lists it in index.json.

    index.json "order" lists the packs by Bing's days, newest first: the screens start a new day on order[0]
    and Next walks the list (tg-intel dash_tv.sky_next).
    """
    pid = pack.name
    tmp = f"{REMOTE}/.{pid}.part"
    subprocess.run(["ssh", HOST, f"rm -rf {tmp} && mkdir -p {tmp}/wide"], check=True)
    subprocess.run(
        ["scp", "-q", *map(str, pack_files(pack)), f"{HOST}:{tmp}/"], check=True
    )
    if (pack / "wide" / "scene.json").is_file():
        wide = pack_files(pack / "wide")
        subprocess.run(
            ["scp", "-q", *map(str, wide), f"{HOST}:{tmp}/wide/"], check=True
        )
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


def still(pid: str) -> bool:
    """Whether the made pack is a still one (finish): no widening for it."""
    scene = WORK / pid / "scene.json"
    return scene.is_file() and json.loads(scene.read_text()).get("still", False)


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
        or not (still(pid) or (WORK / pid / "wide" / "scene.json").is_file())
    }
    if (
        not todo
        or subprocess.run(
            [GPU, "acquire", *LEASE, "--wait", str(GPU_WAIT_S)], check=False
        ).returncode
    ):
        return
    # The vision model runs before ComfyUI starts: both do not fit in VRAM at once.
    images = {pid: source_image(pid, url) for pid, url in todo.items()}
    daylight = {
        pid: (WORK / pid / "day.jpg").is_file() or in_daylight(image)
        for pid, image in images.items()
    }
    if gpu_yield():
        return
    with comfy.Comfy() as server:
        for pid, image in images.items():
            pack = make(pid, image, daylight[pid], server)
            if pack is None:
                return
            if not still(pid):
                if make_wide(pid, server) is None:
                    return
                # scene.json names the wide pack's horizon, and its new rev makes the screens load it.
                scene = json.loads((pack / "scene.json").read_text())
                wide = json.loads((pack / "wide" / "scene.json").read_text())
                scene["rev"] += 1
                scene["wide"] = {"horizon": wide["horizon"]}
                (pack / "scene.json").write_text(json.dumps(scene))
            if not args.no_upload:
                upload(pack, list(bing))


if __name__ == "__main__":
    main()
