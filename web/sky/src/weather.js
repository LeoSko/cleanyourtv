// The moving part of the live sky, drawn every frame over the static picture: a port of WeatherLayer.java.
import * as SkyModel from './model.js';
import * as Twilight from './twilight.js';
import { unit } from './bodies.js';
import { layer, radial, seeded } from './model.js';
import { RainLayer, tinted } from './rain.js';
import { GlassDrops } from './glass.js';
import { MAX_STEP_MS } from './living.js';

const MAX_PARTICLES = 350;

// Soft blobs on a 512x256 texture that wraps left to right, so the tiles join without a seam.
// The cloud layer's opacity per unit of cover: more turns the blue gaps grey (FLEET-362).
const CLOUD_OPACITY = 0.6;
// Two cloud layers (docs/live-sky.md, Weather clouds): rows as fractions of the horizon line, the tile width as a
// fraction of the surface width, speed as a share of the wind drift, opacity as a share of the cover's.
const CLOUD_LAYERS = [
  { top: 0.35, bottom: 1.05, tile: 0.45, speed: 0.45, alpha: 0.55 },
  { top: 0, bottom: 0.8, tile: 1.1, speed: 1.5, alpha: 0.55 },
];

function cloudTexture() {
  const { canvas, ctx } = layer(512, 256);
  const r = seeded(11);
  for (let i = 0; i < 46; i++) {
    const x = r() * 512, y = 40 + r() * 170, radius = 30 + r() * 70;
    const alpha = (60 + Math.floor(r() * 90)) / 255;
    for (let shift = -512; shift <= 512; shift += 512) {
      ctx.fillStyle = radial(ctx, x + shift, y, radius, 0, [[0, alpha], [1, 0]]);
      ctx.beginPath();
      ctx.arc(x + shift, y, radius, 0, Math.PI * 2);
      ctx.fill();
    }
  }
  // The layers end mid-sky: their top and bottom rows fade out, so no straight edge shows (WeatherLayer.java).
  const fade = ctx.createLinearGradient(0, 0, 0, 256);
  [[0, 0], [0.25, 1], [0.75, 1], [1, 0]].forEach(([at, a]) => fade.addColorStop(at, `rgba(0,0,0,${a})`));
  ctx.globalCompositeOperation = 'destination-in';
  ctx.fillStyle = fade;
  ctx.fillRect(0, 0, 512, 256);
  return canvas;
}

// Light on the clouds only: the underside lit near the sun's x in the twilight, and by day the clouds
// thinned over the sun's disc with a bright rim around it (WeatherLayer.java lightClouds).
function cloudLights(frame, shown, fx) {
  const lights = [];
  const p = frame.projection;
  const sunX = p.x(shown.sun.az);
  const alpha = shown.glow.strength * Twilight.cloudCatch(fx.clouds) * 0.6;
  if (alpha > 0.01) {
    lights.push({ x: sunX, y: p.horizonY, r: 70 * p.scale, color: shown.glow.color, alpha, op: 'source-atop' });
  }
  if (shown.sun.alt > -1 && !fx.overcast) {
    const u = unit(p);
    const sunY = p.y(shown.sun.alt);
    lights.push({ x: sunX, y: sunY, r: 170 * u, color: 0xfff6e0, alpha: 0.7, op: 'source-atop' });
    lights.push({ x: sunX, y: sunY, r: 45 * u, color: 0x000000, alpha: 0.9, op: 'destination-out' });
  }
  return lights;
}

// A flash every 6 to 20 seconds: a bright stroke and a weaker flicker after it.
class Lightning {
  constructor(random) {
    this.random = random;
    this.next = 0;
    this.start = -1;
  }

  // The flash strength at now, 0 to 1.
  at(now) {
    if (this.next === 0) this.next = now + 6000 + Math.floor(this.random() * 14000);
    if (now >= this.next) {
      this.start = now;
      this.next = now + 6000 + Math.floor(this.random() * 14000);
    }
    const age = now - this.start;
    if (this.start < 0 || age > 450) return 0;
    if (age < 120) return 1 - age / 120;
    return age > 200 ? 0.5 * (1 - (age - 200) / 250) : 0;
  }
}

