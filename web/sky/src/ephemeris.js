// Where the sun and the moon stand in the sky: a port of launcher/sky Ephemeris.java (the low-precision
// formulas of the Astronomical Almanac, good to about 0.3 degree). Angles in degrees; equatorial places
// are {ra, dec, km}, horizontal ones {alt, az}.
const J2000 = 2451545.0;
const AU_KM = 149597870.7;
const EARTH_RADIUS_KM = 6378.14;
export const RAD = Math.PI / 180;
export const sind = (d) => Math.sin(d * RAD);
const cosd = (d) => Math.cos(d * RAD);
const tand = (d) => Math.tan(d * RAD);
const deg = (r) => r / RAD;
const clamp = (c) => Math.max(-1, Math.min(1, c));

export function norm(degrees) {
  const d = degrees % 360;
  return d < 0 ? d + 360 : d;
}

export const julianDay = (epochMillis) => epochMillis / 86400000 + 2440587.5;
export const centuries = (jd) => (jd - J2000) / 36525;
const obliquity = (jd) => 23.439291 - 0.0130042 * centuries(jd);

function siderealTime(jd, lon) {
  const t = centuries(jd);
  const gmst = 280.46061837 + 360.98564736629 * (jd - J2000) + 0.000387933 * t * t - t * t * t / 38710000;
  return norm(gmst + lon);
}

export function fromEcliptic(lambda, beta, km, jd) {
  const e = obliquity(jd);
  const ra = deg(Math.atan2(sind(lambda) * cosd(e) - tand(beta) * sind(e), cosd(lambda)));
  const dec = deg(Math.asin(sind(beta) * cosd(e) + cosd(beta) * sind(e) * sind(lambda)));
  return { ra: norm(ra), dec, km };
}

export function sun(jd) {
  const n = jd - J2000;
  const g = (357.528 + 0.9856003 * n) * RAD;
  const lambda = 280.46 + 0.9856474 * n + 1.915 * Math.sin(g) + 0.02 * Math.sin(2 * g);
  const au = 1.00014 - 0.01671 * Math.cos(g) - 0.00014 * Math.cos(2 * g);
  return fromEcliptic(lambda, 0, au * AU_KM, jd);
}

export function moon(jd) {
  const t = centuries(jd);
  const lambda = 218.32 + 481267.881 * t
    + 6.29 * sind(135.0 + 477198.87 * t) - 1.27 * sind(259.3 - 413335.36 * t)
    + 0.66 * sind(235.7 + 890534.22 * t) + 0.21 * sind(269.9 + 954397.74 * t)
    - 0.19 * sind(357.5 + 35999.05 * t) - 0.11 * sind(186.5 + 966404.03 * t);
  const beta = 5.13 * sind(93.3 + 483202.02 * t) + 0.28 * sind(228.2 + 960400.89 * t)
    - 0.28 * sind(318.3 + 6003.15 * t) - 0.17 * sind(217.6 - 407332.21 * t);
  const parallax = 0.9508 + 0.0518 * cosd(135.0 + 477198.87 * t) + 0.0095 * cosd(259.3 - 413335.36 * t)
    + 0.0078 * cosd(235.7 + 890534.22 * t) + 0.0028 * cosd(269.9 + 954397.74 * t);
  return fromEcliptic(lambda, beta, EARTH_RADIUS_KM / sind(parallax), jd);
}

export function horizontal(body, jd, lat, lon) {
  const hourAngle = siderealTime(jd, lon) - body.ra;
  const sinAlt = sind(lat) * sind(body.dec) + cosd(lat) * cosd(body.dec) * cosd(hourAngle);
  const az = deg(Math.atan2(-cosd(body.dec) * sind(hourAngle),
    sind(body.dec) * cosd(lat) - cosd(body.dec) * sind(lat) * cosd(hourAngle)));
  return { alt: deg(Math.asin(sinAlt)), az: norm(az) };
}

export function topocentric(geocentric, moonEq) {
  const parallax = deg(Math.asin(EARTH_RADIUS_KM / moonEq.km));
  return { alt: geocentric.alt - parallax * cosd(geocentric.alt), az: geocentric.az };
}

export function illumination(moonEq, sunEq) {
  const elongation = Math.acos(clamp(sind(sunEq.dec) * sind(moonEq.dec)
    + cosd(sunEq.dec) * cosd(moonEq.dec) * cosd(sunEq.ra - moonEq.ra)));
  const phase = Math.atan2(sunEq.km * Math.sin(elongation), moonEq.km - sunEq.km * Math.cos(elongation));
  return (1 + Math.cos(phase)) / 2;
}

// Radians from the screen's +x axis (y down) toward a position angle on the moon's disc (radians from the
// celestial north through east).
export function moonOnScreen(positionAngle, moonEq, jd, lat, lon) {
  const hourAngle = (siderealTime(jd, lon) - moonEq.ra) * RAD;
  const parallactic = Math.atan2(Math.sin(hourAngle),
    tand(lat) * cosd(moonEq.dec) - sind(moonEq.dec) * Math.cos(hourAngle));
  const fromZenith = positionAngle - parallactic;
  return Math.atan2(-Math.cos(fromZenith), -Math.sin(fromZenith));
}

// Radians from the screen's +x axis (y down) toward the moon's bright limb.
export function brightLimbOnScreen(moonEq, sunEq, jd, lat, lon) {
  const limb = Math.atan2(cosd(sunEq.dec) * sind(sunEq.ra - moonEq.ra),
    sind(sunEq.dec) * cosd(moonEq.dec) - cosd(sunEq.dec) * sind(moonEq.dec) * cosd(sunEq.ra - moonEq.ra));
  return moonOnScreen(limb, moonEq, jd, lat, lon);
}

// A J2000 place moved to the equinox of the date (first order).
export function precess(ra, dec, jd) {
  const years = (jd - J2000) / 365.25;
  const dra = (3.075 + 1.336 * sind(ra) * tand(dec)) * 15 / 3600 * years;
  const ddec = 20.04 / 3600 * cosd(ra) * years;
  return { ra: norm(ra + dra), dec: dec + ddec, km: 0 };
}

