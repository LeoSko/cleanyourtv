"""Masks and alignment for a sky pack (docs/live-sky.md): the sky mask, the depth map, the horizon,
the warp of each AI variant onto the original, so a pixel is the same place in every picture, and
the check that a widened picture's new sides continue it."""

import cv2
import numpy as np
import torch
from PIL import Image, ImageOps
from transformers import AutoModelForImageSegmentation, pipeline

# ADE20K has a "sky" class; the SegFormer B5 checkpoint is open and small enough to share the GPU.
SEGMENTER = "nvidia/segformer-b5-finetuned-ade-640-640"
DEPTH = "depth-anything/Depth-Anything-V2-Small-hf"
# The main object's exact outline (fur, a beak): the depth model's edge cuts through it, so part of the object
# stays far while the rest moves with the camera and leaves a ghost copy (SKY-76).
MATTE = "ZhengPeng7/BiRefNet"
MATTE_SIDE = 1024
# A widened side must continue the picture beside it: the outpaint at times paints a stock mountain lake,
# hands the blurred bands back, or copies the mirrored band it starts from (FLEET-366). Per side, at 1/8 size:
# the overlap of its a*b* colours with the picture's edge band, its edge detail against that band's, and its
# correlation with that band mirrored.
MIN_COLOUR = 0.85
MIN_DETAIL = 0.4
MAX_MIRROR = 0.85
# Bodies on a flat field (layers.flat_bodies, FLEET-597): the depth model gives a body's thin head and its rim
# less depth than its middle, and the parallax bends it. Slopes are in depth ranges per picture height.
# A body is bounded by a slope over BODY_EDGE, stands BODY_LIFT nearer than the ground of its row, and is no
# ground ramp (nearer downwards by BODY_RAMP or more). Over BODY_SPREAD of depth it is a slope, not a body:
# the wide band (make_packs.band_wide) cuts the front bird's feet off, and its depth runs 0.26 down its body.
BODY_EDGE = 2.0
BODY_RAMP = 1.5
BODY_LIFT = 0.03
BODY_SPREAD = 0.3
BODY_MIN_PX = 30
# The depth model reads the sky as one far wall (0.11 on EmperorAntarctica, the median depth under the
# segmenter's sky): a pixel it puts SNOW_NEAR nearer than that is land, where the segmenter's coarse edge reads
# the rim of a dark wing or a far head as sky (FLEET-600).
SNOW_NEAR = 0.04
# A land pixel within RIM_PX (mask pixels) of the open sky whose colour is within RIM_COLOUR of the sky's
# colour round it (a Gaussian of RIM_BLUR) is sky: the depth model's edge lies a little outside the land.
RIM_PX = 6
# layers.near_land: land is nearer than the depth's opening by this kernel (mask pixels), 4 % of the width.
LOCAL_PX = 41
RIM_COLOUR = 0.06
RIM_BLUR = 8
# The depth of the object's outline (layers.snap_edges): a matte pixel takes the object's depth from within
# SNAP_PX mask pixels, and the object's depth spills SNAP_PX past the matte at most; a spill pixel is one within
# SPILL of the object's depth there. A matte of under MATTE_MIN or over MATTE_MAX of the picture is no object.
SNAP_PX = 12
SPILL = 0.12
# The step from the object to what lies behind its spill: under it, the object stands on the ground there.
STEP_BEHIND = 0.25
MATTE_MIN = 0.003
MATTE_MAX = 0.6
# The sky mask's soft edge: a Gaussian of this sigma in mask pixels.
SKY_BLUR = 1.5
# Land smaller than this, in mask pixels, is a speck in the sky.
SPECK_PX = 25


# The quick pack of a new picture runs with no GPU lease (make_packs.quick_pack): its models stay on the CPU.
CPU = False


def _device():
    return 0 if torch.cuda.is_available() and not CPU else -1


def mask_size(day: Image.Image) -> tuple[int, int]:
    """The masks are a quarter of the picture: 960x540 for 16:9 4K, 1920x540 for the wide 32:9."""
    return day.width // 4, day.height // 4


