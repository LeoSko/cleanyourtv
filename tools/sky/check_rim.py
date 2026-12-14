"""Counts the rim pixels of a pack's main object that the live depth map leaves far (SKY-76): the beak and fur
rim of a bird that stays behind while the body moves with the camera, and shows a ghost edge.

tools/sky/.venv/bin/python tools/sky/check_rim.py CarduelisFlammea
"""

import io
import subprocess
import sys
from pathlib import Path

import cv2
import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import layers
import make_packs
from publish import HOST, REMOTE


def far_rim(depth: np.ndarray, matte: np.ndarray) -> int:
    """Rim pixels inside the matte that are SPILL or more farther than the object near them."""
    inside = matte > 0.5
    reach = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * layers.SNAP_PX + 1,) * 2)
    near = cv2.dilate(np.where(inside, depth, 0).astype(np.uint8), reach).astype(
        np.int16
    )
    rim = inside & ~cv2.erode(inside.astype(np.uint8), reach).astype(bool)
    return int((rim & (depth < near - layers.SPILL * 255)).sum())


pid = sys.argv[1]
pack = next(
    p
    for p in (make_packs.WORK / pid, make_packs.QUICK / pid)
    if (p / "depth.orig.png").is_file()
)
live = subprocess.run(
    ["ssh", HOST, f"cat {REMOTE}/{pid}/depth.png"], capture_output=True, check=True
).stdout
matte = layers.object_matte(Image.open(pack / "day_4k.jpg").convert("RGB"))
before = far_rim(np.asarray(Image.open(pack / "depth.orig.png").convert("L")), matte)
after = far_rim(np.asarray(Image.open(io.BytesIO(live)).convert("L")), matte)
print(f"{pid}: object rim pixels left far: before {before}, live {after}")
# The snap raises the rim, so the near depth the live map reads is higher still: some rim stays "far" to it.
sys.exit(0 if before > 0 and after * 10 <= before else 1)
