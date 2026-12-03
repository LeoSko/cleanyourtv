"""Before/after stills of the live sky page in headless Edge on this PC's GPU, and the PSNR of each pair
(FLEET-570 quality gate: the GPU cuts must not change the picture).

Serves two builds of web/sky/index.html (git revisions) on one local server; every other sky route goes to
dash.seapy.org once and is kept, so both builds draw the same pack bytes. Both pages get the same frozen
performance.now (the motion's clock stays at 0, OLD has no motion=) and the same fixed weather reading.
Each case renders OLD and NEW at 3840x2160 with the same ?time=&pack=; the gate is full-frame RGB PSNR. The
reduced-resolution path (ticket item C, scale/size under 1) only makes stills for the owner.
--gpu runs both builds live instead (real clock, the work PC's 7680 px span, each --sizes value) in Edge on a
desktop of its own, never on the owner's screen or taskbar, and prints the 3D load of each page's Edge
gpu-process, with the same counter as the Lively measurement.

    tools/sky/.venv/bin/python web/sky/psnr-check.py [--old REV] [--new REV] [--out DIR]
        [--gpu [--width PX] [--scale S] [--sizes 1,0.5]]
"""

import argparse
import functools
import http.server
import json
import math
import re
import subprocess
import sys
import threading
import urllib.parse
import urllib.request
from pathlib import Path

import numpy as np
from edge_runs import DIR, H, W, edge, gpu_load, stop_edge
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
DASH = "https://dash.seapy.org"
PORT = 8570
# Windows reaches the WSL server at its NAT address, not at localhost.
HOST = subprocess.run(
    ["hostname", "-I"], check=True, capture_output=True, text=True
).stdout.split()[0]
GATE_DB = 45.0
# Headless Edge lays the page out at 3810x2065 and grows it to the window size only for the screenshot, so the
# page reads the final size from the start; CSS shows its canvases at 100vw x 100vh, 1:1 in the screenshot.
FREEZE = (
    "<script>performance.now = () => 100000;"
    f"Object.defineProperty(window, 'innerWidth', {{get: () => {W}}});"
    f"Object.defineProperty(window, 'innerHeight', {{get: () => {H}}});</script>"
)
# The page's own MILD reading (no wind): the stills are the same whether the reading comes before the first
# composition or after it; ?code= and ?clouds= set the weather of a case.
WEATHER = {
    "current": {
        "temperature_2m": 18,
        "weather_code": 0,
        "is_day": 1,
        "cloud_cover_low": 0,
        "cloud_cover_mid": 0,
        "cloud_cover_high": 0,
        "precipitation": 0,
        "rain": 0,
        "snowfall": 0,
        "wind_speed_10m": 0,
        "wind_direction_10m": 0,
        "visibility": 50000,
    }
}
# name, pack, local time, WMO code, cloud cover: two packs, each by day (afternoon: the sun and its shine on a
# west-facing screen) and by night (stars, moon).
CASES = [
    ("A", "QuiraingSkye", "2026-12-03T14:30", 2, 30),
    ("B", "QuiraingSkye", "2026-12-03T21:30", 0, 0),
    ("C", "VltavaPrague", "2026-12-03T11:00", 3, 60),
    ("D", "VltavaPrague", "2026-12-04T05:00", 1, 20),
]
PROBE = """<body><pre id=out></pre><script>
const gl = document.createElement('canvas').getContext('webgl2');
const x = gl && gl.getExtension('WEBGL_debug_renderer_info');
document.getElementById('out').textContent = 'renderer=' + (x ? gl.getParameter(x.UNMASKED_RENDERER_WEBGL) : 'none');
</script></body>"""


# Live runs count the page's frames: a page that draws nothing also loads no GPU.
BEAT = "<script>let n = 0; (function f() { n++; requestAnimationFrame(f); })(); setInterval(() => fetch('/beat?' + n + '&' + innerWidth * devicePixelRatio), 5000);</script>"


