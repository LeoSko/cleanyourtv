#!/usr/bin/env python3
"""Makes and publishes the live-sky packs for the Bing pictures the launcher can show (docs/live-sky.md).

Run on the home PC (hourly timer; a picture already done is skipped):
    tools/sky/.venv/bin/python tools/sky/make_packs.py            # all new pictures, then upload
    tools/sky/.venv/bin/python tools/sky/make_packs.py --only BrownSloth --no-upload
    tools/sky/.venv/bin/python tools/sky/make_packs.py --quick    # sky-quick timer: new pictures graded, no GPU
It takes the GPU from the home-pc broker (~/.local/bin/gpu) last: it waits up to 30 min for its turn,
and with a game or a better job asking it stops before the next edit.
"""

import argparse
import io
import json
import os
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter, ImageOps

sys.path.insert(0, str(Path(__file__).resolve().parent))
import comfy
import layers
from publish import upload
from vision import in_daylight, same_scene

ARCHIVE = "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&idx=0&mkt=en-US"
WORK = Path(os.getenv("SKY_WORK_DIR", Path.home() / ".cache/cleanyourtv-sky"))
# The home-pc GPU broker (FLEET-353): the sky packs take the GPU last (priority 6), for ComfyUI's edit
# model and the vision model before it. A new picture of the day goes ahead of the kizforge batch
# (priority 4): behind it, the day's picture waited 7 hours, and the screens kept the day before (FLEET-487).
GPU = os.getenv("GPU_BROKER", str(Path.home() / ".local/bin/gpu"))
LEASE = ["sky", "--prio", "6", "--mib", "14000"]
NEW_PICTURE_PRIO = "4"
FULL = (3840, 2160)
# Two 4K screens side by side (the PCs): the wide pack in <pid>/wide.
WIDE = (7680, 2160)
EDIT_MEGAPIXELS = 8.0
# The 16:9 input of the wide outpaint, scaled down: the 32:9 output size (comfy.OUTPAINT_SIZE) is set apart.
OUTPAINT_MEGAPIXELS = 1.5
# An edit that re-frames the scene ghosts in the blend; the night's own ECC sits near 0.55-0.6.
MIN_ECC = 0.45
# Under this share of sky (a close-up, an indoor scene) a picture is a still pack: the AI time-of-day edits
# invent a sky and a scene that are not there, so each variant is the photo itself in the light of that
# time (GRADE). The widening still runs: the side check keeps it to the same subject.
MIN_SKY = 0.02
# The light of each time of day on a still pack: gains on R, G and B, the median change of the land in the
# AI variants of 9 packs with sky (2026-11-15); their colourfulness stays about the same.
GRADE = {
    "dawn": (0.91, 0.76, 0.85),
    "dusk": (0.75, 0.63, 0.57),
    "blue": (0.48, 0.52, 0.73),
    "night": (0.43, 0.50, 0.79),
}
TRIES = 3
# Seeds a picture's widening may take in all: each run tries TRIES new ones until one matches.
WIDE_TRIES = 12
# A better job's turn: an OCR batch takes about 15 minutes; a longer one leaves the pictures for the
# next hourly run.
GPU_WAIT_S = 30 * 60
# The quick packs: a new picture in the light of each time with no AI, published before the GPU wait, so the
# screens show the day's picture within minutes even when ollama or a batch holds the GPU for hours (FLEET-487).
QUICK = WORK / ".quick"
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
            # With no good edit the day picture is the photo itself.
            aligned = day
            for attempt in range(TRIES):
                edit = best_edit(server, uploaded, comfy.DAYLIGHT, 100 * attempt, day)
                ok = edit is not None and in_daylight(Image.fromarray(edit))
                print(f"{pid}: daylight edit, day: {ok}", flush=True)
                if ok:
                    aligned = edit
                    break
            save_jpg(pack, "day", aligned)
    return finish(pack, day_image, uploaded, server)


