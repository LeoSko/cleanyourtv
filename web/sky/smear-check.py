"""The picture shader's march (src/shaders.js PICTURE) in numpy on a published pack, at both ends of the
camera's swing: the comb of teeth along near objects' edges over the uncovered background (FLEET-600).

The march reads STEPS, EDGE and FINE from each page. A tooth is a pixel whose source jumps more than 1.5 pixels
along x from the pixel above; its weight is the colour step it makes. Prints the comb of the served page, of the
page before FLEET-600 (refine at every hit: the rim smeared over the background) and of the first fix (no refine
at an edge: the comb). Fails unless the served page has no more comb than before FLEET-600 and at most 85 % of
the first fix's.

The rim smear: a near object's dark rim that the pack's depth map puts on the far layer stays behind when the
object moves, and the edge fill stretches it over the snow. Fails if those pixels (dark in the day picture, depth
under 0.05) are over TORN_MAX of the picture; the pack before the depth fix had 1.45 %.

    tools/sky/.venv/bin/python web/sky/smear-check.py [PACK] [--depth FILE]
"""

import argparse
import io
import logging
import math
import re
import subprocess
import sys
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
ap.add_argument("pack", nargs="?", default="EmperorAntarctica")
ap.add_argument(
    "--depth", help="a local depth.png of the wide set in place of the published one"
)
ARGS = ap.parse_args()
PACK = ARGS.pack
# living.js PATH, the motion seconds of the check (the camera at both ends of its x swing), and the render size (the wide pack's depth size).
AX, AY, TX, TY, PHASE = 0.008, 0.004, 47, 71, 1.3
TIMES = (11.75, 35.25)
W, H = 1920, 540
TORN_MAX = 0.005

PROPS = dict(
    line.split("=", 1)
    for line in (ROOT / "launcher/local.properties").read_text().splitlines()
    if "=" in line and not line.startswith("#")
)
BASE = PROPS["tv.bridge.url"].strip().rstrip("/") + "/api/tv/device/sky"
token = PROPS["tv.bridge.token"].strip()


def get(path: str) -> bytes:
    with urllib.request.urlopen(f"{BASE}/{path}?token={token}", timeout=60) as r:
        return r.read()


def picture(name: str, mode: str, local: str | None = None) -> np.ndarray:
    image = Image.open(local or io.BytesIO(get(f"{PACK}/wide/{name}"))).convert(mode)
    return np.asarray(image.resize((W, H), Image.BILINEAR), np.float32) / 255


depth, gray = picture("depth.png", "L", ARGS.depth), picture("day.jpg", "L")
amp = np.array([AX, AY * W / H])
uv = np.stack(np.meshgrid((np.arange(W) + 0.5) / W, (np.arange(H) + 0.5) / H), -1)


def at(image: np.ndarray, p: np.ndarray) -> np.ndarray:
    """Linear filtering, clamped at the edges, as the GPU samples the depth texture."""
    x = np.clip(p[..., 0] * W - 0.5, 0, W - 1)
    y = np.clip(p[..., 1] * H - 0.5, 0, H - 1)
    x0, y0 = np.minimum(x.astype(int), W - 2), np.minimum(y.astype(int), H - 2)
    fx, fy = x - x0, y - y0
    top = image[y0, x0] * (1 - fx) + image[y0, x0 + 1] * fx
    bottom = image[y0 + 1, x0] * (1 - fx) + image[y0 + 1, x0 + 1] * fx
    return top * (1 - fy) + bottom * fy


def render(steps: int, edge: float | None, fine: int, t: float) -> np.ndarray:
    """Each pixel's source point in the picture."""
    step = 1 / steps
    offset = np.array(
        [math.sin(2 * math.pi * t / TX), math.sin(2 * math.pi * t / TY + PHASE)]
    )
    source = lambda d: (
        0.5 + (uv - 0.5) * (1 - 2 * amp * d[..., None]) + amp * offset * d[..., None]
    )
    s = uv.copy()
    done = np.zeros((H, W), bool)
    before = np.full((H, W), 1 + step)
    missed = np.full((H, W), -1.0)
    for i in range(steps + 1):
        d = np.full((H, W), 1 - i * step)
        q = source(d)
        over = at(depth, q) - d
        hit = (over >= 0) & ~done
        refined = source(
            d + (before - d) * over / np.where(over - missed == 0, 1, over - missed)
        )
        keep = np.full((H, W), i == 0)
        if edge is not None:
            jump = (over - missed - step > edge) & (i > 0)
            if fine:
                # The last of FINE smaller steps that misses, before the first that hits: the background
                # beside the edge, as the shader fills an edge.
                found = np.zeros((H, W), bool)
                last = source(before)
                for j in range(1, fine + 1):
                    e = before + (d - before) * j / fine
                    qe = source(e)
                    take = jump & ~found & (at(depth, qe) >= e)
                    q = np.where(take[..., None], last, q)
                    found |= take
                    last = qe
            keep |= jump
        s[hit] = np.where(keep[..., None], q, refined)[hit]
        done |= hit
        before = np.where(done, before, d)
        missed = np.where(done, missed, over)
    return s


def comb(page: str, t: float) -> float:
    """The colour steps at the teeth, per 10,000 pixels."""
    steps = int(re.search(r"const int STEPS = (\d+);", page).group(1))
    m = re.search(r"const float EDGE = ([\d.]+);", page)
    f = re.search(r"const int FINE = (\d+);", page)
    s = render(steps, float(m.group(1)) if m else None, int(f.group(1)) if f else 0, t)
    teeth = np.abs(np.diff(s[..., 0], axis=0)) * W > 1.5
    step = np.abs(np.diff(at(gray, s), axis=0))
    return float((teeth * step).sum() / (W * H) * 1e4)


def page_at(rev: str) -> str:
    return subprocess.run(
        ["git", "-C", str(ROOT), "show", f"{rev}:web/sky/index.html"],
        capture_output=True,
        text=True,
        check=True,
    ).stdout


served = get("web/index.html").decode()
before, first_fix = page_at("ee0a0418^"), page_at("ee0a0418")
logging.basicConfig(level=logging.INFO, format="%(message)s")
failed = False
for t in TIMES:
    now, old, edge = comb(served, t), comb(before, t), comb(first_fix, t)
    logging.getLogger("smear-check").info(
        f"{PACK} at t={t}: comb {now:.2f} served, {old:.2f} before FLEET-600, {edge:.2f} first fix"
    )
    failed |= now > old * 1.02 or now > edge * 0.85
torn = float(((gray < 90 / 255) & (depth < 0.05)).mean())
logging.getLogger("smear-check").info(
    f"{PACK}: dark rim on the far layer {torn:.3%} of the picture (max {TORN_MAX:.1%})"
)
failed |= torn > TORN_MAX
sys.exit(int(failed))
