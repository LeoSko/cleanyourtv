"""Publishes a made sky pack to contabo, where the screens read it (docs/live-sky.md)."""

import json
import os
import shlex
import subprocess
from pathlib import Path

import comfy

HOST = os.getenv("TV_PUBLISH_HOST", "root@80.241.209.41")
REMOTE = os.getenv("TV_PUBLISH_DIR", "/opt/tg-intel/data/tv") + "/sky"


def pack_files(pack: Path) -> list[Path]:
    """The files the screens read: scene.json, the masks and each variant in both sizes."""
    return [
        p
        for p in pack.iterdir()
        if p.name in {"scene.json", "sky.png", "depth.png"}
        or p.stem.split("_")[0] in comfy.PROMPTS.keys() | {"day"}
    ]


def upload(pack: Path, newest_first: list[str]) -> int:
    """Copies the pack into a temp directory on contabo, renames it into place and lists it in index.json;
    returns the published rev.

    index.json "order" lists the packs by Bing's days, newest first: the screens start a new day on order[0]
    and Next walks the list (tg-intel dash_tv.sky_next).
    """
    pid = pack.name
    tmp = f"{REMOTE}/.{pid}.part"
    subprocess.run(["ssh", HOST, f"rm -rf {tmp} && mkdir -p {tmp}/wide"], check=True)
    subprocess.run(
        ["scp", "-q", *map(str, pack_files(pack)), f"{HOST}:{tmp}/"], check=True
    )
    if (pack / "wide" / "scene.json").is_file():
        wide = pack_files(pack / "wide")
        subprocess.run(
            ["scp", "-q", *map(str, wide), f"{HOST}:{tmp}/wide/"], check=True
        )
    rev = json.loads((pack / "scene.json").read_text())["rev"]
    script = (
        "import json, os, shutil, sys\n"
        "root, pid, rev, bing = sys.argv[1], sys.argv[2], int(sys.argv[3]), json.loads(sys.argv[4])\n"
        "shutil.rmtree(f'{root}/{pid}', ignore_errors=True)\n"
        "os.rename(f'{root}/.{pid}.part', f'{root}/{pid}')\n"
        "path = f'{root}/index.json'\n"
        "index = json.load(open(path)) if os.path.exists(path) else {'packs': {}}\n"
        "index['packs'][pid] = rev\n"
        "old = [p for p in index.get('order', []) if p not in bing]\n"
        "index['order'] = [p for p in bing + old if p in index['packs']]\n"
        "open(path + '.tmp', 'w').write(json.dumps(index))\n"
        "os.replace(path + '.tmp', path)\n"
    )
    subprocess.run(
        [
            "ssh",
            HOST,
            "python3",
            "-",
            REMOTE,
            pid,
            str(rev),
            shlex.quote(json.dumps(newest_first)),
        ],
        input=script,
        text=True,
        check=True,
    )
    return rev
