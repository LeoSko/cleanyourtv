"""The pack's masks with no model, for the tests of make_packs.finish."""

import numpy as np

import make_packs


def masks(monkeypatch, sky_mask):
    """sky_mask gives the sky; the depth is the sky, the land is the segmenter's, no object matte, and no
    photo is from above."""
    monkeypatch.setattr(make_packs.layers, "sky_mask", sky_mask)
    monkeypatch.setattr(make_packs.layers, "depth_map", lambda _image, sky: sky)
    monkeypatch.setattr(make_packs.layers, "near_land", lambda sky, _image: sky <= 127)
    monkeypatch.setattr(
        make_packs.layers, "object_matte", lambda image: np.zeros(image.size[::-1])
    )
    monkeypatch.setattr(make_packs, "from_above", lambda _image: False)
