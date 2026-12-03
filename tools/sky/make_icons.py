#!/usr/bin/env python3
"""Draws each projector app's logo in the style of each sky pack and publishes the sets (FLEET-501).

The launcher posts its apps with their own icons to the bridge (tg-intel data/tv/apps). For each pack, the
shown one first, P-H3-Image redraws every app's logo (Picture 1) from the materials, light and colours of
the pack's day picture (Picture 2) as a die-cut sticker (a white then a thin dark outline) on a flat
white ground; the ground is cut away and the set goes to
data/tv/sky/icons/<pack>/ with index.json {package: hash}. The launcher shows the set of the pack on screen.

Run on the home PC:
    tools/sky/.venv/bin/python tools/sky/make_icons.py                 # new apps and new packs (sky-icons timer)
    tools/sky/.venv/bin/python tools/sky/make_icons.py --pack ID --force   # on demand: draw a pack's set again
make_packs.py runs this after it publishes a new pack.
"""

import argparse
import hashlib
import io
import json
import logging
import shlex
import subprocess
import sys
import tempfile
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

sys.path.insert(0, str(Path(__file__).resolve().parent))
import comfy
from publish import HOST, REMOTE

TV = REMOTE.rsplit("/", 1)[0]
log = logging.getLogger("make_icons")
PROMPT = (
    "Edit <Picture 1>. Redraw the app logo of Picture 1 as a new app icon that belongs to the scene of"
    " <Picture 2>. Keep the symbol's shape clearly recognisable, and any letters of the logo as they are."
    " Make the symbol from the materials of the scene with the logo's own bright colours, simple bold shapes,"
    " and a thick clean white outline around the whole object like a die-cut sticker, then a thin dark"
    " outline, so it stands out from Picture 2. One centred object on a plain flat pure white background,"
    " no shadow, no added text."
)
# A change of the prompt draws every set again: drawn.json keeps the app icon's hash with this one.
STYLE = hashlib.sha256(PROMPT.encode()).hexdigest()[:8]
# Apps drawn from another base than their own icon: SmartTube's tile is YouTube (FLEET-139).
YOUTUBE = "org.smarttube.beta"
# The edit's canvas, and the side of a published icon (the launcher draws it at most about 200 px high).
CANVAS = (1024, 1024)
SIDE = 256
SEEDS = (11, 23, 37)
# ComfyUI's P-H3 edit needs about this much free VRAM; with less it crawls past the 15 min of a run. A job
# outside the broker (the kizforge librarian's sheetsage) can hold the rest, so the timer tries again later.
FREE_MIB = 12000
# The white ground: a border pixel this far (RGB distance) from white is part of the logo.
GROUND = 40


def free_mib() -> int:
    """The GPU's free memory in MiB, as nvidia-smi reports it."""
    out = subprocess.run(
        [
            "/usr/lib/wsl/lib/nvidia-smi",
            "--query-gpu=memory.free",
            "--format=csv,noheader,nounits",
        ],
        capture_output=True,
        text=True,
        check=True,
    ).stdout
    return int(out.split()[0])


def ssh(command: str) -> str:
    return subprocess.run(
        ["ssh", HOST, command], capture_output=True, text=True, check=True
    ).stdout


def apps(into: Path) -> dict:
    """The launcher's apps {package: {label, sha}}, their icons copied into `into`."""
    into.mkdir(parents=True, exist_ok=True)
    listed = json.loads(ssh(f"cat {TV}/apps/apps.json 2>/dev/null || echo {{}}"))
    if listed:
        subprocess.run(["scp", "-q", f"{HOST}:{TV}/apps/*.png", f"{into}/"], check=True)
    if YOUTUBE in listed:
        youtube_logo().save(into / f"{YOUTUBE}.png")
        listed[YOUTUBE]["sha"] = "youtube"
    return {pkg: app | {"sha": f"{app['sha']}-{STYLE}"} for pkg, app in listed.items()}


