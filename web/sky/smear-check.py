"""The picture shader's march (src/shaders.js PICTURE) in numpy on a published pack, at one camera offset: how
much the uncovered background next to near objects is smeared into stripes (FLEET-600).

The march reads STEPS and EDGE from the served page; a page without EDGE refines every hit, as before the fix.
The smear is a run of pixels that copy one source column (an object's rim stretched over the background). Prints
its share of the pixels for the served page and for the page before the fix, and fails unless the served page
shows at most half of it.

    tools/sky/.venv/bin/python web/sky/smear-check.py [PACK]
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
PACK = ap.parse_args().pack
# living.js PATH, the motion seconds of the check (the camera at both ends of its x swing), and the render size (the wide pack's depth size).
AX, AY, TX, TY, PHASE = 0.008, 0.004, 47, 71, 1.3
TIMES = (11.75, 35.25)
W, H = 1920, 540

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


def picture(name: str, mode: str) -> np.ndarray:
    image = Image.open(io.BytesIO(get(f"{PACK}/wide/{name}"))).convert(mode)
    return np.asarray(image.resize((W, H), Image.BILINEAR), np.float32) / 255


depth = picture("depth.png", "L")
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


def render(steps: int, edge: float | None, t: float) -> np.ndarray:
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
            keep |= over - missed - step > edge
        s[hit] = np.where(keep[..., None], q, refined)[hit]
        done |= hit
        before = np.where(done, before, d)
        missed = np.where(done, missed, over)
    return s


def stripes(page: str, t: float) -> float:
    """The share of pixels that start a run of three whose source moves less than a third of a pixel along x
    from pixel to pixel: there the run copies one source column, the smear."""
    steps = int(re.search(r"const int STEPS = (\d+);", page).group(1))
    m = re.search(r"const float EDGE = ([\d.]+);", page)
    s = render(steps, float(m.group(1)) if m else None, t)
    flat = np.abs(np.diff(s[..., 0], axis=1)) * W < 1 / 3
    # Three in a row: a band, not a one-pixel step between two depth levels inside a body.
    return float((flat[:, :-2] & flat[:, 1:-1] & flat[:, 2:]).mean())


served = get("web/index.html").decode()
old = subprocess.run(
    ["git", "-C", str(ROOT), "show", "ee0a0418^:web/sky/index.html"],
    capture_output=True,
    text=True,
    check=True,
).stdout
logging.basicConfig(level=logging.INFO, format="%(message)s")
failed = 0
for t in TIMES:
    new_energy, old_energy = stripes(served, t), stripes(old, t)
    logging.getLogger("smear-check").info(
        f"{PACK} at t={t}: smeared pixels {new_energy:.4%} served, {old_energy:.4%} before FLEET-600"
    )
    failed |= new_energy > old_energy / 2
sys.exit(int(failed))
