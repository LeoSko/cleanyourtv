// The sun's shine (FLEET-361, FLEET-362): god rays and a halo that breathe and sway slowly; a port of SunRays.java.
// Once a minute, before the sun's glow is drawn, the picture is read at 240x135. The land and the picture's
// clouds (bright and grey-white, where clear sky is blue) block the sun, and the live clouds
// (WeatherLayer.cover) block it too. Each pixel walks its line to the sun and keeps the share of the sun's
// light that gets through, so light shafts come through the gaps and shadow shafts trail behind each cloud.
// The depth map lets far air scatter more than near air. Each frame draws the ray map twice, the second
// copy turned a little about the sun.
import * as SkyModel from './model.js';
import { layer, radial } from './model.js';

const W = 240;
const H = 135;
const SAMPLES = 40;
// The sun as a light: its brightness falls off as 1 / (1 + (d / SOURCE)^2), d in sky units (1 unit = 1 px on
// a 1080p screen). The shafts fade as 1 / (1 + (d / LENGTH)^2).
const SOURCE = 150;
const LENGTH = 220;
// Share of the light a full cloud takes per ray-map pixel.
const ABSORB = 0.15;
const GAIN = 2;
const HALO = 70;
// Ray-map pixels of blur on the shafts' edges, as the sun's disc and the air soften them.
const SOFT = 3;
const ONE_PX_SCALE = 1920 / 180;
// The shine moves slowly: 5 frames a second are enough, each a full-screen frame for the compositor (FLEET-570).
export const FRAME_MS = 200;

const clamp = (v) => Math.max(0, Math.min(1, v));

// Where the sun's light gets through the picture, 0 to 1: blue sky lets it through, land and clouds do not.
function openOf(canvas, sky) {
  const small = layer(W, H);
  small.ctx.drawImage(canvas, 0, 0, W, H);
  const px = small.ctx.getImageData(0, 0, W, H).data;
  const open = new Float32Array(W * H);
  for (let i = 0; i < W * H; i++) {
    const r = px[i * 4], g = px[i * 4 + 1], b = px[i * 4 + 2];
    const max = Math.max(r, g, b);
    const sat = max === 0 ? 0 : (max - Math.min(r, g, b)) / max;
    const white = clamp(((0.2126 * r + 0.7152 * g + 0.0722 * b) / 255 - 0.5) / 0.3) * clamp(1 - sat / 0.25);
    // Haze by the horizon is half white; only clear white is cloud.
    const cloud = clamp((white - 0.45) / 0.4);
    open[i] = sky.at(i % W + 0.5, Math.floor(i / W) + 0.5, W, H) * (1 - cloud);
  }
  return open;
}

// Each pixel walks to the sun at sx, sy (ray-map pixels). The open sky round the sun gives light, so each gap
// between clouds sends a shaft outward; land and clouds take light on the way. The result is the light that
// reaches the pixel against the light with nothing in the way. Off the grid the sky is open.
function shafts(open, source, sx, sy) {
  const out = new Float32Array(W * H);
  for (let y = 0; y < H; y++) {
    for (let x = 0; x < W; x++) {
      const dx = (sx - x) / SAMPLES, dy = (sy - y) / SAMPLES;
      const absorb = ABSORB * Math.hypot(dx, dy);
      let px = x + 0.5, py = y + 0.5, through = 1, lit = 0, all = 0;
      for (let i = 0; i < SAMPLES; i++) {
        const ix = Math.floor(px), iy = Math.floor(py);
        const inside = ix >= 0 && iy >= 0 && ix < W && iy < H;
        if (inside) through *= Math.max(0, 1 - absorb * (1 - open[iy * W + ix]));
        px += dx;
        py += dy;
        const jx = Math.floor(px), jy = Math.floor(py);
        const s = source(px, py);
        lit += s * through * (jx >= 0 && jy >= 0 && jx < W && jy < H ? open[jy * W + jx] : 1);
        all += s;
      }
      out[y * W + x] = all > 0 ? lit / all : 0;
    }
  }
  return out;
}

// A box blur of SOFT pixels, across then down, twice.
function soften(a) {
  let from = a, to = new Float32Array(W * H);
  for (let pass = 0; pass < 4; pass++) {
    const across = pass % 2 === 0;
    for (let y = 0; y < H; y++) {
      for (let x = 0; x < W; x++) {
        let sum = 0, n = 0;
        for (let k = -SOFT; k <= SOFT; k++) {
          const qx = across ? x + k : x, qy = across ? y : y + k;
          if (qx >= 0 && qy >= 0 && qx < W && qy < H) {
            sum += from[qy * W + qx];
            n++;
          }
        }
        to[y * W + x] = sum / n;
      }
    }
    [from, to] = [to, from];
  }
  return from;
}

