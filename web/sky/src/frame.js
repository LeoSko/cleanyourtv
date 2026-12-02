// The static part of the live sky, composed once a minute: a port of SkyMask.java and SkyFrame.java.
import * as Ephemeris from './ephemeris.js';
import * as SkyModel from './model.js';
import * as Twilight from './twilight.js';
import * as SunRays from './rays.js';
import * as SkyBodies from './bodies.js';
import { layer, radial } from './model.js';

// One 8-bit gray map of a pack (sky.png or depth.png) as an alpha image, plus its values for point reads.
// color tints the image (the fog draws it straight); invert turns 255 into 0.
function skyMask(image, invert, cut, color) {
  const w = image.naturalWidth, h = image.naturalHeight;
  const { canvas, ctx } = layer(w, h);
  ctx.drawImage(image, 0, 0);
  const data = ctx.getImageData(0, 0, w, h);
  const values = new Uint8Array(w * h);
  const px = data.data;
  for (let i = 0; i < values.length; i++) {
    const v = invert ? 255 - px[i * 4] : px[i * 4];
    values[i] = v;
    px.set([(color >> 16) & 0xff, (color >> 8) & 0xff, color & 0xff, v], i * 4);
  }
  ctx.putImageData(data, 0, 0);
  const src = [cut[0] * w, cut[1] * h, (cut[2] - cut[0]) * w, (cut[3] - cut[1]) * h];
  return {
    // 0 to 1 under surface point x, y.
    at(x, y, surfaceW, surfaceH) {
      const u = Math.floor((cut[0] + x / surfaceW * (cut[2] - cut[0])) * w);
      const v = Math.floor((cut[1] + y / surfaceH * (cut[3] - cut[1])) * h);
      if (u < 0 || v < 0 || u >= w || v >= h) return 0;
      return values[v * w + u] / 255;
    },
    // Stretches the map over the surface; with a composite operation set it masks what is under it.
    draw(target, width, height) {
      target.drawImage(canvas, src[0], src[1], src[2], src[3], 0, 0, width, height);
    },
  };
}

// A soft elliptical radial gradient filling oval {x, y, rx, ry}: alpha at the centre, nothing at the rim.
function ellipse(ctx, oval, color, alpha) {
  ctx.save();
  ctx.translate(oval.x, oval.y);
  ctx.scale(1, oval.ry / oval.rx);
  ctx.fillStyle = radial(ctx, 0, 0, oval.rx, color, [[0, alpha], [0.45, alpha * 0.35], [1, 0]]);
  ctx.beginPath();
  ctx.arc(0, 0, oval.rx, 0, Math.PI * 2);
  ctx.fill();
  ctx.restore();
}

// One pack on one surface. pack: {horizon, aspect, picture(variant) -> Promise<Image>, sky, depth (Images)}.
export class SkyFrame {
  // buffers: 2 to compose into the one not on screen; 1 when the picture is shown from a copy (WebGL), as each
  // full-size canvas costs a small GPU much of its memory.
  constructor(pack, width, height, facing, buffers) {
    this.pack = pack;
    this.width = width;
    this.height = height;
    this.cut = SkyModel.crop(pack.aspect, width, height);
    this.sky = skyMask(pack.sky, false, this.cut, 0xffffff);
    this.fog = skyMask(pack.depth, true, this.cut, 0xc8cdd2);
    this.projection = SkyModel.projection(width, height, this.cut, pack.horizon, facing);
    this.buffers = Array.from({ length: buffers }, () => layer(width, height));
    this.overlay = layer(width / 2, height / 2);
    this.back = 0;
  }

  // One pack picture, centre-cropped to the surface.
  drawPicture(ctx, image, alpha) {
    const iw = image.naturalWidth, ih = image.naturalHeight, c = this.cut;
    ctx.globalAlpha = alpha;
    ctx.drawImage(image, c[0] * iw, c[1] * ih, (c[2] - c[0]) * iw, (c[3] - c[1]) * ih, 0, 0, this.width, this.height);
    ctx.globalAlpha = 1;
  }

  // The half-size layer, cleared, drawn on in frame units.
  half() {
    const o = this.overlay.ctx, w = this.overlay.canvas.width, h = this.overlay.canvas.height;
    o.setTransform(1, 0, 0, 1, 0, 0);
    o.clearRect(0, 0, w, h);
    o.setTransform(w / this.width, 0, 0, h / this.height, 0, 0);
    return o;
  }

