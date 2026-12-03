"""Each drawn logo of a published set floats free on the background (FLEET-686).

SKY_ICONS=path/to/icons/<pack> pytest tools/sky/test_icons.py   # one test per icon
python tools/sky/test_icons.py path/to/icons/<pack>              # the table, exit 1 when one fails
"""

import os
import sys
from pathlib import Path

import pytest
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_icons

FOLDER = os.getenv("SKY_ICONS")
ICONS = sorted(Path(FOLDER).glob("*.png")) if FOLDER else []


@pytest.mark.skipif(not FOLDER, reason="SKY_ICONS names no icon folder")
@pytest.mark.parametrize("icon", ICONS, ids=[p.stem for p in ICONS])
def test_the_logo_floats_free(icon):
    assert make_icons.flaws(Image.open(icon), icon.stem) == []


if __name__ == "__main__":
    failed = 0
    for icon in sorted(Path(sys.argv[1]).glob("*.png")):
        found = make_icons.flaws(Image.open(icon), icon.stem)
        failed += bool(found)
        print(f"{icon.stem:40} {'FAIL ' + '; '.join(found) if found else 'ok'}")
    print(f"{failed} of {len(list(Path(sys.argv[1]).glob('*.png')))} fail")
    sys.exit(1 if failed else 0)