def make_wide(pid: str, server: comfy.Comfy) -> Path | None:
    """Builds WORK/<pid>/wide, the pack at WIDE: the day picture widened by an AI edit, its centre the 16:9
    day picture itself, then the same variants and masks. None when a game or a better job takes the GPU.
    A widening whose sides do not continue the picture (layers.wide_mismatch) is painted again with a new seed.
    After TRIES it gives up for this run, and band_wide makes the wide set from the 16:9 set; --only tries new
    seeds (WORK/<pid>/wide.tries), and after WIDE_TRIES it stops (WORK/<pid>/wide.rejected)."""
    pack = WORK / pid / "wide"
    day16 = Image.open(WORK / pid / "day_4k.jpg").convert("RGB")
    if (pack / "day_4k.jpg").is_file() and layers.wide_mismatch(
        Image.open(pack / "day_4k.jpg"), day16
    ):
        shutil.rmtree(pack)
    pack.mkdir(exist_ok=True)
    left = (WIDE[0] - day16.width) // 2
    if not (pack / "day.jpg").is_file():
        if gpu_yield():
            return None
        # The alignment target: the 16:9 picture in the middle of a 32:9 frame, mirrored blur at its sides.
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
        day16.save(pack / f"{pid}_outpaint.jpg", quality=95)
        uploaded = server.upload(pack / f"{pid}_outpaint.jpg")
        # The middle stays the sharp original; a soft edge 160 px wide hides the join.
        edge = Image.linear_gradient("L").rotate(90).resize((160, WIDE[1]))
        mask = Image.new("L", day16.size, 255)
        mask.paste(edge, (0, 0))
        mask.paste(edge.transpose(Image.FLIP_LEFT_RIGHT), (day16.width - 160, 0))
        tries = WORK / pid / "wide.tries"
        before = int(tries.read_text()) if tries.is_file() else 0
        for attempt in range(before, before + TRIES):
            edited = Image.open(
                io.BytesIO(
                    server.edit(
                        uploaded,
                        comfy.OUTPAINT,
                        2 + 10 * attempt,
                        OUTPAINT_MEGAPIXELS,
                        WIDE,
                        comfy.OUTPAINT_SIZE,
                    )
                )
            ).convert("RGB")
            # The edit moves the scene a little: aligned, the original in the middle lands on its own copy.
            wide = Image.fromarray(
                layers.align(np.asarray(edited), np.asarray(canvas))[0]
            )
            wide.paste(day16, (left, 0), mask)
            tries.write_text(f"{attempt + 1}\n")
            why = layers.wide_mismatch(wide, day16)
            print(f"{pid}: wide day painted, {why or 'sides match'}", flush=True)
            if not why:
                break
            if gpu_yield():
                return None
        else:
            shutil.rmtree(pack)
            if before + TRIES >= WIDE_TRIES:
                (WORK / pid / "wide.rejected").write_text(why + "\n")
            return WORK / pid
        save_jpg(pack, "day", np.asarray(wide))
    day_image = Image.open(pack / "day_4k.jpg").convert("RGB")
    day_image.save(pack / f"{pid}_edit.jpg", quality=95)
    return finish(pack, day_image, server.upload(pack / f"{pid}_edit.jpg"), server)


