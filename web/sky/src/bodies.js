// The sun, the moon, the planets and the stars: a port of SkyBodies.java and StarCatalog.java. Sizes are
// in u, one pixel of a 1920-wide surface.
import * as Ephemeris from './ephemeris.js';
import * as Planets from './planets.js';
import * as SkyModel from './model.js';
import { layer, radial } from './model.js';

// build.py puts launcher/sky/src/main/assets/stars.csv here (Yale Bright Star Catalogue, V/50, to V 4.5).
const STARS_CSV = /*STARS*/'';

const ONE_PX_SCALE = 1920 / 180;
const PLANET_COLORS = [0xfff4e0, 0xfffff0, 0xffc09a, 0xfff0d8, 0xffe8b8];
const WHITE_BV = 0.6;

const catalog = (() => {
  const rows = STARS_CSV.split('\n').filter((line) => line && !line.startsWith('#')).map((l) => l.split(','));
  const pick = (i, empty) => Float32Array.from(rows, (r) => (r[i] === '' ? empty : parseFloat(r[i])));
  return { ra: pick(0, 0), dec: pick(1, 0), magnitude: pick(2, 9), colorIndex: pick(3, WHITE_BV), size: rows.length };
})();

// Star colour from B-V: blue-white under 0, white near 0.4, yellow near 1, orange over 1.4.
function tint(bv) {
  const lerp = SkyModel.lerpColor;
  if (bv < 0) return lerp(0xb4c8ff, 0xe6eeff, (bv + 0.4) / 0.4);
  if (bv < 0.5) return lerp(0xe6eeff, 0xffffff, bv / 0.5);
  if (bv < 1) return lerp(0xffffff, 0xffebc4, (bv - 0.5) / 0.5);
  return lerp(0xffebc4, 0xffc890, (bv - 1) / 0.6);
}

// 0 at the limiting magnitude, 1 a magnitude and a half brighter.
const visibility = (limit, magnitude) => Math.max(0, Math.min(1, (limit - magnitude) / 1.5));
// 1080p pixels: Sirius about 3, a magnitude 4 star under 1.
const pointRadius = (magnitude) => Math.max(0.7, 2.4 - 0.4 * magnitude);
export const unit = (p) => p.scale / ONE_PX_SCALE;

function disc(ctx, x, y, r, style) {
  ctx.fillStyle = style;
  ctx.beginPath();
  ctx.arc(x, y, Math.max(0.01, r), 0, Math.PI * 2);
  ctx.fill();
}

// How much partial clouds dim the sun: it stays a bright disc, and weather.js thins the clouds over it.
const SUN_CLOUD_DIM = 0.3;
// The sun's core, u: the real disc is 0.27 degrees (2.9 u); the glare of a bright light makes it look a
// little larger. GLARE is the bright haze round it.
const SUN_CORE = 4;
const SUN_GLARE = 40;

// clear is the open sky over the sun in the picture (SunRays.clearAtSun), 0 to 1. Behind a thick cloud the
// core and the glare fade out, and only a soft brightening of the cloud shows where the sun is.
function drawSun(ctx, p, sun, through, clear) {
  const u = unit(p);
  const x = p.x(sun.az), y = p.y(sun.alt);
  const glow = 160 * u;
  if (x < -glow || x > p.width + glow || y > p.height + glow) return;
  const seen = through * Math.max(0, Math.min(1, (clear - 0.3) / 0.5));
  const lit = through * (0.4 + 0.6 * seen);
  // Warmer and redder as it nears the horizon.
  const color = SkyModel.lerpColor(0xff8a3c, 0xfff2c8, Math.max(0, Math.min(1, sun.alt / 12)));
  disc(ctx, x, y, glow, radial(ctx, x, y, glow, color, [[0, 0.9 * lit], [0.2, 0.35 * lit], [1, 0]]));
  if (seen <= 0) return;
  const white = SkyModel.lerpColor(color, 0xffffff, 0.8);
  const glare = SUN_GLARE * u, core = SUN_CORE * u;
  disc(ctx, x, y, glare, radial(ctx, x, y, glare, white, [[0, 0.85 * seen], [0.15, 0.45 * seen], [1, 0]]));
  disc(ctx, x, y, core * 1.6, radial(ctx, x, y, core * 1.6, white, [[0, seen], [0.6, seen], [1, 0]]));
}

