// The sun's shine (FLEET-361): god rays and a halo that breathe and sway slowly; a port of SunRays.java.
// Once a minute the rays come from the composed frame at 240x135: the bright sky is the light, the land
// blocks it, each pixel gathers the light on its line to the sun, and the depth map lets far air scatter
// more than near air. Each frame draws the ray map twice, the second copy turned a little about the sun.
import * as SkyModel from './model.js';
import { layer, radial } from './model.js';

const W = 240;
const H = 135;
const SAMPLES = 40;
// How far toward the sun each pixel looks, as a share of the way.
const REACH = 0.85;
const DECAY = 0.96;
// Luminance from which the sky gives light.
const BRIGHT = 0.55;
const ONE_PX_SCALE = 1920 / 180;
// The shine moves slowly: 15 frames a second are enough.
export const FRAME_MS = 66;

// Java's String.hashCode, so a pack has the same shafts on the projector and the PCs.
function hash(text) {
  let h = 0;
  for (let i = 0; i < text.length; i++) h = (Math.imul(h, 31) + text.charCodeAt(i)) | 0;
  return h;
}

// Shafts and gaps around the sun, 0.15 to 1, by the angle from it: three waves with phases fixed by seed.
function shafts(angle, seed) {
  const n = Math.sin(angle * 7 + (seed & 0xff)) * 0.5 + Math.sin(angle * 13 + ((seed >> 8) & 0xff)) * 0.3
    + Math.sin(angle * 29 + ((seed >> 16) & 0xff)) * 0.2;
  return Math.max(0.15, Math.min(1, 0.45 + 0.8 * n));
}

// The light at each ray-map pixel: bright sky only, 0 to 1.
function lightOf(canvas, sky) {
  const small = layer(W, H);
  small.ctx.drawImage(canvas, 0, 0, W, H);
  const px = small.ctx.getImageData(0, 0, W, H).data;
  const light = new Float32Array(W * H);
  for (let y = 0; y < H; y++) {
    for (let x = 0; x < W; x++) {
      const i = y * W + x;
      const lum = (0.2126 * px[i * 4] + 0.7152 * px[i * 4 + 1] + 0.0722 * px[i * 4 + 2]) / 255;
      const over = Math.max(0, (lum - BRIGHT) / (1 - BRIGHT));
      light[i] = over * over * sky.at(x + 0.5, y + 0.5, W, H);
    }
  }
  return light;
}

// Each pixel sums the light on its way to the sun at sx, sy (ray-map pixels).
function gather(light, sx, sy) {
  const out = new Float32Array(W * H);
  for (let y = 0; y < H; y++) {
    for (let x = 0; x < W; x++) {
      const dx = (sx - x) * REACH / SAMPLES, dy = (sy - y) * REACH / SAMPLES;
      let px = x, py = y, weight = 1, sum = 0;
      for (let i = 0; i < SAMPLES; i++) {
        px += dx;
        py += dy;
        const ix = Math.floor(px), iy = Math.floor(py);
        if (ix >= 0 && iy >= 0 && ix < W && iy < H) sum += light[iy * W + ix] * weight;
        weight *= DECAY;
      }
      out[y * W + x] = sum * 4 / SAMPLES;
    }
  }
  return out;
}

// The shine of a composed frame canvas, or null when the sun is down or the sky is overcast. haloShows is
// false when the disc itself is behind the land or off the surface.
export function build(canvas, frame, sun, fx, haloShows) {
  if (sun.alt < -1 || fx.overcast) return null;
  const p = frame.projection;
  const sunX = p.x(sun.az), sunY = p.y(sun.alt);
  const rx = sunX / frame.width * W, ry = sunY / frame.height * H;
  // Partial clouds show the shafts best; a low sun gives longer, warmer ones.
  const strength = (0.5 + 0.3 * Math.min(1, fx.clouds * 2)) * (sun.alt < 20 ? 1 : 0.75);
  const color = SkyModel.lerpColor(0xffd9a0, 0xfff6e6, Math.max(0, Math.min(1, sun.alt / 25)));
  const seed = hash(frame.pack.id);
  const weight = new Float32Array(W * H);
  for (let y = 0; y < H; y++) {
    for (let x = 0; x < W; x++) {
      const far = frame.fog.at(x + 0.5, y + 0.5, W, H);
      weight[y * W + x] = shafts(Math.atan2(y - ry, x - rx), seed) * strength * (0.25 + 0.75 * far);
    }
  }
  const halo = 150 * p.scale / ONE_PX_SCALE;
  const map = layer(W, H);
  const shine = { map: map.canvas, ctx: map.ctx, light: lightOf(canvas, frame.sky), weight, rx, ry,
    sunX, sunY, halo, color, haloShows, width: frame.width, height: frame.height };
  occlude(shine, null);
  return shine;
}

// Redraws the ray map with the live clouds blocking the light: cover is their opacity on the W x H grid
// (WeatherLayer.cover), null for none. The rays then break and move with the cloud gaps.
export function occlude(shine, cover) {
  const open = cover ? shine.light.map((v, i) => v * (1 - cover[i])) : shine.light;
  const rays = gather(open, shine.rx, shine.ry);
  const data = shine.ctx.createImageData(W, H);
  const c = shine.color;
  for (let i = 0; i < W * H; i++) {
    const a = Math.min(1, rays[i] * 1.6) * shine.weight[i];
    data.data.set([(c >> 16) & 0xff, (c >> 8) & 0xff, c & 0xff, Math.round(a * 255)], i * 4);
  }
  shine.ctx.putImageData(data, 0, 0);
}

export const GRID = { W, H };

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
    ctx.globalAlpha = breath;
    ctx.fillStyle = radial(ctx, shine.sunX, shine.sunY, shine.halo * swell, shine.color,
      [[0, 0.55], [0.3, 0.18], [1, 0]]);
    ctx.fillRect(shine.sunX - shine.halo * 2, shine.sunY - shine.halo * 2, shine.halo * 4, shine.halo * 4);
  }
  ctx.restore();
}