def finish(
    pack: Path,
    day_image: Image.Image,
    uploaded: str,
    server: comfy.Comfy | None,
    graded: bool = False,
) -> Path | None:
    """The time-of-day variants of the pack's day picture, its sky mask, depth map and scene.json.
    graded: every variant is the photo in the light of its time, as on a still pack, with no AI edit."""
    day = np.asarray(day_image)
    sky = layers.sky_mask(day_image)
    old = pack / "scene.json"
    prev = json.loads(old.read_text()) if old.is_file() else {}
    # The first run decides still once per pack: near MIN_SKY the mask of one run (GPU) read under it and
    # the next (CPU) over it, and each flip repainted the variants (FLEET-372).
    still = prev.get("still", float(sky.mean()) / 255 < MIN_SKY)
    for seed, (name, prompt) in enumerate(comfy.PROMPTS.items(), start=1):
        # A still pack drops the AI variants an earlier run made.
        if still or graded:
            save_jpg(pack, name, (day * GRADE[name]).round().astype(np.uint8))
            continue
        if (pack / f"{name}.jpg").is_file():
            continue
        if gpu_yield():
            print(f"{pack}: {name} waits for the next run", flush=True)
            return None
        # A wide picture is twice the edit's size: Real-ESRGAN, not the alignment's Lanczos, fills it.
        size = day_image.size if day_image.width > FULL[0] else None
        aligned = best_edit(server, uploaded, prompt, seed, day, size)
        if aligned is None:
            # No edit kept the scene: the photo in the light of that time, as on a still pack.
            print(f"{pack}: {name} graded, no edit kept the scene", flush=True)
            aligned = (day * GRADE[name]).round().astype(np.uint8)
        save_jpg(pack, name, aligned)
    Image.fromarray(sky).save(pack / "sky.png")
    Image.fromarray(layers.depth_map(day_image, sky)).save(pack / "depth.png")
    rev = prev.get("rev", 0) + 1
    old.write_text(
        json.dumps(
            {
                "id": pack.name,
                "rev": rev,
                "horizon": round(layers.horizon(sky), 4),
                "still": still,
            }
        )
    )
    return pack


def best_edit(
    server: comfy.Comfy,
    uploaded: str,
    prompt: str,
    seed: int,
    day: np.ndarray,
    size: tuple[int, int] | None = None,
):
    """The first of up to TRIES seeds whose edit keeps the framing (ECC >= MIN_ECC) and the scene (same_scene),
    aligned on day; None when none does."""
    for attempt in range(TRIES):
        edited = np.asarray(
            Image.open(
                io.BytesIO(
                    server.edit(
                        uploaded, prompt, seed + 10 * attempt, EDIT_MEGAPIXELS, size
                    )
                )
            ).convert("RGB")
        )
        aligned, score = layers.align(edited, day)
        if score >= MIN_ECC:
            # The vision model and the edit model do not fit in VRAM at once.
            server.free()
        same = score >= MIN_ECC and same_scene(day, aligned)
        print(
            f"edit seed {seed + 10 * attempt}: ECC {score:.3f}, same scene: {same}",
            flush=True,
        )
        if same:
            return aligned
    return None


def narrow(pid: str) -> bool:
    """Whether the pack's wide set is the band of its 16:9 set for good: no widening matched in WIDE_TRIES seeds."""
    return (WORK / pid / "wide.rejected").is_file()