def page(rev, freeze=True):
    html = subprocess.run(
        ["git", "-C", str(ROOT), "show", f"{rev}:web/sky/index.html"],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    html = re.sub(
        r'data-weather-api="[^"]*"',
        f'data-weather-api="http://{HOST}:{PORT}/weather"',
        html,
        count=1,
    )
    return html.replace("<head>", "<head>" + (FREEZE if freeze else BEAT), 1).encode()


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, pages):
        super().__init__(("0.0.0.0", PORT), Handler)
        self.pages, self.cache, self.lock, self.beats = pages, {}, threading.Lock(), 0

    def handle_error(self, request, client_address):
        # Edge drops its connections when it takes the screenshot.
        if not isinstance(sys.exc_info()[1], ConnectionError):
            super().handle_error(request, client_address)

    def upstream(self, path):
        with self.lock:
            hit = self.cache.get(path)
        if hit is None:
            with urllib.request.urlopen(DASH + path, timeout=60) as r:
                hit = (
                    r.headers.get("Content-Type", "application/octet-stream"),
                    r.read(),
                )
            with self.lock:
                self.cache[path] = hit
        return hit


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, kind, body, status=200):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = self.path
        if path.startswith("/beat?"):
            self.server.beats = path[6:]
            return self.send("text/plain", b"")
        if path.startswith("/weather"):
            return self.send("application/json", json.dumps(WEATHER).encode())
        if path.startswith("/probe.html"):
            return self.send("text/html", PROBE.encode())
        build, _, rest = path[1:].partition("/")
        if build not in self.server.pages:
            return self.send("text/plain", b"no build", 404)
        if rest.startswith("api/tv/device/sky/web/index.html"):
            return self.send("text/html; charset=utf-8", self.server.pages[build])
        try:
            kind, body = self.server.upstream("/" + rest)
        except OSError as e:
            return self.send("text/plain", str(type(e).__name__).encode(), 502)
        self.send(kind, body)


def still(url, name):
    """The settled picture: the first full-size, not black still that a later still repeats exactly (headless
    Edge now and then shoots before the page drew, black or with a layer missing)."""
    seen = []
    for _ in range(16):
        a = edge(url, name, "shot")
        if a is not None and a.shape == (H, W, 3) and a.mean() > 3:
            if any(np.array_equal(a, b) for b in seen):
                return a
            seen.append(a)
    raise SystemExit(f"{name}: no repeatable {W}x{H} still in 16 tries")


def psnr(a, b):
    mse = np.mean((a.astype(np.float64) - b.astype(np.float64)) ** 2)
    return math.inf if mse == 0 else 10 * math.log10(255**2 / mse)


def worst_tile(a, b, n=8):
    th, tw = H // n, W // n
    tiles = [
        (psnr(a[y : y + th, x : x + tw], b[y : y + th, x : x + tw]), x, y)
        for y in range(0, H, th)
        for x in range(0, W, tw)
    ]
    db, x, y = min(tiles)
    return f"worst tile x={x}-{x + tw} y={y}-{y + th} {db:.1f} dB"


def split_diff(a, b, horizon):
    """How many pixels differ, and by how much at most, above the horizon and under it."""
    d = np.abs(a.astype(np.int16) - b.astype(np.int16)).max(axis=2)
    hy = int(horizon * H)
    return "; ".join(
        f"{part} {int((p > 0).sum())} px differ, max {int(p.max())}"
        for part, p in (("sky", d[:hy]), ("land", d[hy:]))
    )


def half_res(old, horizon, out, new_url):
    """Ticket item C, the reduced resolution of scale=auto (flow at half, then the whole page at half): full
    OLD and NEW stills at 1:1 and a 1:1 crop of the land, where the half-size page goes soft, for the owner."""
    Image.fromarray(old).save(out / "fleet570-item-C-old.png")
    y = min(H - 540, int(horizon * H) + 100)
    x = (W - 960) // 2
    panel = [old[y : y + 540, x : x + 960]]
    for label, size in (("flow-half", "1"), ("page-half", "0.5")):
        a = still(new_url(scale="0.5", size=size), f"A-{label}")
        Image.fromarray(a).save(out / f"fleet570-item-C-{label}.png")
        panel.append(a[y : y + 540, x : x + 960])
        print(
            f"item C {label} (scale=0.5 size={size}, owner stills, no gate): PSNR {psnr(old, a):.1f} dB vs OLD"
        )
    Image.fromarray(np.hstack(panel)).save(out / "fleet570-item-C-land.png")


def sky_crop(old, new, horizon, path):
    """OLD | NEW | |diff| x10 of the 960x540 window of the sky (above the horizon) where the two differ most."""
    cw, ch = 960, 540
    absdiff = np.abs(old.astype(np.int16) - new.astype(np.int16))
    d = absdiff.sum(axis=2)
    bottom = max(ch, int(horizon * H))
    _, x, y = max(
        (d[y : y + ch, x : x + cw].sum(), x, y)
        for y in range(0, bottom - ch + 1, 60)
        for x in range(0, W - cw + 1, 120)
    )
    diff = np.clip(
        absdiff[y : y + ch, x : x + cw] * 10,
        0,
        255,
    ).astype(np.uint8)
    Image.fromarray(
        np.hstack([old[y : y + ch, x : x + cw], new[y : y + ch, x : x + cw], diff])
    ).save(path)
    return f"crop x={x} y={y}"


