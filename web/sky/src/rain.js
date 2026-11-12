// Falling rain: a port of RainLayer.java. Far sheets of fine streaks seen through the inverted depth map,
// mid and near tapered streaks (the near ones blurred), splashes on the land, a grey wet wash.
import * as SkyModel from './model.js';
import { layer, seeded } from './model.js';

const STREAKS = 700;
const SPLASHES = 70;
const TILE = 256;
const SPLASH_MS = 280;
// Mid and near streaks: speed in u per second, sprite length and width in u, blur, alpha.
const BANDS = [[1300, 64, 3, 0.65, 0.8], [2300, 140, 11, 3, 0.55]];
const NEAR_SHARE = 0.18;
// Far sheets: tile scale and speed in u per second.
const SHEETS = [[1, 650], [1.8, 1000]];

// A white streak w by length pixels: Gaussian across, faint at the tail (top), full at the head.
function streak(w, length, sigma) {
  const { canvas, ctx } = layer(w, length);
  const data = ctx.createImageData(w, length);
  const centre = (w - 1) / 2, s = Math.max(0.35, sigma);
  for (let y = 0; y < length; y++) {
    const along = (y + 0.5) / length;
    const head = along > 0.92 ? (1 - along) / 0.08 : 1;
    const a = Math.pow(along, 1.6) * head;
    for (let x = 0; x < w; x++) {
      const d = (x - centre) / s;
      data.data.set([255, 255, 255, Math.round(255 * a * Math.exp(-d * d * 0.5))], (y * w + x) * 4);
    }
  }
  ctx.putImageData(data, 0, 0);
  return canvas;
}

// A TILE-square texture of fine streaks that wraps on all sides.
function tile(random) {
  const one = streak(2, 22, 0.45);
  const { canvas, ctx } = layer(TILE, TILE);
  for (let i = 0; i < 150; i++) {
    const x = random() * TILE, y = random() * TILE;
    ctx.globalAlpha = (60 + Math.floor(random() * 150)) / 255;
    for (let dx = -TILE; dx <= TILE; dx += TILE) {
      for (let dy = -TILE; dy <= TILE; dy += TILE) ctx.drawImage(one, x + dx, y + dy);
    }
  }
  return canvas;
}

// The white sprite in one colour, keeping its alpha.
export function tinted(white, color) {
  const { canvas, ctx } = layer(white.width, white.height);
  ctx.drawImage(white, 0, 0);
  ctx.globalCompositeOperation = 'source-in';
  ctx.fillStyle = SkyModel.rgba(color);
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  return canvas;
}

export class RainLayer {
  constructor() {
    this.random = seeded(3);
    this.drops = Array.from({ length: STREAKS },
      () => ({ x: this.random(), y: this.random(), alpha: 0.55 + this.random() * 0.45 }));
    this.splashes = Array.from({ length: SPLASHES }, () => ({ x: 0, y: 0, size: 0, born: -1e9 }));
    this.whiteTiles = SHEETS.map((_, i) => tile(seeded(20 + i)));
    this.sheetLayer = null;
    this.spriteScale = 0;
    this.intensity = 0;
    this.color = 0xe2e8f0;
    this.tintedColor = -1;
  }

  // count is the model's streak count, day the daylight 0 to 1.
  set(count, day) {
    this.intensity = Math.min(1, count / 650);
    // Rain shows the light around it: pale grey against an overcast day, a dim blue glint at night.
    this.color = SkyModel.lerpColor(0x7d8ba0, 0xe2e8f0, day);
  }

  // Sprites for this surface size, tinted in the current colour.
  prepare(u) {
    if (this.spriteScale !== u) {
      this.spriteScale = u;
      this.white = BANDS.map((b) => streak(Math.max(2, Math.round(b[2] * u)), Math.round(b[1] * u), b[3] * u));
      this.tintedColor = -1;
    }
    if (this.tintedColor === this.color) return;
    this.sprites = this.white.map((s) => tinted(s, this.color));
    this.tiles = this.whiteTiles.map((t) => tinted(t, this.color));
    this.tintedColor = this.color;
  }