def band_wide(pid: str, server: comfy.Comfy) -> Path | None:
    """WORK/<pid>/wide when no widening matched: the centre 32:9 band of each 16:9 picture, AI-upscaled 2x.

    Wide screens lose the top and bottom quarter of the picture, as they did before, but the page no longer
    stretches that band 2x itself (FLEET-392). None when the GPU must yield.
    """
    pack = WORK / pid / "wide"
    pack.mkdir(exist_ok=True)
    band = pack / f"{pid}_band.jpg"
    for name in VARIANTS:
        if (pack / f"{name}.jpg").is_file():
            continue
        if gpu_yield():
            return None
        picture = Image.open(WORK / pid / f"{name}_4k.jpg")
        cut = (picture.height - picture.width * WIDE[1] // WIDE[0]) // 2
        picture.crop((0, cut, picture.width, picture.height - cut)).save(
            band, quality=95
        )
        wide = Image.open(io.BytesIO(server.upscale(server.upload(band), WIDE)))
        save_jpg(pack, name, np.asarray(wide.convert("RGB")))
    return finish(pack, Image.open(pack / "day_4k.jpg").convert("RGB"), "", server)


def publish_scene(pack: Path):
    """scene.json as the screens read it: the wide pack's horizon, and a rev above the quick pack's, so the
    screens load the full pack in its place."""
    scene = json.loads((pack / "scene.json").read_text())
    if (pack / "wide" / "scene.json").is_file():
        wide = json.loads((pack / "wide" / "scene.json").read_text())
        scene["rev"] += 1
        scene["wide"] = {"horizon": wide["horizon"]}
    quick = QUICK / pack.name / "scene.json"
    if pack.parent != QUICK and quick.is_file():
        scene["rev"] = max(scene["rev"], json.loads(quick.read_text())["rev"] + 1)
    (pack / "scene.json").write_text(json.dumps(scene))


def quick_pack(pid: str, image: Image.Image) -> Path:
    """QUICK/<pid>: the new picture itself as the day, graded variants, its wide set the centre 32:9 band
    stretched 2x, masks on the CPU. No GPU lease and no ollama: about a minute on the CPU."""
    pack = QUICK / pid
    (pack / "wide").mkdir(parents=True, exist_ok=True)
    save_jpg(pack, "day", np.asarray(image))
    cut = (image.height - image.width * WIDE[1] // WIDE[0]) // 2
    band = image.crop((0, cut, image.width, image.height - cut)).resize(
        WIDE, Image.LANCZOS
    )
    save_jpg(pack / "wide", "day", np.asarray(band))
    layers.CPU = True
    try:
        finish(pack, image, "", None, graded=True)
        finish(pack / "wide", band, "", None, graded=True)
    finally:
        layers.CPU = False
    return pack


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--only", help="one picture id")
    ap.add_argument("--no-upload", action="store_true")
    ap.add_argument(
        "--quick",
        action="store_true",
        help="only publish a quick pack of each new picture, no GPU (the sky-quick timer)",
    )
    args = ap.parse_args()
    bing = pictures()
    # Packs older than Bing's 8 days stay in index.json and on the screens: they need a wide set too. Their
    # source.jpg is in WORK already, so they need no URL.
    published = {p.name: "" for p in WORK.iterdir() if (p / "scene.json").is_file()}
    todo = {
        pid: url for pid, url in (published | bing).items() if args.only in (None, pid)
    }
    todo = {
        pid: url
        for pid, url in todo.items()
        if args.only
        or not all((WORK / pid / f"{v}.jpg").is_file() for v in VARIANTS)
        or not (WORK / pid / "scene.json").is_file()
        or not (WORK / pid / "wide" / "scene.json").is_file()
    }
    # A new picture runs alone at the better priority; the rebuilds of older packs wait for the next run.
    new = {
        pid: url
        for pid, url in todo.items()
        if not (WORK / pid / "scene.json").is_file()
    }
    if args.quick:
        # Its own timer: a build of hours in sky-packs holds that unit, and its next hourly start with it.
        for pid, url in new.items():
            if not (QUICK / pid / "scene.json").is_file():
                pack = quick_pack(pid, source_image(pid, url))
                publish_scene(pack)
                if not args.no_upload:
                    print(
                        f"{pid}: published quick rev {upload(pack, list(bing))}",
                        flush=True,
                    )
        return
    if new:
        todo = new
        LEASE[2] = NEW_PICTURE_PRIO
    if not todo:
        # A run killed inside its batch never stopped ComfyUI: the next idle run does.
        comfy.stop()
        return
    if subprocess.run(
        [GPU, "acquire", *LEASE, "--wait", str(GPU_WAIT_S)], check=False
    ).returncode:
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
            if not narrow(pid) and make_wide(pid, server) is None:
                return
            # A band set also takes again each variant that a scene check removed (FLEET-413).
            missing = not all((pack / "wide" / f"{n}.jpg").is_file() for n in VARIANTS)
            if missing and band_wide(pid, server) is None:
                return
            publish_scene(pack)
            if not args.no_upload:
                print(f"{pid}: published rev {upload(pack, list(bing))}", flush=True)
                shutil.rmtree(QUICK / pid, ignore_errors=True)


if __name__ == "__main__":
    main()
