"""The flow mask of the served page (src/living.js flowMask) in numpy on two published packs (FLEET-631).

ValettaSunrise: shaded sunset cloud edges in open sky. The mask before FLEET-631 held squares of them still
while the rest of the cloud flowed; counts the still pixels of open sky (mask under half) for the old and the
served rule. SunsetPoint: pine trees in fog that sky.png counts as sky; counts the tree pixels (a fifth or more
darker than their blur) that flow (mask over a tenth). Reads DARK from the served page. Fails when the served
rule holds more than HOLES_MAX of Valletta's open sky or half the old rule's share still, or lets any tree
pixel flow.

    tools/sky/.venv/bin/python web/sky/flow-check.py
"""

import io
import logging
import re
import urllib.request
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
HOLES_MAX = 0.01
PROPS = dict(
    line.split("=", 1)
    for line in (ROOT / "launcher/local.properties").read_text().splitlines()
    if "=" in line
)
BASE = PROPS["tv.bridge.url"] + "/api/tv/device/sky"
TOKEN = PROPS["tv.bridge.token"]


def fetch(path):
    with urllib.request.urlopen(f"{BASE}/{path}?token={TOKEN}", timeout=30) as r:
        return r.read()


def smooth(a, b, x):
    t = np.clip((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


def blur(m, r):
    for _ in range(3):
        m = cv2.blur(m, (2 * r + 1, 2 * r + 1), borderType=cv2.BORDER_REPLICATE)
    return m


def maps(pack):
    sky = (
        np.asarray(
            Image.open(io.BytesIO(fetch(f"{pack}/wide/sky.png"))).convert("L"),
            np.float32,
        )
        / 255
    )
    h, w = sky.shape
    day = (
        Image.open(io.BytesIO(fetch(f"{pack}/wide/day.jpg")))
        .convert("RGB")
        .resize((w, h))
    )
    v = np.asarray(day, np.float32).max(-1)
    return sky, v


def old_rule(sky, v):
    dark = np.maximum(0, cv2.GaussianBlur(v, (0, 0), 3) - v)
    eroded = cv2.erode(sky, np.ones((7, 7)))
    return smooth(0.92, 1, eroded) * (
        1 - smooth(10, 25, cv2.dilate(dark, np.ones((5, 5))))
    )


def served_rule(sky, v, low, high, spread):
    around = blur(v, 2)
    ratio = np.maximum(0, around - v) / np.maximum(around, 1)
    eroded = blur(cv2.erode(sky, np.ones((7, 7)), borderType=cv2.BORDER_REPLICATE), 1)
    return smooth(0.92, 1, eroded) * (
        1
        - np.minimum(
            1, spread * blur(cv2.dilate(smooth(low, high, ratio), np.ones((5, 5))), 1)
        )
    ), ratio


log = logging.getLogger("flow-check")
logging.basicConfig(level=logging.INFO, format="%(message)s")
page = fetch("web/index.html").decode()
low, high, spread = map(
    float,
    re.search(
        r"DARK = \{ low: ([\d.]+), high: ([\d.]+), spread: ([\d.]+) \}", page
    ).groups(),
)
log.info(f"served DARK: low {low}, high {high}, spread {spread}")

sky, v = maps("ValettaSunrise")
open_ = cv2.erode(sky, np.ones((7, 7))) > 0.99
old_holes = (old_rule(sky, v)[open_] < 0.5).mean()
new, _ = served_rule(sky, v, low, high, spread)
new_holes = (new[open_] < 0.5).mean()
log.info(
    f"ValettaSunrise open sky held still: before {old_holes:.4f}, served {new_holes:.4f}"
)

sky, v = maps("SunsetPoint")
new, ratio = served_rule(sky, v, low, high, spread)
trees = (sky > 0.5) & (ratio > 0.2)
flowing = int((new[trees] > 0.1).sum())
log.info(f"SunsetPoint: {int(trees.sum())} tree pixels in fog, {flowing} flow")

ok = new_holes <= min(HOLES_MAX, old_holes / 2) and flowing == 0
log.info("PASS" if ok else "FAIL")
raise SystemExit(0 if ok else 1)
