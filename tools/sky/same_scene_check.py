"""FLEET-681: how often the vision judge (vision.same_scene) rates an edit the photo's own scene, on cached
pictures with a known answer. Picture 1 is what best_edit compares with: the pack's source photo
(<pid>_edit.jpg). Each pair and judge is one real call to the local vision model, so take the GPU first:

~/.local/bin/gpu acquire same-scene --prio 6 --mib 9000 --wait 3600
tools/sky/.venv/bin/python tools/sky/same_scene_check.py [vision.py ...]
~/.local/bin/gpu release same-scene

With no argument it judges with this directory's vision.py; each argument is a vision.py to compare.
"""

import importlib.util
import sys
from pathlib import Path

import numpy as np
from PIL import Image

WORK = Path.home() / ".cache/cleanyourtv-sky"
OLD = Path.home() / ".cache"
# Edits that keep the scene: blue-hour and night edits, graded fallbacks and a daylight edit.
GOOD = (
    ("RoseIsland/RoseIsland_edit.jpg", "RoseIsland/night.jpg"),
    ("RoseIsland/RoseIsland_edit.jpg", "RoseIsland/blue.jpg"),
    ("EmperorAntarctica/EmperorAntarctica_edit.jpg", "EmperorAntarctica/blue.jpg"),
    ("TrianaSpain/TrianaSpain_edit.jpg", "TrianaSpain/blue.jpg"),
    ("BlueHK/BlueHK_edit.jpg", "BlueHK/blue.jpg"),
    ("QuiraingSkye/QuiraingSkye_edit.jpg", "QuiraingSkye/night.jpg"),
    ("FaceCanyon/FaceCanyon_edit.jpg", "FaceCanyon/night.jpg"),
    ("EmperorAntarctica/EmperorAntarctica_edit.jpg", "EmperorAntarctica/day.jpg"),
)
# Edits with another scene: Megaptera's dusk shows another pose of the whale and a second one (FLEET-354,
# FLEET-413), NorthWindow's night paints a lit town on the bare land, and a picture of another pack.
BAD = (
    ("Megaptera/Megaptera_edit.jpg", OLD / "fleet-354-old2/Megaptera/dusk.jpg"),
    ("NorthWindow/NorthWindow_edit.jpg", "NorthWindow/night.jpg"),
    ("VltavaPrague/VltavaPrague_edit.jpg", "QuiraingSkye/night.jpg"),
)


def load(path: str | Path) -> np.ndarray:
    """The picture as RGB at the 1920 px width of the variants."""
    image = Image.open(WORK / path).convert("RGB")
    return np.asarray(image.resize((1920, 1920 * image.height // image.width)))


def judge(vision_py: Path):
    """vision.same_scene of the file at vision_py."""
    spec = importlib.util.spec_from_file_location(
        f"vision_{abs(hash(vision_py))}", vision_py
    )
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.same_scene


def main():
    """One line per pair and judge, then the share of same=True on the good and on the bad pairs."""
    files = [Path(a).resolve() for a in sys.argv[1:]] or [
        Path(__file__).with_name("vision.py")
    ]
    for vision_py in files:
        same_scene = judge(vision_py)
        print(f"judge {vision_py}", flush=True)
        for label, pairs in (("good", GOOD), ("bad", BAD)):
            same = 0
            for day, variant in pairs:
                verdict = same_scene(load(day), load(variant))
                same += verdict
                print(f"  {label} {variant}: same={verdict}", flush=True)
            print(f"  {label}: same=True {same}/{len(pairs)}", flush=True)


if __name__ == "__main__":
    main()
