// The colours of sunrise and sunset: a port of Twilight.java.
import * as SkyModel from './model.js';

export const NONE = { color: 0xffc560, strength: 0, belt: 0 };
export const BELT = 0xe08caa;
export const SHADOW = 0x283a6e;
const MAX_GRADE = 0.15;
const ALTITUDES = [8, 6, 2, -2, -5, -8, -12];
const COLORS = [0xffd27a, 0xffc560, 0xff8a3a, 0xff5428, 0xe0508c, 0x8a5ab4, 0x4a4a9e];
const OVERCAST = 0xa08470;
const FOG = 0xb4b0ac;

function color(sunAlt) {
  if (sunAlt >= ALTITUDES[0]) return COLORS[0];
  for (let i = 1; i < ALTITUDES.length; i++) {
    if (sunAlt >= ALTITUDES[i]) {
      const t = (ALTITUDES[i - 1] - sunAlt) / (ALTITUDES[i - 1] - ALTITUDES[i]);
      return SkyModel.lerpColor(COLORS[i - 1], COLORS[i], t);
    }
  }
  return COLORS[COLORS.length - 1];
}

function strength(sunAlt) {
  if (sunAlt >= 8 || sunAlt <= -12) return 0;
  if (sunAlt > 4) return (8 - sunAlt) / 4;
  if (sunAlt >= -3) return 1;
  return (sunAlt + 12) / 9;
}

function belt(sunAlt) {
  if (sunAlt >= 0.5 || sunAlt <= -8) return 0;
  if (sunAlt > -2.5) return (0.5 - sunAlt) / 3;
  return (sunAlt + 8) / 5.5;
}

export function at(sunAlt, fx) {
  let s = strength(sunAlt);
  if (s <= 0) return NONE;
  let c = color(sunAlt);
  let b = belt(sunAlt);
  if (fx.clouds > 0.85) {
    c = OVERCAST;
    s *= 0.3;
    b = 0;
  }
  if (fx.fog > 0) {
    c = SkyModel.lerpColor(c, FOG, fx.fog * 0.6);
    s *= 1 - fx.fog * 0.5;
    b *= 1 - fx.fog;
  }
  return { color: c, strength: s, belt: b };
}

export function cloudCatch(clouds) {
  if (clouds <= 0.1 || clouds >= 0.85) return 0;
  if (clouds < 0.2) return (clouds - 0.1) / 0.1;
  if (clouds <= 0.7) return 1;
  return (0.85 - clouds) / 0.15;
}

export const cloudColor = (base, glow, clouds) =>
  SkyModel.lerpColor(base, glow.color, glow.strength * cloudCatch(clouds) * 0.75);
export const grade = (glow) => glow.strength * MAX_GRADE;