def gpu_runs(server, opts, token):
    """The live 3D load of OLD and NEW at each --sizes value."""
    WEATHER["current"].update(weather_code=2, cloud_cover_low=30, wind_speed_10m=25)
    # The work PC's span; case A (sun and clouds, facing west) at its fixed time, so each run draws the same sky.
    q = {
        "token": token,
        "facing": 270,
        "scale": opts.scale,
        "pack": CASES[0][1],
        "time": CASES[0][2],
        "code": 2,
        "clouds": 30,
    }
    for size in opts.sizes.split(","):
        for build in ("old", "new"):
            live = f"http://{HOST}:{PORT}/{build}/api/tv/device/sky/web/index.html?"
            server.beats = ""
            load = gpu_load(
                live + urllib.parse.urlencode({**q, "size": size}),
                f"gpu-{build}",
                opts.width,
            )
            rev = opts.old if build == "old" else opts.new
            print(
                f"size={size} {build.upper()} ({rev}) frames&width {server.beats}: "
                + (
                    f"3D {load[0]:.2f}% median, {load[1]:.2f}% max, windows shown {load[2] or 'none'}"
                    if load
                    else "no gpu-process found"
                )
            )


def gate(server, url, token, out):
    """The stills of OLD and NEW for each case and their PSNR; True when a case fails the gate."""
    failed = False
    a1, a2 = (still(url("new", *CASES[0][1:]), f"noise{i}") for i in (1, 2))
    print(f"noise floor (NEW case A twice): {psnr(a1, a2):.1f} dB")
    for name, pack, at, code, clouds in CASES:
        old = still(url("old", pack, at, code, clouds), f"{name}-old")
        new = still(url("new", pack, at, code, clouds), f"{name}-new")
        scene = server.upstream(
            f"/api/tv/device/sky/{pack}/scene.json?{urllib.parse.urlencode({'token': token})}"
        )
        horizon = float(json.loads(scene[1]).get("horizon", 0.5))
        db = psnr(old, new)
        ok = db >= GATE_DB
        failed |= not ok
        crop = sky_crop(old, new, horizon, out / f"fleet570-{name}.png")
        print(
            f"{name} {pack} {at} code={code} clouds={clouds}: PSNR {db:.1f} dB {'PASS' if ok else 'FAIL'} "
            f"({split_diff(old, new, horizon)}; {worst_tile(old, new)}; {crop})"
        )
        if name == "A":
            half_res(
                old,
                horizon,
                out,
                functools.partial(url, "new", pack, at, code, clouds),
            )
    return failed


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--old", default="8ca2a589^")
    ap.add_argument("--new", default="HEAD")
    ap.add_argument("--out", default=str(Path.home() / ".cache/yt-seapy/evidence"))
    ap.add_argument(
        "--gpu",
        action="store_true",
        help="live GPU load of both builds instead of the stills",
    )
    ap.add_argument(
        "--width",
        type=int,
        default=7680,
        help="--gpu window width (the work PC's span)",
    )
    ap.add_argument("--scale", default="auto", help="--gpu scale=")
    ap.add_argument("--sizes", default="1,0.5", help="--gpu size= values")
    opts = ap.parse_args()
    # A worktree has no local.properties (git ignores it): the main checkout's then.
    props = next(
        p
        for p in (ROOT, Path.home() / "git/cleanyourtv")
        if (p / "launcher/local.properties").exists()
    )
    token = next(
        line.split("=", 1)[1].strip()
        for line in (props / "launcher/local.properties").read_text().splitlines()
        if line.startswith("tv.bridge.token")
    )
    out = Path(opts.out)
    out.mkdir(parents=True, exist_ok=True)
    DIR.mkdir(parents=True, exist_ok=True)
    server = Server(
        {"old": page(opts.old, not opts.gpu), "new": page(opts.new, not opts.gpu)}
    )
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        probe = edge(f"http://{HOST}:{PORT}/probe.html", "probe", "dom")
        found = re.search(r'<pre id="out">(.*?)</pre>', probe)
        info = found.group(1) if found and found.group(1) else "no probe"
        print(f"edge: {info}")
        if "SwiftShader" in info or "renderer=none" in info or "no probe" in info:
            raise SystemExit("no GPU in headless Edge")

        def url(build, pack, at, code, clouds, scale=1, size=1):
            q = urllib.parse.urlencode(
                {
                    "token": token,
                    "facing": 270,
                    "scale": scale,
                    "size": size,
                    "pack": pack,
                    "time": at,
                    "code": code,
                    "clouds": clouds,
                }
            )
            return f"http://{HOST}:{PORT}/{build}/api/tv/device/sky/web/index.html?{q}"

        if opts.gpu:
            return gpu_runs(server, opts, token)
        sys.exit(1 if gate(server, url, token, out) else 0)
    finally:
        stop_edge()
        server.shutdown()


if __name__ == "__main__":
    main()