// The moon's near side, lunar longitude and latitude -90 to 90 degrees left to right and top to bottom: NASA
// SVS CGI Moon Kit (LRO LROC), public domain. build.py puts launcher/sky/src/main/assets/moon.jpg here as a
// data URL; the launcher reads the same file (MoonDisc.java).
const MOON_MAP = /*MOON*/'';
const moonMap = (() => {
  const image = new Image();
  const map = { size: 0, albedo: null };
  image.onload = () => {
    const { ctx } = layer(image.width, image.height);
    ctx.drawImage(image, 0, 0);
    const px = ctx.getImageData(0, 0, image.width, image.height).data;
    // Maria reflect about half the light of the highlands.
    map.albedo = Float32Array.from({ length: image.width * image.height }, (_, i) => 0.5 + 0.5 * px[i * 4] / 255);
    map.size = image.width;
  };
  if (MOON_MAP) image.src = MOON_MAP;
  return map;
})();

// The moon as the eye sees it, on a canvas 2r + 2 wide: each pixel of the disc is a point of the sphere,
// lit by the sun at the moon's phase angle (Lommel-Seeliger, the law for the dusty lunar soil), and its
// albedo is the map at that point. The terminator is soft and in the right place for any phase; on a thin
// crescent at night the earthshine shows the rest of the disc faintly.
// Moonlight adds to the sky's light: each pixel is the moon's colour at an opacity that grows with its light,
// so no part of the disc is darker than the sky behind it, and the unlit part is the sky itself (FLEET-412).
// The opacity is the albedo times the sunlight gamma-encoded (1 / 2.2), as the eye sees it: a linear ramp hid
// the dimmer lit part near the terminator, and a gibbous moon looked like a half moon. alpha scales the whole disc.
const MOON_RGB = [244, 241, 230];
function moonDisc(r, lit, limbAngle, northAngle, earthshine, alpha) {
  const size = Math.ceil(2 * r) + 2, c = size / 2;
  const { canvas, ctx } = layer(size, size);
  const image = ctx.createImageData(size, size);
  const cosI = 2 * lit - 1, sinI = Math.sqrt(Math.max(0, 1 - cosI * cosI));
  const sx = Math.cos(limbAngle) * sinI, sy = Math.sin(limbAngle) * sinI, sz = cosI;
  // North and west on the sky, on screen: the map's up and right.
  const nx = Math.cos(northAngle), ny = Math.sin(northAngle);
  const wx = -ny, wy = nx;
  for (let py = 0; py < size; py++) {
    for (let px = 0; px < size; px++) {
      const dx = (px + 0.5 - c) / r, dy = (py + 0.5 - c) / r;
      const d = Math.hypot(dx, dy);
      const cover = Math.max(0, Math.min(1, (1 - d) * r + 0.5));
      if (cover <= 0) continue;
      const z = Math.sqrt(Math.max(0, 1 - d * d));
      const toSun = dx * sx + dy * sy + z * sz;
      const light = toSun > 0 ? Math.min(1, 2 * toSun / (toSun + z + 1e-3)) : 0;
      let albedo = 0.8;
      if (moonMap.size) {
        const west = dx * wx + dy * wy, north = dx * nx + dy * ny;
        const lon = Math.atan2(west, z), lat = Math.asin(Math.max(-1, Math.min(1, north)));
        const u = Math.min(moonMap.size - 1, Math.floor((lon / Math.PI + 0.5) * moonMap.size));
        const v = Math.min(moonMap.size - 1, Math.floor((0.5 - lat / Math.PI) * moonMap.size));
        albedo = moonMap.albedo[v * moonMap.size + u];
      }
      const glow = albedo * Math.max(Math.pow(light, 1 / 2.2), earthshine);
      const i = (py * size + px) * 4;
      image.data.set(MOON_RGB, i);
      image.data[i + 3] = 255 * cover * glow * alpha;
    }
  }
  ctx.putImageData(image, 0, 0);
  return canvas;
}

