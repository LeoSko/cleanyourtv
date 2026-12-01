"""The AI time-of-day edit of a pack's day picture that passes every gate: it keeps the framing (ECC), the
scene (the vision model) and, at dawn and dusk, paints no sun (FLEET-354)."""

import io
import logging

import numpy as np
from PIL import Image

import comfy
import layers
from vision import same_scene, shows_sun

EDIT_MEGAPIXELS = 8.0
# An edit that re-frames the scene ghosts in the blend; the night's own ECC sits near 0.55-0.6. Under 0.5
# the vision model passed only Megaptera's dusk at 0.454, another pose of the whale with a painted sun, and
# 5 of 6 edits there were another scene; its dawn at 0.482 showed a whale body and two suns (FLEET-413).
MIN_ECC = 0.5
TRIES = 3
# Variants whose edit paints a sun near the horizon: the launcher draws the real one (FLEET-354).
SUNLESS = ("dawn", "dusk")
log = logging.getLogger(__name__)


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
    and with sunless paints no sun (shows_sun), aligned on day; None when none does."""
    for attempt in range(TRIES):
        edited = np.asarray(
            Image.open(
                io.BytesIO(
                    server.edit(
                        uploaded, prompt, seed + 10 * attempt, EDIT_MEGAPIXELS, size
                    )
                )
            ).convert("RGB")
        )
        aligned, score = layers.align(edited, day)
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