  // The far rain: both sheets on one layer, cut by the depth map.
  drawSheets(ctx, frame, motion) {
    const { width, height } = frame;
    const { seconds, u, slant, lift } = motion;
    if (!this.sheetLayer || this.sheetLayer.canvas.width !== width || this.sheetLayer.canvas.height !== height) {
      this.sheetLayer = layer(width, height);
    }
    const s = this.sheetLayer.ctx;
    s.globalCompositeOperation = 'copy';
    SHEETS.forEach(([scaleU, speed], i) => {
      const scale = scaleU * u;
      const fall = (seconds * speed * u) % (TILE * scale);
      const pattern = s.createPattern(this.tiles[i], 'repeat');
      pattern.setTransform(new DOMMatrix([scale, 0, slant * scale, scale, i * 97 * u + slant * fall, fall]));
      s.fillStyle = pattern;
      s.globalAlpha = Math.min(1, (0.35 + 0.65 * this.intensity) * 0.8 * lift);
      s.fillRect(0, 0, width, height);
      s.globalCompositeOperation = 'source-over';
    });
    s.globalAlpha = 1;
    s.globalCompositeOperation = 'destination-in';
    frame.fog.draw(s, width, height);
    s.globalCompositeOperation = 'source-over';
    ctx.drawImage(this.sheetLayer.canvas, 0, 0);
  }

  // A new splash on the land below the horizon; nearer ground (by the depth map) splashes bigger.
  land(sp, frame, born, u) {
    const top = Math.max(0, Math.min(frame.height - 1, frame.projection.horizonY));
    for (let tries = 0; tries < 6; tries++) {
      const x = this.random() * frame.width;
      const y = top + this.random() * (frame.height - top);
      if (frame.sky.at(x, y, frame.width, frame.height) > 0.3) continue;
      const near = 1 - frame.fog.at(x, y, frame.width, frame.height);
      Object.assign(sp, { x, y, size: (2.5 + 13 * near * near) * u, born });
      return;
    }
    Object.assign(sp, { size: 0, born });
  }

  // Short crowns where drops land: a flattened ring that widens and fades, and two droplets thrown out.
  drawSplashes(ctx, frame, now, motion) {
    const n = Math.round(SPLASHES * this.intensity);
    ctx.strokeStyle = ctx.fillStyle = SkyModel.rgba(this.color);
    for (let i = 0; i < n; i++) {
      const sp = this.splashes[i];
      const age = now - sp.born;
      if (age >= SPLASH_MS || age < 0) {
        this.land(sp, frame, now - Math.floor(this.random() * SPLASH_MS), motion.u);
      } else if (sp.size > 0) {
        this.drawSplash(ctx, sp, age / SPLASH_MS, motion);
      }
    }
    ctx.globalAlpha = 1;
  }

  drawSplash(ctx, sp, p, motion) {
    const w = sp.size * (0.35 + 0.65 * p);
    ctx.globalAlpha = Math.min(1, (1 - p) * 0.75 * motion.lift);
    ctx.lineWidth = Math.max(1, sp.size * 0.12);
    ctx.beginPath();
    ctx.ellipse(sp.x, sp.y, w, w * 0.28, 0, 0, Math.PI * 2);
    ctx.stroke();
    const hop = sp.size * 1.6 * p * (1 - p) * 4;
    const spread = sp.size * 0.9 * p;
    const r = Math.max(0.8 * motion.u, sp.size * 0.1);
    ctx.beginPath();
    ctx.arc(sp.x - spread, sp.y - hop, r, 0, Math.PI * 2);
    ctx.arc(sp.x + spread * 0.8, sp.y - hop * 0.8, r, 0, Math.PI * 2);
    ctx.fill();
  }

  // Mid and near streaks in a skewed canvas; each falls on its own phase, so no state moves per frame.
  drawStreaks(ctx, frame, motion) {
    const { seconds, u, slant, lift } = motion;
    const n = Math.round(STREAKS * this.intensity);
    const near = Math.round(n * NEAR_SHARE);
    const lo = Math.min(0, -slant * frame.height);
    const span = frame.width + Math.abs(slant) * frame.height;
    ctx.save();
    ctx.transform(1, 0, slant, 1, 0, 0);
    for (let i = 0; i < n; i++) {
      const band = i < near ? 1 : 0;
      const sprite = this.sprites[band];
      const fallSpan = frame.height + sprite.height;
      const drop = this.drops[i];
      const y = ((drop.y * fallSpan + seconds * BANDS[band][0] * u) % fallSpan) - sprite.height;
      ctx.globalAlpha = Math.min(1, drop.alpha * BANDS[band][4] * lift);
      ctx.drawImage(sprite, lo + drop.x * span, y);
    }
    ctx.restore();
  }

  draw(ctx, frame, now, motion) {
    if (this.intensity <= 0) return;
    this.prepare(motion.u);
    const m = { ...motion, lift: 1 + motion.flash * 1.5, seconds: (now % 3600000) / 1000 };
    ctx.fillStyle = SkyModel.rgba(0x3a4250, this.intensity * 0.16);
    ctx.fillRect(0, 0, frame.width, frame.height);
    this.drawSheets(ctx, frame, m);
    this.drawSplashes(ctx, frame, now, m);
    this.drawStreaks(ctx, frame, m);
  }
}