// sky: {place: {jd, lat, lon}, sunEq, sunAlt, through}. Draws the moon's halo on ctx and returns the disc as a
// full-size sprite {canvas, x, y} (its top-left on whole surface pixels), or null when the moon does not show:
// on the half-size bodies layer the 18 px disc lost the map (FLEET-636).
function drawMoon(ctx, p, sky) {
  const { jd, lat, lon } = sky.place;
  const moonEq = Ephemeris.moon(jd);
  const moon = Ephemeris.topocentric(Ephemeris.horizontal(moonEq, jd, lat, lon), moonEq);
  // About three times the real 0.26 degree, so the maria still show at 1080p (FLEET-370).
  const r = 8 * unit(p);
  if (!p.shows(moon, r)) return null;
  // A pale disc in the daylight, full strength once the sun is down.
  const alpha = (sky.sunAlt > 0 ? 0.55 : 1) * sky.through;
  const x = p.x(moon.az), y = p.y(moon.alt);
  const lit = Ephemeris.illumination(moonEq, sky.sunEq);
  disc(ctx, x, y, r * 3, radial(ctx, x, y, r * 3, 0xdde4f0, [[0, 0.2 * lit * alpha], [1, 0]]));
  const earthshine = sky.sunAlt < -6 ? 0.08 * Math.max(0, 1 - lit / 0.3) : 0;
  const canvas = moonDisc(r, lit, Ephemeris.brightLimbOnScreen(moonEq, sky.sunEq, jd, lat, lon),
    Ephemeris.moonOnScreen(0, moonEq, jd, lat, lon), earthshine, alpha);
  return { canvas, x: Math.round(x - canvas.width / 2), y: Math.round(y - canvas.height / 2) };
}

// Sun, moon and planets in surface coordinates; place is {jd, lat, lon}. The caller masks by the sky.
// sunClear: the open sky over the sun in the picture (SunRays.clearAtSun). Returns the moon's sprite (drawMoon).
export function draw(ctx, p, place, fx, sunClear) {
  if (fx.overcast) return null;
  const { jd, lat, lon } = place;
  const through = 1 - fx.clouds * 0.7;
  const sunEq = Ephemeris.sun(jd);
  const sun = Ephemeris.horizontal(sunEq, jd, lat, lon);
  if (sun.alt > -1) drawSun(ctx, p, sun, 1 - fx.clouds * SUN_CLOUD_DIM, sunClear);
  const moon = drawMoon(ctx, p, { place, sunEq, sunAlt: sun.alt, through });
  const limit = SkyModel.limitingMagnitude(sun.alt);
  Planets.at(jd).forEach((planet, i) => {
    const at = Ephemeris.horizontal(planet.place, jd, lat, lon);
    const alpha = visibility(limit, planet.magnitude) * through;
    if (alpha <= 0 || !p.shows(at, 0)) return;
    disc(ctx, p.x(at.az), p.y(at.alt), pointRadius(planet.magnitude) * unit(p), SkyModel.rgba(PLANET_COLORS[i], alpha));
  });
  return moon;
}

// The stars above the land this minute: [{x, y, r, color, alpha, phase}], alpha weighted by the sky mask.
export function stars(p, place, sunAlt, fx, sky) {
  const out = [];
  if (sunAlt > -6 || fx.overcast) return out;
  const limit = SkyModel.limitingMagnitude(sunAlt);
  const through = 1 - fx.clouds * 0.85;
  const u = unit(p);
  for (let i = 0; i < catalog.size; i++) {
    let alpha = visibility(limit, catalog.magnitude[i]) * through;
    if (alpha <= 0) continue;
    const eq = Ephemeris.precess(catalog.ra[i], catalog.dec[i], place.jd);
    const at = Ephemeris.horizontal(eq, place.jd, place.lat, place.lon);
    if (!p.shows(at, 0)) continue;
    const x = p.x(at.az), y = p.y(at.alt);
    alpha *= sky.at(x, y, p.width, p.height);
    if (alpha < 0.05) continue;
    out.push({
      x, y, r: pointRadius(catalog.magnitude[i]) * u * 0.8, alpha,
      color: tint(catalog.colorIndex[i]), phase: (i * 0.618034) % 1,
    });
  }
  return out;
}

// A slow twinkle: each star breathes between 70 and 100 percent at its own pace.
export function twinkle(ctx, list, millis) {
  const t = millis / 1000;
  for (const s of list) {
    const k = 0.85 + 0.15 * Math.sin(t * (1.3 + s.phase * 0.4) + s.phase * 6.3);
    disc(ctx, s.x, s.y, s.r, SkyModel.rgba(s.color, s.alpha * k));
  }
}