  // The land takes a light tint of the glow; a faint flat tint, so the half-size layer carries it.
  drawGrade(ctx, glow) {
    const grade = Twilight.grade(glow);
    if (grade <= 0.005) return;
    const s = this.half();
    s.fillStyle = SkyModel.rgba(glow.color, grade);
    s.fillRect(0, 0, this.width, this.height);
    s.globalCompositeOperation = 'destination-out';
    this.sky.draw(s, this.width, this.height);
    s.globalCompositeOperation = 'source-over';
    ctx.drawImage(this.overlay.canvas, 0, 0, this.width, this.height);
  }

  // The horizon glow on the sun's x, and the Belt of Venus over the earth's shadow on the far side.
  drawGlow(ctx, sun, glow) {
    if (glow.strength <= 0) return;
    const p = this.projection, s = p.scale, y = p.horizonY;
    ellipse(ctx, { x: p.x(sun.az), y, rx: 80 * s, ry: 24 * s }, glow.color, glow.strength * 0.85);
    if (glow.belt <= 0) return;
    const far = p.x(sun.az + 180);
    ellipse(ctx, { x: far, y, rx: 100 * s, ry: 6 * s }, Twilight.SHADOW, glow.belt * 0.5);
    ellipse(ctx, { x: far, y: y - 9 * s, rx: 110 * s, ry: 8 * s }, Twilight.BELT, glow.belt * 0.4);
  }

  // The bodies on the half-size layer, cut by the sky mask, then stretched over the frame; the moon's disc at
  // full size over them. living (optional) takes the picture before the bodies and the uncut bodies layer and
  // moon, to move the picture under them.
  drawBodies(ctx, place, light, fx, living) {
    const o = this.half();
    this.drawGlow(o, light.sun, light.glow);
    const moon = SkyBodies.draw(o, this.projection, place, fx, SunRays.clearAtSun(light.shine));
    if (living) living.set(this, ctx.canvas, this.overlay.canvas, moon);
    o.globalCompositeOperation = 'destination-in';
    this.sky.draw(o, this.width, this.height);
    o.globalCompositeOperation = 'source-over';
    ctx.drawImage(this.overlay.canvas, 0, 0, this.width, this.height);
    if (!moon) return;
    const m = moon.canvas.getContext('2d');
    m.setTransform(1, 0, 0, 1, -moon.x, -moon.y);
    m.globalCompositeOperation = 'destination-in';
    this.sky.draw(m, this.width, this.height);
    ctx.drawImage(moon.canvas, moon.x, moon.y);
  }

  // The frame at millis into the buffer not on screen: {canvas, stars, sun, glow, blend}.
  async compose(millis, at, fx, living) {
    const place = { jd: Ephemeris.julianDay(millis), lat: at.lat, lon: at.lon };
    const sun = Ephemeris.horizontal(Ephemeris.sun(place.jd), place.jd, at.lat, at.lon);
    const glow = Twilight.at(sun.alt, fx);
    const blend = SkyModel.blend(sun.alt, sun.az < 180);
    const [from, to] = await Promise.all([this.pack.picture(blend.from),
      blend.t > 0.01 ? this.pack.picture(blend.to) : null]);
    const { canvas, ctx } = this.buffers[this.back];
    ctx.imageSmoothingQuality = 'high';
    this.drawPicture(ctx, from, 1);
    if (to) this.drawPicture(ctx, to, blend.t);
    this.drawGrade(ctx, glow);
    const dim = SkyModel.dim(fx, sun.alt);
    if (dim > 0) {
      ctx.fillStyle = `rgba(0,0,0,${dim})`;
      ctx.fillRect(0, 0, this.width, this.height);
    }
    // The rays read the picture's clouds before the sun's glow whitens the sky round it.
    const x = this.projection.x(sun.az), y = this.projection.y(sun.alt);
    const disc = x >= 0 && x < this.width && y >= 0 && this.sky.at(x, y, this.width, this.height) > 0.5;
    const shine = SunRays.build(canvas, this, sun, fx, disc);
    this.drawBodies(ctx, place, { sun, glow, shine }, fx, living);
    const stars = SkyBodies.stars(this.projection, place, sun.alt, fx, this.sky);
    this.back = (this.back + 1) % this.buffers.length;
    return { canvas, stars, sun, glow, blend, shine };
  }
}