export class WeatherLayer {
  // glassRain: RainGlass, which draws the rain on the GPU; null leaves it to RainLayer and GlassDrops.
  constructor(glassRain) {
    this.glassRain = glassRain;
    this.day = 0;
    this.random = seeded(7);
    this.rain = new RainLayer();
    this.glass = new GlassDrops();
    this.lightning = new Lightning(this.random);
    this.flakes = Array.from({ length: MAX_PARTICLES }, () => ({ x: 0, y: 0, speed: 1 }));
    this.fx = SkyModel.CALM;
    this.texture = null;
    this.clouds = null;
    this.cloudLights = [];
    this.cloudLayer = null;
    this.cloudAlpha = null;
    this.lastFrame = 0;
    this.cloudOffsets = CLOUD_LAYERS.map(() => 0);
  }

  respawn(f, frame, y) {
    f.x = this.random() * frame.width * 1.2 - frame.width * 0.1;
    f.y = y;
    f.speed = 0.7 + this.random() * 0.6;
  }

  // New weather or a new minute: shown is the composed frame {canvas, sun, glow}.
  set(effects, frame, shown, ctx) {
    const recount = effects.snowFlakes !== this.fx.snowFlakes;
    this.fx = effects;
    const day = Math.max(0, Math.min(1, (shown.sun.alt + 8) / 14));
    this.day = day;
    if (this.glassRain && effects.rainDrops > 0) this.glassRain.set(shown.canvas);
    else if (this.glassRain) this.glassRain.hide();
    else {
      this.rain.set(effects.rainDrops, day);
      this.glass.set(shown.canvas, Math.min(1, effects.rainDrops / 650), ctx);
    }
    if (recount) this.flakes.forEach((f) => this.respawn(f, frame, this.random() * frame.height));
    this.cloudLights = cloudLights(frame, shown, effects);
    if (effects.clouds <= 0.05) return;
    if (!this.texture) {
      this.texture = cloudTexture();
      this.cloudAlpha = this.texture.getContext('2d').getImageData(0, 0, 512, 256).data;
    }
    const base = SkyModel.lerpColor(0x262c3a, 0xeef0f4, day);
    this.clouds = tinted(this.texture, Twilight.cloudColor(base, shown.glow, effects.clouds));
  }

  // The live clouds' opacity, 0 to 1, on a w x h grid over the frame, where they are now in their drift;
  // null without clouds. rays.js lets the sun's light through the gaps.
  cover(frame, w, h) {
    if (this.fx.clouds <= 0.05 || !this.cloudAlpha) return null;
    const { width, height, projection: p } = frame;
    const opacity = this.fx.clouds * CLOUD_OPACITY;
    const out = new Float32Array(w * h);
    CLOUD_LAYERS.forEach((cloud, i) => {
      const top = cloud.top * p.horizonY, band = Math.max(1, Math.min(height, cloud.bottom * p.horizonY) - top);
      const tile = width * cloud.tile, offset = this.cloudOffsets[i];
      for (let y = 0; y < h; y++) {
        const sy = (y + 0.5) * height / h - top;
        if (sy < 0) continue;
        if (sy >= band) break;
        const v = Math.min(255, Math.floor(sy / band * 256));
        for (let x = 0; x < w; x++) {
          const t = ((((x + 0.5) * width / w - offset) % tile) + tile) % tile;
          const u = Math.min(511, Math.floor(t / tile * 512));
          const a = this.cloudAlpha[(v * 512 + u) * 4 + 3] / 255 * opacity * cloud.alpha;
          out[y * w + x] = 1 - (1 - out[y * w + x]) * (1 - a);
        }
      }
    });
    return out;
  }

  // The cloud texture in two layers above the horizon, each sliding with the wind at its own speed; half resolution.
  drawClouds(ctx, frame, dt, u) {
    const { width, height, projection: p } = frame;
    // At least a slow drift: a dead-still cloud reads as part of the picture.
    const drift = this.fx.windDx === 0 ? 2 * u : this.fx.windDx * p.scale;
    if (!this.cloudLayer || this.cloudLayer.canvas.width !== Math.round(width / 2)) {
      this.cloudLayer = layer(width / 2, height / 2);
    }
    const c = this.cloudLayer.ctx, lw = this.cloudLayer.canvas.width, lh = this.cloudLayer.canvas.height;
    c.setTransform(1, 0, 0, 1, 0, 0);
    c.clearRect(0, 0, lw, lh);
    c.setTransform(lw / width, 0, 0, lh / height, 0, 0);
    // One repeating pattern, not copies side by side: on the GPU the join of two copies at a fractional x
    // showed as a thin line that slid across the sky with the wind (FLEET-402).
    const clouds = c.createPattern(this.clouds, 'repeat-x');
    CLOUD_LAYERS.forEach((cloud, i) => {
      const top = cloud.top * p.horizonY, band = Math.max(1, Math.min(height, cloud.bottom * p.horizonY) - top);
      const tile = width * cloud.tile;
      this.cloudOffsets[i] = (((this.cloudOffsets[i] + drift * cloud.speed * dt) % tile) + tile) % tile;
      clouds.setTransform(new DOMMatrix().translate(this.cloudOffsets[i], top)
        .scale(tile / this.clouds.width, band / this.clouds.height));
      c.globalAlpha = this.fx.clouds * CLOUD_OPACITY * cloud.alpha;
      c.fillStyle = clouds;
      c.fillRect(0, top, width, band);
    });
    c.globalAlpha = 1;
    const band = Math.max(1, Math.min(height, p.horizonY * 1.05));
    for (const g of this.cloudLights) {
      c.globalCompositeOperation = g.op;
      c.fillStyle = radial(c, g.x, g.y, g.r, g.color, [[0, g.alpha], [1, 0]]);
      c.fillRect(0, 0, width, band);
    }
    c.globalCompositeOperation = 'destination-in';
    frame.sky.draw(c, width, height);
    c.globalCompositeOperation = 'source-over';
    ctx.drawImage(this.cloudLayer.canvas, 0, 0, width, height);
  }