def youtube_logo() -> Image.Image:
    """The YouTube play button: a red rounded rectangle with a white triangle, on transparent."""
    image = Image.new("RGBA", (256, 256))
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle((16, 56, 240, 200), radius=40, fill=(255, 0, 0))
    draw.polygon([(104, 92), (104, 164), (168, 128)], fill="white")
    return image


def packs() -> list[str]:
    """The ready packs, the one every screen shows first (tg-intel dash_tv._sky_current)."""
    index = json.loads(ssh(f"cat {REMOTE}/index.json"))
    order = [p for p in index.get("order", []) if p in index["packs"]]
    order += [p for p in index["packs"] if p not in order]
    current = json.loads(ssh(f"cat {REMOTE}/current.json 2>/dev/null || echo {{}}"))
    shown = (
        current.get("id")
        if current.get("newest") == order[0] and current.get("id") in order
        else order[0]
    )
    return [shown, *[p for p in order if p != shown]]


def published(pack: str) -> dict:
    """The pack's published set {package: app sha it was drawn from}."""
    return json.loads(
        ssh(f"cat {REMOTE}/icons/{pack}/drawn.json 2>/dev/null || echo {{}}")
    )


def cut_out(png: bytes) -> Image.Image | None:
    """The logo with its white ground cleared (only ground joined to the border), cropped and scaled to SIDE;
    None when no clean cut-out came out (a ground that is not white, or a logo that fills the frame)."""
    rgb = np.asarray(Image.open(io.BytesIO(png)).convert("RGB"), np.float32)
    far = np.sqrt(((255 - rgb) ** 2).sum(-1))
    ground = far < GROUND
    # Flood the ground from the border: white inside the logo stays.
    edge = np.zeros_like(ground)
    edge[0, :] = edge[-1, :] = edge[:, 0] = edge[:, -1] = True
    if ground[edge].mean() < 0.9:
        return None
    _count, labels = cv2.connectedComponents(ground.astype(np.uint8), connectivity=4)
    border = set(np.unique(labels[edge & ground])) - {0}
    clear = np.isin(labels, list(border))
    alpha = np.where(clear, 0, 255).astype(np.uint8)
    # A soft rim: the ground's light fades the edge in over about a pixel and a half.
    alpha = np.asarray(
        Image.fromarray(alpha).filter(ImageFilter.GaussianBlur(1.5)), np.uint8
    )
    alpha = np.where(
        clear & (alpha < 255), np.minimum(alpha, (far * 3).clip(0, 255)), alpha
    )
    ys, xs = np.nonzero(alpha > 128)
    if not len(xs):
        return None
    cover = (alpha > 128).mean()
    if not 0.08 < cover < 0.9:
        return None
    image = Image.fromarray(
        np.dstack([rgb.astype(np.uint8), alpha.astype(np.uint8)]), "RGBA"
    )
    pad = 8
    box = (
        max(0, xs.min() - pad),
        max(0, ys.min() - pad),
        min(rgb.shape[1], xs.max() + pad),
        min(rgb.shape[0], ys.max() + pad),
    )
    image = image.crop(box)
    image.thumbnail((SIDE, SIDE), Image.LANCZOS)
    return image


def logo_input(icon: Path, work: Path) -> Path:
    """The app's own icon on a white square, the edit's Picture 1."""
    out = work / f"in-{icon.stem}.png"
    square = Image.new("RGB", (512, 512), "white")
    own = Image.open(icon).convert("RGBA").resize((384, 384), Image.LANCZOS)
    square.paste(own, (64, 64), own)
    square.save(out)
    return out


