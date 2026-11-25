"""The tile_art icons of the visionmaster theme (FLEET-501): cut-outs the launcher can float on the background."""

from pathlib import Path

import numpy as np
from PIL import Image

ICONS = Path(__file__).resolve().parents[2] / "themes" / "visionmaster" / "icons"
# The apps on the projector's Home (pm query-activities LEANBACK_LAUNCHER, 2026-11-25), minus Home itself.
APPS = {
    "com.android.tv.settings", "com.android.vending", "com.cxinventor.file.explorer", "com.esaba.downloader",
    "com.frogmind.badland", "com.google.android.play.games", "com.google.android.videos", "com.kinopub",
    "com.phlox.tvwebbrowser", "com.spotify.tv.android", "com.stremio.one", "com.vt.tv.ai_sense",
    "com.vt.tv.mediacenter", "com.vt.tv.mobiledeviceconnectiontips", "com.vt.tv.singlelisten",
    "com.vt.tv.tvcenter", "org.smarttube.beta", "org.xbmc.kodi",
}


def test_every_projector_app_has_an_icon():
    assert APPS <= {f.stem for f in ICONS.glob("*.png")}


def test_every_icon_is_a_cut_out_with_clear_corners():
    for f in ICONS.glob("*.png"):
        alpha = np.asarray(Image.open(f).convert("RGBA"))[..., 3]
        assert max(alpha[0, 0], alpha[0, -1], alpha[-1, 0], alpha[-1, -1]) < 20, f.name
        cover = (alpha > 128).mean()
        assert 0.15 < cover < 0.95, (f.name, cover)
        assert max(alpha.shape) <= 256, f.name
