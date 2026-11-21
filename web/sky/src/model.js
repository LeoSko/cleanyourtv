// The rules of docs/live-sky.md as numbers: a port of SkyModel.java. Colours are 0xRRGGBB numbers.
import * as Ephemeris from './ephemeris.js';

export const CALM = { clouds: 0, overcast: false, rainDrops: 0, snowFlakes: 0, fog: 0, storm: false, windDx: 0 };

export function lerpColor(from, to, t) {
  const f = Math.max(0, Math.min(1, t));
  const channel = (shift) => {
    const a = (from >> shift) & 0xff;
    return Math.round(a + (((to >> shift) & 0xff) - a) * f) << shift;
  };
  return channel(16) | channel(8) | channel(0);
}

export function rgba(color, alpha = 1) {
  const a = Math.max(0, Math.min(1, alpha));
  return `rgba(${(color >> 16) & 0xff},${(color >> 8) & 0xff},${color & 0xff},${a.toFixed(4)})`;
}

export function blend(sunAlt, morning) {
  const warm = morning ? 'dawn' : 'dusk';
  if (sunAlt > 10) return { from: 'day', to: 'day', t: 0 };
  if (sunAlt > 0) return { from: 'day', to: warm, t: (10 - sunAlt) / 10 };
  if (sunAlt > -6) return { from: warm, to: 'blue', t: -sunAlt / 6 };
  if (sunAlt > -12) return { from: 'blue', to: 'night', t: (-6 - sunAlt) / 6 };
  return { from: 'night', to: 'night', t: 0 };
}

// Full night darkens the picture by this share: a night photo is brighter than the eye's night.
export const NIGHT_DIM = 0.7;

// The black veil over the picture, 0 to 1: an overcast sky dulls it, and the dark darkens it from sunset (0
// degrees) to astronomical night (-18). The light outside falls fastest just after sunset, so the veil
// follows the square root: at -4.5 degrees it is already half of the night's.
export function dim(fx, sunAlt) {
  const weather = fx.overcast ? 0.3 : 0;
  const night = NIGHT_DIM * Math.sqrt(Math.max(0, Math.min(1, -sunAlt / 18)));
  return 1 - (1 - weather) * (1 - night);
}

export const limitingMagnitude = (sunAlt) => (sunAlt > -2 ? -6 : Math.min(4.5, -4 + (-2 - sunAlt) * 0.85));

// The centre crop {l, t, r, b} (fractions of the picture) that fills a width x height surface.
export function crop(imageAspect, width, height) {
  const surface = width / height;
  if (surface < imageAspect) {
    const keep = surface / imageAspect;
    return [(1 - keep) / 2, 0, (1 + keep) / 2, 1];
  }
  const keep = imageAspect / surface;
  return [0, (1 - keep) / 2, 1, (1 + keep) / 2];
}

function wrap180(degrees) {
  const d = Ephemeris.norm(degrees + 180) - 180;
  return d === -180 ? 180 : d;
}

export function projection(width, height, cut, horizon, facing) {
  const horizonY = (horizon - cut[1]) / (cut[3] - cut[1]) * height;
  const scale = Math.max(width, height) / 180;
  const x = (azimuth) => width / 2 + wrap180(azimuth - facing) * scale;
  // Altitude fits the zenith above the horizon, so a high horizon still shows the noon sun.
  const lift = Math.min(scale, horizonY / 90);
  const y = (altitude) => horizonY - altitude * lift;
  const shows = (body, margin) => {
    if (body.alt < 0) return false;
    const bx = x(body.az), by = y(body.alt);
    return bx >= -margin && bx <= width + margin && by >= -margin && by <= height + margin;
  };
  return { width, height, horizonY, facing, scale, lift, x, y, shows };
}

function rainDrops(code, mm) {
  let base;
  if (code >= 51 && code <= 57) base = 120 + (code - 51) * 30;
  else if (code >= 61 && code <= 67) base = code === 61 || code === 66 ? 220 : code === 63 ? 400 : 650;
  else if (code >= 80 && code <= 82) base = 260 + (code - 80) * 200;
  else if (code >= 95) base = 650;
  else return 0;
  return Math.trunc(Math.min(800, Math.max(base, mm * 120)));
}

function snowFlakes(code, cm) {
  let base;
  if (code >= 71 && code <= 75) base = 80 + (code - 71) * 45;
  else if (code === 77) base = 60;
  else if (code === 85 || code === 86) base = code === 85 ? 120 : 240;
  else return 0;
  return Math.trunc(Math.min(350, Math.max(base, cm * 120)));
}

// Thin high cirrus lets the sun through and hardly greys the sky; Open-Meteo's total cover counts it in full,
// so a day with few low clouds under a cirrus veil read as overcast (FLEET-421).
const HIGH_CLOUD_WEIGHT = 0.25;

// The cloud cover the eye sees, percent, from Open-Meteo's low, mid and high layer covers in percent.
export function seenCover(low, mid, high) {
  return 100 * (1 - (1 - low / 100) * (1 - mid / 100) * (1 - HIGH_CLOUD_WEIGHT * high / 100));
}

// The weather mapping for a view toward facing degrees; w is an Open-Meteo "current" reading.
export function effects(w, facing) {
  const code = w.code;
  const fog = code === 45 || code === 48 || w.visibility < 1000;
  const clouds = Math.max(0, Math.min(100, w.cloudCover)) / 100;
  const windDx = w.windKmh / 3.6 * 0.15 * Ephemeris.sind(w.windFrom + 180 - facing);
  let fogStrength = 0;
  if (fog) fogStrength = w.visibility < 1000 ? Math.max(0.4, 1 - w.visibility / 1000) : 0.6;
  return {
    clouds, overcast: clouds >= 0.9, rainDrops: rainDrops(code, w.precipitation),
    snowFlakes: snowFlakes(code, w.snowfall), fog: fogStrength, storm: code >= 95, windDx,
  };
}

export const animated = (fx) => fx.clouds > 0.05 || fx.rainDrops > 0 || fx.snowFlakes > 0 || fx.fog > 0 || fx.storm;


// A small seeded generator, so each layer scatters its drops and blobs the same way on every load.
export function seeded(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6d2b79f5) >>> 0;
    let t = s;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

// A canvas of the given size with its 2D context.
export function layer(width, height) {
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.round(width));
  canvas.height = Math.max(1, Math.round(height));
  return { canvas, ctx: canvas.getContext('2d') };
}

// A soft radial gradient: stops are [offset, alpha]; the colour fades to transparent at the rim.
export function radial(ctx, x, y, r, color, stops) {
  const g = ctx.createRadialGradient(x, y, 0, x, y, Math.max(0.01, r));
  for (const [offset, alpha] of stops) g.addColorStop(offset, rgba(color, alpha));
  return g;
}