def draw(
    server: comfy.Comfy,
    pack: str,
    day: Path,
    listed: dict,
    icons: Path,
    yielding,
    force: bool = False,
) -> int:
    """Draws the pack's missing (or, with force, all) logos and publishes the set; returns how many it drew."""
    done = {} if force else published(pack)
    todo = [
        p
        for p, app in listed.items()
        if done.get(p) != app["sha"] and (icons / f"{p}.png").is_file()
    ]
    if not todo:
        return 0
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        scene = work / f"scene-{pack}.jpg"
        Image.open(day).convert("RGB").resize((1024, 576), Image.LANCZOS).save(
            scene, quality=92
        )
        ref = server.upload(scene)
        drawn = {}
        for pkg in todo:
            if yielding():
                break
            uploaded = server.upload(logo_input(icons / f"{pkg}.png", work))
            for seed in SEEDS:
                icon = cut_out(
                    server.edit(uploaded, PROMPT, seed, 1.0, out=CANVAS, refs=(ref,))
                )
                if icon is not None:
                    icon.save(work / f"{pkg}.png", optimize=True)
                    drawn[pkg] = listed[pkg]["sha"]
                    log.info("%s %s: seed %d", pack, pkg, seed)
                    break
            else:
                log.info("%s %s: no clean cut-out in %d seeds", pack, pkg, len(SEEDS))
        if drawn:
            publish(
                pack,
                work,
                drawn
                | {p: s for p, s in done.items() if p in listed and p not in drawn},
            )
    return len(drawn)


def publish(pack: str, work: Path, drawn: dict):
    """Copies the new icons beside the published ones and writes both indexes last, so a listed icon is whole."""
    index = {}
    for pkg in drawn:
        f = work / f"{pkg}.png"
        if f.is_file():
            index[pkg] = hashlib.sha256(f.read_bytes()).hexdigest()[:16]
    remote = f"{REMOTE}/icons/{pack}"
    old = json.loads(
        ssh(f"mkdir -p {remote} && cat {remote}/index.json 2>/dev/null || echo {{}}")
    )
    files = [str(work / f"{p}.png") for p in index]
    if files:
        subprocess.run(["scp", "-q", *files, f"{HOST}:{remote}/"], check=True)
    index = {p: index.get(p, old.get(p)) for p in drawn if index.get(p, old.get(p))}
    for name, body in (("drawn.json", drawn), ("index.json", index)):
        ssh(
            f"printf %s {shlex.quote(json.dumps(body))} > {remote}/.{name} && mv {remote}/.{name} {remote}/{name}"
        )


def main():
    import make_packs  # it imports this module

    logging.basicConfig(level=logging.INFO, format="%(message)s", stream=sys.stdout)
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--pack", help="only this pack")
    ap.add_argument("--force", action="store_true", help="draw every logo again")
    args = ap.parse_args()
    icons = make_packs.WORK / ".apps"
    listed = apps(icons)
    order = [p for p in packs() if args.pack in (None, p)]
    todo = [
        p
        for p in order
        if (make_packs.WORK / p / "day.jpg").is_file()
        and (
            args.force
            or any(published(p).get(k) != a["sha"] for k, a in listed.items())
        )
    ]
    if not todo:
        return
    # On demand (one pack named) goes ahead like a new picture of the day; the timer's runs wait their turn.
    lease = [
        *make_packs.LEASE[:2],
        make_packs.NEW_PICTURE_PRIO if args.pack else make_packs.LEASE[2],
        *make_packs.LEASE[3:],
    ]
    if free_mib() < FREE_MIB:
        log.info(
            "%d MiB of VRAM free, under %d: the logos wait for the next run",
            free_mib(),
            FREE_MIB,
        )
        return
    if subprocess.run(
        [
            make_packs.GPU,
            "acquire",
            *lease,
            "--wait",
            str(make_packs.GPU_WAIT_S),
        ],
        check=False,
    ).returncode:
        return
    with comfy.Comfy() as server:
        for pack in todo:
            if make_packs.gpu_yield():
                return
            day = make_packs.WORK / pack / "day.jpg"
            drawn = draw(
                server, pack, day, listed, icons, make_packs.gpu_yield, args.force
            )
            log.info("%s: %d drawn", pack, drawn)


if __name__ == "__main__":
    main()