  drawSnow(ctx, frame, now, motion) {
    const { u, dt } = motion;
    const wind = this.fx.windDx * frame.projection.scale * 0.5;
    const n = Math.min(this.fx.snowFlakes, MAX_PARTICLES);
    ctx.fillStyle = 'rgba(255,255,255,0.816)';
    ctx.beginPath();
    for (let i = 0; i < n; i++) {
      const f = this.flakes[i];
      f.y += f.speed * 90 * u * dt;
      f.x += (wind + Math.sin(now / 900 + i) * 18 * u) * dt;
      if (f.y > frame.height || f.x < -10 || f.x > frame.width + 10) this.respawn(f, frame, -5);
      const r = (1.2 + f.speed) * u;
      ctx.moveTo(f.x + r, f.y);
      ctx.arc(f.x, f.y, r, 0, Math.PI * 2);
    }
    ctx.fill();
  }

  drawFog(ctx, frame, now) {
    // A slow breath keeps a thick fog from looking like a printed overlay.
    const breath = 0.9 + 0.1 * Math.sin(now / 7000);
    ctx.globalAlpha = Math.min(1, this.fx.fog) * 210 / 255 * breath;
    frame.fog.draw(ctx, frame.width, frame.height);
    ctx.globalAlpha = 1;
  }

  draw(ctx, frame, now) {
    const fx = this.fx;
    // A late frame slows the motion, it never jumps it; clouds and fog draw every 200 ms, so a step may take that.
    const longest = Math.max(MAX_STEP_MS, this.frameDelay(false));
    const dt = this.lastFrame === 0 ? 0 : Math.min(longest / 1000, (now - this.lastFrame) / 1000);
    this.lastFrame = now;
    const u = unit(frame.projection);
    if (fx.fog > 0) this.drawFog(ctx, frame, now);
    if (fx.clouds > 0.05 && this.clouds) this.drawClouds(ctx, frame, dt, u);
    const flash = fx.storm ? this.lightning.at(now) : 0;
    const motion = { u, dt, flash, slant: fx.windDx * frame.projection.scale / (1400 * u) + 0.05 };
    if (fx.rainDrops > 0 && this.glassRain) {
      this.glassRain.draw(frame.width, frame.height, now, Math.min(1, fx.rainDrops / 650), motion.slant, u, this.day);
    } else if (fx.rainDrops > 0) {
      this.rain.draw(ctx, frame, now, motion);
      this.glass.draw(ctx, frame, now, motion);
    }
    if (fx.snowFlakes > 0) this.drawSnow(ctx, frame, now, motion);
    if (flash > 0) {
      ctx.fillStyle = SkyModel.rgba(0xf4f6ff, flash * 0.55);
      ctx.fillRect(0, 0, frame.width, frame.height);
    }
  }

  // Milliseconds until the next frame; 0 when nothing moves.
  // Rain and snow fall fast. Clouds and fog drift less than 2 pixels a frame at 5 frames a second, and each
  // frame redraws the whole span: 25 frames took half the work PC's GPU (FLEET-409), 10 a fifth of a 4K page's
  // load more than 5 (FLEET-570).
  frameDelay(twinkle) {
    const fx = this.fx;
    if (fx.rainDrops > 0 || fx.snowFlakes > 0 || fx.storm) return 40;
    if (SkyModel.animated(fx)) return 200;
    return twinkle ? 250 : 0;
  }
}
