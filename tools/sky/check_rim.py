"""Shoots the live pack at the worst camera drift and counts the rim pixels of a pack's main object that the live depth map leaves far (SKY-76): the beak and fur
rim of a bird that stays behind while the body moves with the camera, and shows a ghost edge.

tools/sky/.venv/bin/python tools/sky/check_rim.py CarduelisFlammea [x0 y0 x1 y1]
The optional box (4K pixels) is the crop of the still it saves beside the pack for a look at the edge.
"""

import importlib.util
import io
import re
import subprocess
import sys
import threading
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
SKY = Path(__file__).resolve().parents[2] / "web/sky"
sys.path.insert(0, str(SKY))
spec = importlib.util.spec_from_file_location("psnr_check", SKY / "psnr-check.py")
pc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pc)
html = (SKY / "index.html").read_text()
weather = f'data-weather-api="http://{pc.HOST}:{pc.PORT}/weather"'
html = html.replace("<head>", "<head>" + pc.FREEZE, 1)
html = re.sub(r'data-weather-api="[^"]*"', weather, html, count=1)
token = next(
    line.split("=", 1)[1].strip()
    for line in (SKY.parents[1] / "launcher/local.properties").read_text().splitlines()
    if line.startswith("tv.bridge.token")
)
pc.DIR.mkdir(parents=True, exist_ok=True)
server = pc.Server({"live": html.encode()})
threading.Thread(target=server.serve_forever, daemon=True).start()
try:
    # motion=11.75 s: the drift path's first peak, the largest offset across (living.js PATH, tx 47 s).
    url = (
        f"http://{pc.HOST}:{pc.PORT}/live/api/tv/device/sky/web/index.html?token={token}"
        f"&facing=270&pack={pid}&time=2026-12-14T12:00&motion=11.75"
    )
    shot = pc.still(url, f"rim-{pid}")
finally:
    pc.stop_edge()
    server.shutdown()
box = tuple(map(int, sys.argv[2:6])) if len(sys.argv) >= 6 else (0, 0, pc.W, pc.H)
saved = pack / "drift-still.png"
Image.fromarray(shot[box[1] : box[3], box[0] : box[2]]).save(saved)
print(f"{pid}: still at max drift: {saved}")
print(f"{pid}: object rim pixels left far: before {before}, live {after}")
# The snap raises the rim, so the near depth the live map reads is higher still: some rim stays "far" to it.
sys.exit(0 if before > 0 and after * 10 <= before else 1)