def sky_mask(day: Image.Image) -> np.ndarray:
    """8-bit sky mask at mask_size, 255 for sky, with a soft edge."""
    segment = pipeline("image-segmentation", model=SEGMENTER, device=_device())
    small = day.resize(mask_size(day), Image.LANCZOS)
    sky = next((s["mask"] for s in segment(small) if s["label"] == "sky"), None)
    if sky is None:
        return np.zeros(mask_size(day)[::-1], np.uint8)
    mask = np.asarray(sky, np.uint8)
    return cv2.GaussianBlur(mask, (0, 0), SKY_BLUR)


def near_land(sky: np.ndarray, day: Image.Image, local: bool = True) -> np.ndarray:
    """The land in the sky mask by the depth model: a pixel it puts SNOW_NEAR nearer than the sky round it.
    The segmenter reads a grey blurred backdrop as sky, and cut the twigs in front of it into pieces that
    moved apart in the drift (SKY-78). local: nearer than the depth's opening by LOCAL_PX, so twigs and
    bodies count and a smooth slope of the backdrop stays sky; land in the backdrop tinted no clouds and
    showed as grey patches. Else nearer than the sky's median: on snow the segmenter reads a whole snow field
    and white fur as sky (FLEET-597)."""
    rel = relative_depth(day)
    if local:
        kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (LOCAL_PX, LOCAL_PX))
        base = cv2.morphologyEx(rel, cv2.MORPH_OPEN, kernel)
    else:
        base = np.median(rel[sky > 127])
    land = (sky <= 127) | (rel > base + SNOW_NEAR)
    # Specks of land in the sky would hold back sky: they go. An opening of the land took thin beaks too,
    # and a beak tip read as sky stayed behind when the head moved (FLEET-622).
    count, labels, stats, _ = cv2.connectedComponentsWithStats(
        land.astype(np.uint8), connectivity=8
    )
    land = np.isin(
        labels, [i for i in range(1, count) if stats[i, cv2.CC_STAT_AREA] >= SPECK_PX]
    )
    if local:
        land &= ~far_islands(land & (rel < base + SNOW_NEAR), rel, sky)
    colour = (
        np.asarray(
            day.convert("RGB").resize(sky.shape[::-1], Image.LANCZOS), np.float32
        )
        / 255
    )
    return land & ~sky_coloured_rim(land, colour, ~land)


def far_islands(flat: np.ndarray, rel: np.ndarray, sky: np.ndarray) -> np.ndarray:
    """Islands of flat land (land no nearer than the depth round it), clear of the picture's edges, that the
    depth model puts at the sky's depth: the segmenter's land patches in a blurred backdrop, also where they
    touch a twig. With no clouds tinted on them, they showed as grey shapes beside the bird (SKY-78)."""
    behind = np.median(rel[sky > 127]) if (sky > 127).any() else 0.0
    count, labels, stats, _ = cv2.connectedComponentsWithStats(
        flat.astype(np.uint8), connectivity=8
    )
    h, w = flat.shape
    islands = np.zeros_like(flat)
    for i in range(1, count):
        x, y, bw, bh = stats[i, :4]
        if x == 0 or y == 0 or x + bw == w or y + bh == h:
            continue
        part = labels == i
        if np.percentile(rel[part], 75) < behind + SNOW_NEAR:
            islands |= part
    return islands


def open_sky(sky: np.ndarray, day: Image.Image) -> np.ndarray:
    """The sky mask with only the open sky: the sky the segmenter reads, connected to the picture's top edge
    through pixels that are not land (layers.near_land); the depth model draws the land's edge (FLEET-600).
    Sky under a beak stays sky: a cut of each column below its first land turned it into a block of land
    (FLEET-622)."""
    return np.where(connected(~near_land(sky, day, local=False)), sky, 0).astype(
        np.uint8
    )


def connected(open_: np.ndarray) -> np.ndarray:
    """The open pixels connected to the top row through open pixels."""
    _, labels = cv2.connectedComponents(open_.astype(np.uint8), connectivity=4)
    return open_ & np.isin(labels, np.unique(labels[0][open_[0]]))


