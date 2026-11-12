// Mercury to Saturn: a port of Planets.java (JPL approximate Keplerian elements, Meeus ch. 41 magnitudes).
import * as Ephemeris from './ephemeris.js';

// a (au), e, I, L, long. perihelion, long. node, then their rates per century. Row 2 is the Earth.
const ELEMENTS = [
  [0.38709927, 0.20563593, 7.00497902, 252.2503235, 77.45779628, 48.33076593,
    0.00000037, 0.00001906, -0.00594749, 149472.67411175, 0.16047689, -0.12534081],
  [0.72333566, 0.00677672, 3.39467605, 181.9790995, 131.60246718, 76.67984255,
    0.0000039, -0.00004107, -0.0007889, 58517.81538729, 0.00268329, -0.27769418],
  [1.00000261, 0.01671123, -0.00001531, 100.46457166, 102.93768193, 0.0,
    0.00000562, -0.00004392, -0.01294668, 35999.37244981, 0.32327364, 0.0],
  [1.52371034, 0.0933941, 1.84969142, -4.55343205, -23.94362959, 49.55953891,
    0.00001847, 0.00007882, -0.00813131, 19140.30268499, 0.44441088, -0.29257343],
  [5.202887, 0.04838624, 1.30439695, 34.39644051, 14.72847983, 100.47390909,
    -0.00011607, -0.00013253, -0.00183714, 3034.74612775, 0.21252668, 0.20469106],
  [9.53667594, 0.05386179, 2.48599187, 49.95424423, 92.59887831, 113.66242448,
    -0.0012506, -0.00050991, 0.00193609, 1222.49362201, -0.41897216, -0.28867794],
];
const EARTH = 2;
const ROWS = [0, 1, 3, 4, 5];
const MAGNITUDE = [
  [-0.42, 0.038, -0.000273, 0.000002],
  [-4.4, 0.0009, 0.000239, -0.00000065],
  [-1.52, 0.016, 0, 0],
  [-9.4, 0.005, 0, 0],
  [-8.88, 0.044, 0, 0],
];
const AU_KM = 149597870.7;
const PRECESSION = 1.396971;
const length = (v) => Math.hypot(v[0], v[1], v[2]);

function eccentricAnomaly(meanDegrees, e) {
  const m = meanDegrees * Ephemeris.RAD;
  let anomaly = m + e * Math.sin(m);
  for (let i = 0; i < 8; i++) anomaly -= (anomaly - e * Math.sin(anomaly) - m) / (1 - e * Math.cos(anomaly));
  return anomaly;
}

function heliocentric(el, t) {
  const a = el[0] + el[6] * t;
  const e = el[1] + el[7] * t;
  const inc = (el[2] + el[8] * t) * Ephemeris.RAD;
  const perihelion = el[4] + el[10] * t;
  const node = el[5] + el[11] * t;
  const anomaly = eccentricAnomaly(Ephemeris.norm(el[3] + el[9] * t - perihelion + 180) - 180, e);
  const xp = a * (Math.cos(anomaly) - e);
  const yp = a * Math.sqrt(1 - e * e) * Math.sin(anomaly);
  const w = (perihelion - node) * Ephemeris.RAD;
  const o = node * Ephemeris.RAD;
  const cw = Math.cos(w), sw = Math.sin(w), co = Math.cos(o), so = Math.sin(o), ci = Math.cos(inc);
  return [
    (cw * co - sw * so * ci) * xp + (-sw * co - cw * so * ci) * yp,
    (cw * so + sw * co * ci) * xp + (-sw * so + cw * co * ci) * yp,
    sw * Math.sin(inc) * xp + cw * Math.sin(inc) * yp,
  ];
}

function position(index, planet, earth, jd) {
  const x = planet[0] - earth[0], y = planet[1] - earth[1], z = planet[2] - earth[2];
  const delta = Math.hypot(x, y, z);
  const lambda = Math.atan2(y, x) / Ephemeris.RAD + PRECESSION * Ephemeris.centuries(jd);
  const beta = Math.asin(z / delta) / Ephemeris.RAD;
  const r = length(planet);
  const sunEarth = length(earth);
  const phase = Math.acos((r * r + delta * delta - sunEarth * sunEarth) / (2 * r * delta)) / Ephemeris.RAD;
  const m = MAGNITUDE[index];
  const magnitude = m[0] + 5 * Math.log10(r * delta) + m[1] * phase + m[2] * phase * phase
    + m[3] * phase * phase * phase;
  return { place: Ephemeris.fromEcliptic(lambda, beta, delta * AU_KM, jd), magnitude };
}

// All five planets: [{place, magnitude}], Mercury first.
export function at(jd) {
  const t = Ephemeris.centuries(jd);
  const earth = heliocentric(ELEMENTS[EARTH], t);
  return ROWS.map((row, i) => position(i, heliocentric(ELEMENTS[row], t), earth, jd));
}

