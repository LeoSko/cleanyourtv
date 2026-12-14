"""Questions to the local vision model (Ollama) about the sky pictures: the time of day of a photo, whether
an edit keeps the photo's scene, and whether it paints a sun."""

import base64
import io
import json
import os
import time
import urllib.error
import urllib.request

import numpy as np
from PIL import Image, ImageOps

OLLAMA = os.getenv("OLLAMA_URL", "http://localhost:11434")
VISION = os.getenv("SKY_VISION_MODEL", "huihui_ai/qwen3-vl-abliterated:8b-instruct")


def ask_vision(question: str, *images: Image.Image) -> str:
    """The local vision model's short answer about the images, in lower case."""
    encoded = []
    for image in images:
        small = image.copy()
        small.thumbnail((512, 512))
        buf = io.BytesIO()
        small.convert("RGB").save(buf, "JPEG", quality=85)
        encoded.append(base64.b64encode(buf.getvalue()).decode())
    body = {
        "model": VISION,
        "stream": False,
        "keep_alive": 0,
        # without num_ctx the server loaded this model at 131072 tokens: an 18 GB cache on the 16 GB card,
        # llama-server exited and the answer was HTTP 500 (FLEET-599); two 512 px images need ~2k
        "options": {"temperature": 0, "num_predict": 8, "num_ctx": 4096},
        "messages": [
            {
                "role": "user",
                "content": question,
                "images": encoded,
            }
        ],
    }
    request = urllib.request.Request(
        f"{OLLAMA}/api/chat",
        json.dumps(body).encode(),
        {"Content-Type": "application/json"},
    )
    # keep_alive 0 frees the card for the GPU build; a load right after the last unload can fail GPU
    # discovery (HTTP 500, FLEET-599): one more try once the unload is through
    for attempt in (1, 2):
        try:
            with urllib.request.urlopen(request, timeout=900) as r:
                return json.loads(r.read())["message"]["content"].strip().lower()
        except urllib.error.HTTPError as e:
            if e.code != 500 or attempt == 2:
                raise
            time.sleep(5)


def vision_says(answer: str, question: str, *images: Image.Image) -> bool:
    """Whether the local vision model's answer about the images starts with answer."""
    return ask_vision(question, *images).startswith(answer)


def in_daylight(image: Image.Image) -> bool:
    """Whether the photo shows full day, by the local vision model; a sunrise photo would look early all day."""
    return vision_says(
        "day",
        "When was this photo taken? Look at the light in the sky and on the land. Answer with one word:"
        " day (sun well above the horizon, daylight), sunrise, sunset, twilight (blue hour), or night.",
        image,
    )


def from_above(image: Image.Image) -> bool:
    """Whether the photo looks straight down from above, by the local vision model: an aerial or drone view
    is one distance from the camera. On ten known packs it named only the bridge from above (SKY-78)."""
    return vision_says(
        "yes",
        "Is this photo taken looking straight down from above (an aerial or drone view onto the ground or"
        " the sea), so that the whole picture is about one distance from the camera? Answer yes or no.",
        image,
    )


def same_scene(day: np.ndarray, variant: np.ndarray) -> bool:
    """Whether the edit shows the photo's own scene, by the local vision model. ECC on edges passes an edit
    that keeps the horizon and paints houses or a city on it (FLEET-413).

    In colour the model answered "different" for nearly every blue-hour, night and daylight edit, however
    well it kept the scene: it judged the change of light. Both pictures go as equalized greys, so only the
    shapes are left to compare. On the pairs of same_scene_check.py known-good edits passed 7 of 8 (in colour
    5 of 8) and known-bad 0 of 3 (in colour 1 of 3) (FLEET-681)."""
    return ask_vision(
        "Picture 1 is a photo. Picture 2 should be the same photo with only the light changed to another time"
        " of day. Look at each part of picture 2 where picture 1 shows open sky or water: does picture 2 put"
        " land, rocks, plants, buildings, houses, a town or lamps there? Then compare the objects, their shapes"
        " and where they are. Ignore the colours, the light and the clouds. Answer with one word: same, if"
        " picture 2 shows the same objects in the same places and adds nothing, else different.",
        ImageOps.equalize(Image.fromarray(day).convert("L")),
        ImageOps.equalize(Image.fromarray(variant).convert("L")),
    ).startswith("same")


def shows_sun(variant: np.ndarray) -> bool:
    """Whether the edit shows the sun's disc, by the local vision model. The launcher draws the real sun, so a
    painted one shows two; a dawn or dusk prompt paints one whatever it says about the sun (FLEET-354)."""
    return ask_vision(
        "Look at the sky in this photo. Is the sun itself visible: a bright round disc or a half disc on the"
        " horizon, not only a glow or bright clouds? Answer with one word: yes or no.",
        Image.fromarray(variant),
    ).startswith("yes")
