"""Questions to the local vision model (Ollama) about the sky pictures: the time of day of a photo, and whether
an edit keeps the photo's scene."""

import base64
import io
import json
import os
import urllib.request

import numpy as np
from PIL import Image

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
        "options": {"temperature": 0, "num_predict": 8},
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
    with urllib.request.urlopen(request, timeout=900) as r:
        return json.loads(r.read())["message"]["content"].strip().lower()


def in_daylight(image: Image.Image) -> bool:
    """Whether the photo shows full day, by the local vision model; a sunrise photo would look early all day."""
    return ask_vision(
        "When was this photo taken? Look at the light in the sky and on the land. Answer with one word:"
        " day (sun well above the horizon, daylight), sunrise, sunset, twilight (blue hour), or night.",
        image,
    ).startswith("day")


def same_scene(day: np.ndarray, variant: np.ndarray) -> bool:
    """Whether the edit shows the photo's own scene, by the local vision model. ECC on edges passes an edit
    that keeps the horizon and paints houses or a city on it (FLEET-413)."""
    return ask_vision(
        "Picture 1 is a photo. Picture 2 should be the same photo with only the light changed to another time"
        " of day. Look at each part of picture 2 where picture 1 shows open sky or water: does picture 2 put"
        " land, rocks, plants, buildings, houses, a town or lamps there? Then compare the objects, their shapes"
        " and where they are. Ignore the colours, the light and the clouds. Answer with one word: same, if"
        " picture 2 shows the same objects in the same places and adds nothing, else different.",
        Image.fromarray(day),
        Image.fromarray(variant),
    ).startswith("same")
