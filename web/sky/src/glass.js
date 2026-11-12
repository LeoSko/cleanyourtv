// Water drops on the glass: a port of GlassDrops.java (after Lucas Bebber's RainEffect). Each drop is a
// small lens that shows a wider patch of the scene upside down and out of focus, with a rim and a spot.
import { layer, seeded } from './model.js';

const MAX = 64;
const SHRINK = 8;
// A drop shows a patch of the scene this many times its own size.
const FIELD = 3;
const RUN_RADIUS = 16;
// Edge pixels repeated around the small picture, as Android's CLAMP tile mode does.
const PAD = 40;

function smooth(from, to, v) {
  const t = Math.max(0, Math.min(1, (v - from) / (to - from)));
  return t * t * (3 - 2 * t);
}

// One pixel of the rim sprite at dx, dy (-1 to 1): [gray, alpha].
function rimPixel(dx, dy) {
  const d = Math.hypot(dx, dy);
  if (d > 1) return [0, 0];
  const dark = smooth(0.62, 1, d) * 0.32 * (1 - Math.max(0, dy) * 0.7);
  const bottom = smooth(0.72, 0.96, d) * Math.max(0, dy) * 0.7;
  const hx = dx + 0.38, hy = dy + 0.42;
  const white = Math.min(1, bottom + Math.exp(-(hx * hx + hy * hy) / 0.03) * 0.95);
  const a = Math.min(1, dark + white);
  return [a <= 0 ? 0 : Math.round(255 * white / a), Math.round(a * 255)];
}

// The drop's own light: a dark rim, a bright edge at the bottom, a highlight up and to the left.
function rim(size) {
  const { canvas, ctx } = layer(size, size);
  const data = ctx.createImageData(size, size);
  const c = (size - 1) / 2;
  for (let py = 0; py < size; py++) {
    for (let px = 0; px < size; px++) {
      const [v, a] = rimPixel((px - c) / c, (py - c) / c);
      data.data.set([v, v, v, a], (py * size + px) * 4);
    }
  }
  ctx.putImageData(data, 0, 0);
  return canvas;
}

// The picture at an eighth of its size, its edges stretched PAD pixels outward.
function shrink(picture) {
  const w = Math.max(1, Math.round(picture.width / SHRINK)), h = Math.max(1, Math.round(picture.height / SHRINK));
  const { canvas, ctx } = layer(w + 2 * PAD, h + 2 * PAD);
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(picture, PAD, PAD, w, h);
  const strip = (from, to) => ctx.drawImage(canvas, ...from, ...to);
  strip([PAD, PAD, 1, h], [0, PAD, PAD, h]);
  strip([PAD + w - 1, PAD, 1, h], [PAD + w, PAD, PAD, h]);
  strip([0, PAD, w + 2 * PAD, 1], [0, 0, w + 2 * PAD, PAD]);
  strip([0, PAD + h - 1, w + 2 * PAD, 1], [0, PAD + h, w + 2 * PAD, PAD]);
  return canvas;
}

export class GlassDrops {
  constructor() {
    this.random = seeded(5);
    this.drops = Array.from({ length: MAX }, () => ({ x: 0, y: 0, radius: 0, speed: 0, born: 0, dies: 0 }));
    this.rim = rim(96);
    this.pattern = null;
    this.intensity = 0;
  }

  // The picture behind the glass and the rain strength 0 to 1.
  set(picture, rain, ctx) {
    this.intensity = rain;
    if (rain <= 0 || !picture) return;
    this.pattern = ctx.createPattern(shrink(picture), 'no-repeat');
  }

  // Most drops are small; one in eight is big enough to run.
  spawn(d, width, height, now, u) {
    const r = this.random;
    const big = Math.floor(r() * 8) === 0;
    d.x = r() * width;
    d.y = r() * height * (big ? 0.6 : 1);
    d.radius = (big ? RUN_RADIUS + r() * 12 : 3 + r() * r() * 11) * u;
    d.speed = 0;
    d.born = now + Math.floor(r() * 4000);
    d.dies = d.born + 6000 + Math.floor(r() * 14000);
  }

  // A running drop speeds up and stops at random, as the glass holds and lets go, and sheds small drops.
  run(d, dt, now, u) {
    const r = this.random;
    if (r() < dt * 0.8) d.speed = d.speed > 0 ? 0 : (60 + r() * 220) * u;
    if (d.speed <= 0) return;
    d.y += d.speed * dt;
    d.x += (r() - 0.5) * 0.6 * u;
    if (r() >= dt * 6) return;
    const j = this.drops[Math.floor(r() * MAX)];
    if (j.radius >= RUN_RADIUS * u) return;
    Object.assign(j, {
      x: d.x + (r() - 0.5) * d.radius * 0.5, y: d.y - d.radius * 1.3, radius: (2 + r() * 4) * u, speed: 0,
      born: now - 600, dies: now + 4000 + Math.floor(r() * 8000),
    });
  }

  // The lens: a point at offset d from the centre shows the scene at -d * FIELD, so upside down.
  drawDrop(ctx, cx, cy, r) {
    const k = SHRINK / FIELD;
    const tx = cx * (1 + 1 / FIELD) + PAD * k, ty = cy * (1 + 1 / FIELD) + PAD * k;
    this.pattern.setTransform(new DOMMatrix([-k, 0, 0, -k, tx, ty]));
    ctx.fillStyle = this.pattern;
    ctx.beginPath();
    ctx.ellipse(cx, cy + r * 0.05, r, r * 1.07, 0, 0, Math.PI * 2);
    ctx.fill();
    ctx.drawImage(this.rim, cx - r, cy - r * 1.02, 2 * r, r * 2.14);
  }

  draw(ctx, frame, now, motion) {
    if (this.intensity <= 0 || !this.pattern) return;
    const { u, dt } = motion;
    const n = Math.round(MAX * (0.35 + 0.65 * this.intensity));
    for (let i = 0; i < n; i++) {
      const d = this.drops[i];
      if (now >= d.dies || d.y - d.radius > frame.height) {
        this.spawn(d, frame.width, frame.height, now, u);
        continue;
      }
      const r = d.radius * Math.min(1, (now - d.born) / 600);
      if (r <= 0.5) continue;
      if (d.radius >= RUN_RADIUS * u) this.run(d, dt, now, u);
      this.drawDrop(ctx, d.x, d.y, r);
    }
  }
}
