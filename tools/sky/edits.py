"""The AI time-of-day edit of a pack's day picture that passes every gate: it keeps the framing (ECC), the
scene (the vision model), paints no disc in the sky (FLEET-682) and, at dawn and dusk, no sun (FLEET-354)."""

import io
import logging

import comfy
import cv2
import layers
import numpy as np
from PIL import Image
from vision import same_scene, shows_sun

# Ideogram 4.6 Dev on the 16 GB card (SKY-75): a 4 MP edit takes 80-100 s, an 8 MP one 200-230 s, with the
# same detail once Real-ESRGAN brings the 4 MP edit to the day picture's size. 2 MP paints artifacts.
EDIT_MEGAPIXELS = 4.0
# An edit that re-frames the scene ghosts in the blend; the night's own ECC sits near 0.55-0.6. Under 0.5
# the vision model passed only Megaptera's dusk at 0.454, another pose of the whale with a painted sun, and
# 5 of 6 edits there were another scene; its dawn at 0.482 showed a whale body and two suns (FLEET-413).
MIN_ECC = 0.5
TRIES = 3
# Variants whose edit paints a sun near the horizon: the launcher draws the real one (FLEET-354).
SUNLESS = ("dawn", "dusk")
# A painted moon or sun in any variant's sky (FLEET-682): Megaptera's blue edit painted a green disc where the
# day shows plain sky, and the vision model is asked about a sun only at dawn and dusk. At DISC_HEIGHT px high,
# a pixel stands out when its Lab colour is over DISC_EDGE from its surroundings (a Gaussian of DISC_BLUR).
# A blob of such pixels is a disc when it holds DISC_PX pixels or more, fills DISC_FILL of its box, its box
# sides differ by at most DISC_RATIO, it stands out by DISC_STEP on average, and the day stands out there by
# under a third of that. Megaptera's disc stands out by 35; the boldest round cloud of 161 good variants by 18.
DISC_HEIGHT = 270
DISC_BLUR = 12
DISC_EDGE = 12
DISC_PX = 60
DISC_FILL = 0.6
DISC_RATIO = 1.6
DISC_STEP = 25
log = logging.getLogger(__name__)


def _stand_out(rgb: np.ndarray) -> np.ndarray:
    """Per pixel at DISC_HEIGHT, how far its Lab colour lies from its surroundings."""
    width = round(DISC_HEIGHT * rgb.shape[1] / rgb.shape[0])
    small = cv2.resize(rgb, (width, DISC_HEIGHT), interpolation=cv2.INTER_AREA)
    lab = cv2.cvtColor(small, cv2.COLOR_RGB2LAB).astype(np.float32)
    return np.linalg.norm(lab - cv2.GaussianBlur(lab, (0, 0), DISC_BLUR), axis=2)


def painted_disc(day: np.ndarray, variant: np.ndarray) -> bool:
    """Whether the variant shows a round blob of its own colour that the day does not: a painted moon or sun."""
    step, day_step = _stand_out(variant), _stand_out(day)
    count, labels, stats, _ = cv2.connectedComponentsWithStats(
        (step > DISC_EDGE).astype(np.uint8)
    )
    for i in range(1, count):
        _, _, w, h, px = stats[i]
        if px < DISC_PX or px < DISC_FILL * w * h or max(w, h) > DISC_RATIO * min(w, h):
            continue
        blob = labels == i
        own = float(step[blob].mean())
        if own >= DISC_STEP and day_step[blob].mean() < own / 3:
            return True
    return False


def best_edit(
    server: comfy.Comfy,
    uploaded: str,
    prompt: str,
    seed: int,
    day: np.ndarray,
    size: tuple[int, int] | None = None,
    sunless: bool = False,
):
    """The first of up to TRIES seeds whose edit keeps the framing (ECC >= MIN_ECC) and the scene (same_scene),
    paints no disc in the sky (painted_disc), and with sunless no sun (shows_sun), aligned on day; None when
    none does."""
    for attempt in range(TRIES):
        edited = np.asarray(
            Image.open(
                io.BytesIO(
                    server.edit(
                        uploaded,
                        prompt,
                        seed + 10 * attempt,
                        EDIT_MEGAPIXELS,
                        size or (day.shape[1], day.shape[0]),
                    )
                )
            ).convert("RGB")
        )
        aligned, score = layers.align(edited, day)
        if score >= MIN_ECC and painted_disc(day, aligned):
            log.info("edit seed %d: ECC %.3f, painted disc", seed + 10 * attempt, score)
            continue
        if score >= MIN_ECC:
            # The vision model and the edit model do not fit in VRAM at once.
            server.free()
        same = score >= MIN_ECC and same_scene(day, aligned)
        sun = same and sunless and shows_sun(aligned)
        log.info(
            "edit seed %d: ECC %.3f, same scene: %s, painted sun: %s",
            seed + 10 * attempt,
            score,
            same,
            sun,
        )
        if same and not sun:
            return aligned
    return None