// The shine of a composed frame canvas, read before the sun's glow is drawn, or null when the sun is down
// or the sky is overcast. haloShows is false when the disc itself is behind the land or off the surface.
export function build(canvas, frame, sun, fx, haloShows) {
  if (sun.alt < -1 || fx.overcast) return null;
  const p = frame.projection;
  const sunX = p.x(sun.az), sunY = p.y(sun.alt);
  const rx = sunX / frame.width * W, ry = sunY / frame.height * H;
  // Partial clouds show the shafts best; a low sun gives longer, warmer ones.
  const strength = (0.5 + 0.3 * Math.min(1, fx.clouds * 2)) * (sun.alt < 20 ? 1 : 0.75);
  const color = SkyModel.lerpColor(0xffd9a0, 0xfff6e6, Math.max(0, Math.min(1, sun.alt / 25)));
  const unit = p.scale / ONE_PX_SCALE * W / frame.width;
  const weight = new Float32Array(W * H);
  for (let y = 0; y < H; y++) {
    for (let x = 0; x < W; x++) {
      const d = Math.hypot(x + 0.5 - rx, y + 0.5 - ry) / (LENGTH * unit);
      weight[y * W + x] = strength * (0.25 + 0.75 * frame.fog.at(x + 0.5, y + 0.5, W, H)) / (1 + d * d);
    }
  }
  const map = layer(W, H);
  const shine = { map: map.canvas, ctx: map.ctx, open: openOf(canvas, frame.sky), weight, rx, ry,
    source: (x, y) => 1 / (1 + ((x - rx) ** 2 + (y - ry) ** 2) / (SOURCE * unit) ** 2),
    sunX, sunY, halo: HALO * p.scale / ONE_PX_SCALE, color, haloShows, sunOpen: 1,
    width: frame.width, height: frame.height };
  occlude(shine, null);
  return shine;
}

// Redraws the ray map with the live clouds blocking the light too: cover is their opacity on the W x H grid
// (WeatherLayer.cover), null for none. The rays then break and move with the cloud gaps, and the halo dims
// by how much of the sun is hidden.
export function occlude(shine, cover) {
  const open = cover ? shine.open.map((v, i) => v * (1 - cover[i])) : shine.open;
  const ix = Math.max(0, Math.min(W - 1, Math.floor(shine.rx))), iy = Math.max(0, Math.min(H - 1, Math.floor(shine.ry)));
  shine.sunOpen = open[iy * W + ix];
  const rays = soften(shafts(open, shine.source, shine.rx, shine.ry));
  const data = shine.ctx.createImageData(W, H);
  const c = shine.color;
  for (let i = 0; i < W * H; i++) {
    const a = Math.min(1, rays[i] * GAIN * shine.weight[i]);
    data.data.set([(c >> 16) & 0xff, (c >> 8) & 0xff, c & 0xff, Math.round(a * 255)], i * 4);
  }
  shine.ctx.putImageData(data, 0, 0);
}

export const GRID = { W, H };

// The share of open sky over the sun's disc in the picture, 0 to 1: a thick cloud or the land hides the
// disc. 1 with no shine (sun down, overcast) or with the sun off the grid.
export function clearAtSun(shine) {
  if (!shine) return 1;
  let sum = 0, n = 0;
  for (let dy = -2; dy <= 2; dy++) {
    for (let dx = -2; dx <= 2; dx++) {
      const x = Math.floor(shine.rx) + dx, y = Math.floor(shine.ry) + dy;
      if (x < 0 || y < 0 || x >= W || y >= H) continue;
      sum += shine.open[y * W + x];
      n++;
    }
  }
  return n ? sum / n : 1;
}

// One frame of the shine at now (milliseconds).
export function draw(ctx, shine, now) {
  const t = now / 1000;
  const breath = 0.8 + 0.2 * Math.sin(t * 2 * Math.PI / 7);
  ctx.save();
  ctx.globalCompositeOperation = 'screen';
  ctx.globalAlpha = breath;
  ctx.drawImage(shine.map, 0, 0, shine.width, shine.height);
  ctx.save();
  ctx.translate(shine.sunX, shine.sunY);
  ctx.rotate(1.2 * Math.PI / 180 * Math.sin(t * 2 * Math.PI / 23));
  ctx.globalAlpha = 0.45 * (1.6 - breath);
  ctx.drawImage(shine.map, -shine.sunX, -shine.sunY, shine.width, shine.height);
  ctx.restore();
  if (shine.haloShows) {
    const swell = 1 + 0.12 * Math.sin(t * 2 * Math.PI / 5);
    ctx.globalAlpha = breath * (0.3 + 0.7 * shine.sunOpen);
    ctx.fillStyle = radial(ctx, shine.sunX, shine.sunY, shine.halo * swell, shine.color,
      [[0, 0.55], [0.3, 0.18], [1, 0]]);
    ctx.fillRect(shine.sunX - shine.halo * 2, shine.sunY - shine.halo * 2, shine.halo * 4, shine.halo * 4);
  }
  ctx.restore();
}