def sky_coloured_rim(
    land: np.ndarray, colour: np.ndarray, sky: np.ndarray
) -> np.ndarray:
    """Land pixels within RIM_PX of the sky that have the colour of the sky near them: the depth model's edge
    runs a few pixels outside a head. Tinted as land, that ring shows as a pale ghost of the head when the
    parallax moves the head off it (FLEET-622)."""
    weight = cv2.GaussianBlur(sky.astype(np.float32), (0, 0), RIM_BLUR)
    near = (
        cv2.GaussianBlur(colour * sky[..., None], (0, 0), RIM_BLUR)
        / np.maximum(weight, 1e-3)[..., None]
    )
    edge = cv2.distanceTransform(land.astype(np.uint8), cv2.DIST_L2, 3) <= RIM_PX
    return (
        land
        & edge
        & (weight > 0.05)
        & (np.abs(colour - near).max(axis=-1) < RIM_COLOUR)
    )


def object_matte(day: Image.Image) -> np.ndarray:
    """The main object's matte at mask_size, 0 to 1; all 0 when the picture has no single main object.
    On the CPU: the packs run it inside the ComfyUI session, and the edit model holds the VRAM. A wide picture
    goes in two halves, so the square input does not squeeze it 3.5x."""
    model = (
        AutoModelForImageSegmentation.from_pretrained(MATTE, trust_remote_code=True)
        .float()
        .eval()
    )
    halves = 2 if day.width > 2 * day.height else 1
    side = day.width // halves
    parts = []
    for k in range(halves):
        half = day.convert("RGB").crop((k * side, 0, (k + 1) * side, day.height))
        rgb = (
            np.asarray(
                half.resize((MATTE_SIDE, MATTE_SIDE), Image.BILINEAR), np.float32
            )
            / 255
        )
        x = torch.from_numpy(
            (rgb - [0.485, 0.456, 0.406]) / [0.229, 0.224, 0.225]
        ).permute(2, 0, 1)
        with torch.no_grad():
            parts.append(model(x[None].float())[-1].sigmoid()[0, 0].numpy())
    w, h = mask_size(day)
    matte = np.hstack(
        [cv2.resize(p, (w // halves, h), interpolation=cv2.INTER_AREA) for p in parts]
    )
    share = float((matte > 0.5).mean())
    return matte if MATTE_MIN <= share <= MATTE_MAX else np.zeros_like(matte)


def far_rim(depth: np.ndarray, inside: np.ndarray):
    """The edge band of the object (inside: the matte over 0.5): its kernel, the object's nearest depth in
    reach of each pixel, its rim pixels inside the matte, and the rim pixels SPILL or more farther than that."""
    reach = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * SNAP_PX + 1,) * 2)
    near = cv2.dilate(np.where(inside, depth, 0).astype(np.uint8), reach)
    rim = inside & ~cv2.erode(inside.astype(np.uint8), reach).astype(bool)
    return reach, near.astype(np.int16), rim, rim & (depth < near - SPILL * 255)


def snap_edges(
    depth: np.ndarray, sky: np.ndarray, matte: np.ndarray
) -> tuple[np.ndarray, np.ndarray]:
    """The depth and sky mask with the object's outline taken from the matte. Each piece of the matte whose
    depth spreads under BODY_SPREAD is one body: all of it takes its median depth and is no sky, so the drift
    moves it as one piece. A band of only its rim left a step inside the bird, and the drift folded its crown
    and tore its belly (SKY-78). A pixel just outside within SPILL of the body's depth falls back to what lies
    behind, where that is STEP_BEHIND or more farther. Both at mask_size, 8-bit."""
    inside = matte > 0.5
    count, pieces = cv2.connectedComponents(inside.astype(np.uint8), connectivity=8)
    body = np.zeros(depth.shape, bool)
    snapped = depth.copy()
    for i in range(1, count):
        part = pieces == i
        # The quartiles: the depth model's far rim is a thin share of the piece.
        lo, mid, hi = np.percentile(depth[part], (25, 50, 75))
        if hi - lo < BODY_SPREAD * 255:
            body |= part
            snapped[part] = mid
    if not body.any():
        return depth, sky
    reach, near, _, _ = far_rim(snapped, body)
    behind = cv2.erode(np.where(body, 255, depth).astype(np.uint8), reach)
    # Only where a real depth step lies behind: where the object stands on the ground, the ground beside its
    # feet has its depth by right, and a fall back to the farthest ground in reach dented it.
    step = near - behind.astype(np.int16) > STEP_BEHIND * 255
    spill = ~body & (near > 0) & (np.abs(depth - near) <= SPILL * 255) & step
    snapped = np.where(spill, behind, snapped).astype(np.uint8)
    return snapped, np.where(body, 0, sky).astype(np.uint8)


def flat_bodies(depth: np.ndarray, sky: np.ndarray) -> np.ndarray:
    """The depth map with one depth, its median, for each body that stands on the ground: the parallax then
    moves a body as one piece. The ground of a row is the far end of its land: a body standing on the ground
    is nearer than the ground behind it. Only for bodies on a flat field: elsewhere it cuts a smooth slope (a
    fern, a cliff) into facets."""
    land = sky <= 127
    rel = depth / np.float32(255)
    ground = np.percentile(np.where(land, rel, np.inf), 10, axis=1, method="lower")
    ground = np.minimum.accumulate(ground[::-1])[::-1]
    height = rel.shape[0]
    # The 8-bit steps of a slow ramp read as a slope of 0 or 2 levels a row: smooth them first.
    smooth = cv2.GaussianBlur(rel, (0, 0), 1.5)
    gy = cv2.Sobel(smooth, cv2.CV_32F, 0, 1) / 8 * height
    gx = cv2.Sobel(smooth, cv2.CV_32F, 1, 0) / 8 * height
    body = (
        land
        & (rel > ground[:, None] + BODY_LIFT)
        & (cv2.magnitude(gx, gy) < BODY_EDGE)
        & (gy < BODY_RAMP)
    )
    count, labels, stats, _ = cv2.connectedComponentsWithStats(
        body.astype(np.uint8), connectivity=4
    )
    flat = depth.copy()
    for i in range(1, count):
        x, y, w, h, area = stats[i]
        if area < BODY_MIN_PX:
            continue
        box = flat[y : y + h, x : x + w]
        part = labels[y : y + h, x : x + w] == i
        lo, hi = np.percentile(box[part], [5, 95])
        if hi - lo < BODY_SPREAD * 255:
            box[part] = np.median(box[part])
    return flat


def relative_depth(day: Image.Image) -> np.ndarray:
    """The depth model's depth at mask_size, 0 far to 1 near."""
    estimate = pipeline("depth-estimation", model=DEPTH, device=_device())
    rel = np.asarray(
        estimate(day.resize(mask_size(day), Image.LANCZOS))["depth"], np.float32
    )
    return (rel - rel.min()) / max(float(np.ptp(rel)), 1e-6)


def depth_map(day: Image.Image, sky: np.ndarray) -> np.ndarray:
    """8-bit depth at mask_size: 255 is near, 0 far; the sky is 0."""
    return (relative_depth(day) * 255 * (1 - sky / 255.0)).astype(np.uint8)


def horizon(sky: np.ndarray) -> float:
    """The horizon as a fraction of the height: the median of the lowest sky row in each column with sky."""
    rows = np.arange(sky.shape[0])[:, None]
    has = (sky > 127).any(axis=0)
    if not has.any():
        return 0.0
    lowest = np.where(sky > 127, rows, -1).max(axis=0)[has]
    return float(np.median(lowest) + 1) / sky.shape[0]


def _edges(image: np.ndarray) -> np.ndarray:
    """Gradient magnitude of the local-contrast-normalized gray image: about the same by day and by night."""
    gray = cv2.cvtColor(image, cv2.COLOR_RGB2GRAY).astype(np.float32)
    mean = cv2.GaussianBlur(gray, (0, 0), 8)
    std = np.sqrt(cv2.GaussianBlur((gray - mean) ** 2, (0, 0), 8)) + 4
    norm = (gray - mean) / std
    gx = cv2.Sobel(norm, cv2.CV_32F, 1, 0)
    gy = cv2.Sobel(norm, cv2.CV_32F, 0, 1)
    return cv2.GaussianBlur(cv2.magnitude(gx, gy), (0, 0), 1.0)


def align(variant: np.ndarray, day: np.ndarray) -> tuple[np.ndarray, float]:
    """Warps the variant onto day (same size RGB arrays) with an ECC homography on edge maps.

    Returns the warped variant and the ECC score (1 is a perfect match). A failed fit returns the
    variant only resized: the model kept the framing well enough, or the night is too dark to match.
    """
    height, width = day.shape[:2]
    variant = cv2.resize(variant, (width, height), interpolation=cv2.INTER_LANCZOS4)
    scale = 960 / width
    small = (960, round(height * scale))
    a = _edges(cv2.resize(day, small, interpolation=cv2.INTER_AREA))
    b = _edges(cv2.resize(variant, small, interpolation=cv2.INTER_AREA))
    warp = np.eye(3, dtype=np.float32)
    criteria = (cv2.TERM_CRITERIA_EPS | cv2.TERM_CRITERIA_COUNT, 200, 1e-6)
    try:
        score, warp = cv2.findTransformECC(
            a, b, warp, cv2.MOTION_HOMOGRAPHY, criteria, None, 5
        )
    except cv2.error:
        return variant, 0.0
    to_full = np.diag([1 / scale, 1 / scale, 1]).astype(np.float32)
    full = to_full @ warp @ np.linalg.inv(to_full)
    flags = cv2.INTER_LANCZOS4 | cv2.WARP_INVERSE_MAP
    return cv2.warpPerspective(
        variant, full, (width, height), flags=flags, borderMode=cv2.BORDER_REFLECT
    ), float(score)


def wide_mismatch(wide: Image.Image, day16: Image.Image) -> str:
    """Why the widened picture's new sides do not continue the 16:9 picture, or "" when both sides do."""
    w = wide.convert("RGB").resize((wide.width // 8, wide.height // 8)).convert("LAB")
    d = (
        day16.convert("RGB")
        .resize((day16.width // 8, day16.height // 8))
        .convert("LAB")
    )
    side = (w.width - d.width) // 2

    def colours(lab: np.ndarray) -> np.ndarray:
        hist = np.histogram2d(
            lab[..., 1].ravel(), lab[..., 2].ravel(), 16, [[0, 256], [0, 256]]
        )[0]
        return hist / hist.sum()

    def detail(lum: np.ndarray) -> float:
        return np.abs(np.diff(lum, axis=1)).mean() + np.abs(np.diff(lum, axis=0)).mean()

    for name, new, band in (
        ("left", w.crop((0, 0, side, w.height)), d.crop((0, 0, side, d.height))),
        (
            "right",
            w.crop((w.width - side, 0, w.width, w.height)),
            d.crop((d.width - side, 0, d.width, d.height)),
        ),
    ):
        a, b = np.asarray(new, float), np.asarray(band, float)
        colour = float(np.sqrt(colours(a) * colours(b)).sum())
        sharp = detail(a[..., 0]) / max(detail(b[..., 0]), 1e-6)
        small = (side // 4, w.height // 4)
        mirror = float(
            np.corrcoef(
                np.asarray(new.getchannel("L").resize(small), float).ravel(),
                np.asarray(
                    ImageOps.mirror(band.getchannel("L")).resize(small), float
                ).ravel(),
            )[0, 1]
        )
        if colour < MIN_COLOUR or sharp < MIN_DETAIL or mirror > MAX_MIRROR:
            return f"{name} side: colours {colour:.2f}, detail {sharp:.2f}, mirror {mirror:.2f}"
    return ""
