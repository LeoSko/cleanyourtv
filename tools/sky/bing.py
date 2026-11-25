"""The Bing daily pictures the launcher can show: its HPImageArchive, as the launcher's DailyWallpaper reads it,
and each picture's photo."""

import json
import urllib.request
from pathlib import Path

from PIL import Image

ARCHIVE = "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&idx=0&mkt=en-US"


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


def source_image(pack: Path, url: str, size: tuple[int, int]) -> Image.Image:
    """The Bing picture, downloaded once into pack/source.jpg, cropped to 16:9 at size."""
    pack.mkdir(parents=True, exist_ok=True)
    source = pack / "source.jpg"
    if not source.is_file():
        urllib.request.urlretrieve(url, source)
    image = Image.open(source).convert("RGB")
    w, h = image.size
    cw, ch = min(w, h * 16 // 9), min(h, w * 9 // 16)
    left, top = (w - cw) // 2, (h - ch) // 2
    return image.crop((left, top, left + cw, top + ch)).resize(size, Image.LANCZOS)
