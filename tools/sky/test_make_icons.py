"""make_icons.cut_out (FLEET-501): the drawn logo leaves its white ground, white inside the logo stays."""

import io

import numpy as np
from PIL import Image, ImageDraw

import make_icons


def png(image):
    out = io.BytesIO()
    image.save(out, "PNG")
    return out.getvalue()


def test_the_white_ground_goes_and_white_inside_the_logo_stays():
    image = Image.new("RGB", (1024, 1024), "white")
    draw = ImageDraw.Draw(image)
    draw.ellipse((200, 200, 820, 820), fill=(140, 90, 40))
    draw.ellipse((450, 450, 570, 570), fill="white")
    alpha = np.asarray(make_icons.cut_out(png(image)))[..., 3]
    assert max(alpha.shape) == make_icons.SIDE
    assert alpha[0, 0] == 0
    assert alpha[alpha.shape[0] // 2, alpha.shape[1] // 2] == 255


def test_a_square_of_scenery_gives_no_icon():
    image = Image.new("RGB", (1024, 1024), "white")
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle((150, 150, 870, 870), radius=60, fill=(110, 80, 50))
    assert make_icons.cut_out(png(image)) is None


def test_the_white_inside_a_ring_is_cleared():
    image = Image.new("RGB", (1024, 1024), "white")
    draw = ImageDraw.Draw(image)
    draw.ellipse((150, 150, 870, 870), fill=(30, 200, 90))
    draw.ellipse((300, 300, 720, 720), fill="white")
    draw.polygon([(450, 420), (450, 600), (600, 510)], fill=(30, 200, 90))
    alpha = np.asarray(make_icons.cut_out(png(image)))[..., 3]
    assert alpha[alpha.shape[0] // 2, alpha.shape[1] // 4] == 0
    assert alpha[alpha.shape[0] // 2, alpha.shape[1] // 2] == 255


def test_a_white_play_triangle_in_the_logo_stays():
    image = Image.new("RGB", (1024, 1024), "white")
    draw = ImageDraw.Draw(image)
    draw.polygon([(512, 120), (900, 512), (512, 900), (124, 512)], fill=(90, 80, 220))
    draw.polygon([(420, 330), (420, 690), (660, 510)], fill="white")
    alpha = np.asarray(make_icons.cut_out(png(image)))[..., 3]
    assert alpha[alpha.shape[0] // 2, alpha.shape[1] // 2] == 255


def test_a_sticker_keeps_its_white_outline_and_white_triangle():
    image = Image.new("RGB", (1024, 1024), "white")
    draw = ImageDraw.Draw(image)
    diamond = [(512, 80), (944, 512), (512, 944), (80, 512)]
    draw.polygon(diamond, fill=(20, 20, 20))
    draw.polygon([(512, 96), (928, 512), (512, 928), (96, 512)], fill="white")
    draw.polygon([(512, 150), (874, 512), (512, 874), (150, 512)], fill=(90, 80, 220))
    draw.polygon([(420, 330), (420, 690), (660, 510)], fill="white")
    rgba = np.asarray(make_icons.cut_out(png(image)))
    middle = rgba.shape[0] // 2
    assert rgba[middle, middle, 3] == 255
    outline = rgba[middle, : rgba.shape[1] // 8]
    assert ((outline[:, 3] == 255) & (outline[:, :3].min(-1) > 240)).any()


def test_only_youtube_may_be_a_rounded_rectangle():
    image = Image.new("RGB", (1024, 1024), "white")
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle((150, 250, 870, 770), radius=120, fill=(220, 30, 30))
    draw.polygon([(420, 330), (420, 690), (660, 510)], fill="white")
    assert make_icons.cut_out(png(image)) is None
    assert make_icons.cut_out(png(image), make_icons.YOUTUBE) is not None


def test_an_app_without_a_clean_cut_out_is_recorded_and_leaves_the_index(
    monkeypatch, tmp_path
):
    square = Image.new("RGB", (1024, 1024), "white")
    ImageDraw.Draw(square).rectangle((150, 150, 870, 870), fill=(110, 80, 50))

    class Server:
        def upload(self, path):
            return path.name

        def edit(self, *args, **kwargs):
            return png(square)

    published = {}
    monkeypatch.setattr(make_icons, "published", lambda pack: {"old.app": "s0"})
    monkeypatch.setattr(
        make_icons,
        "publish",
        lambda pack, work, drawn, kept: published.update(drawn=drawn, kept=kept),
    )
    Image.new("RGB", (256, 256), "red").save(tmp_path / "kinopub.png")
    Image.new("RGB", (64, 64)).save(tmp_path / "day.jpg")
    listed = {"kinopub": {"sha": "s1"}, "old.app": {"sha": "s0"}}
    count = make_icons.draw(
        Server(), "Pack", tmp_path / "day.jpg", listed, tmp_path, lambda: False
    )
    assert count == 0
    assert published == {"drawn": {"kinopub": "s1"}, "kept": {"old.app": "s0"}}


def test_a_picture_without_a_white_ground_gives_no_icon():
    assert make_icons.cut_out(png(Image.new("RGB", (1024, 1024), (30, 60, 90)))) is None
