// The page: shows the pack every screen shares, keeps the weather and the frame up to date, and draws
// (a port of SkyController.java and SkyRenderer.java for Lively Wallpaper).
import * as SkyModel from './model.js';
import * as SkyBodies from './bodies.js';
import { layer } from './model.js';
import { SkyFrame } from './frame.js';
import { WeatherLayer } from './weather.js';
import * as SunRays from './rays.js';
import { Living } from './living.js';

const query = new URLSearchParams(location.search);
const number = (name, fallback) => {
  const v = parseFloat(query.get(name));
  return Number.isFinite(v) ? v : fallback;
};
const canvas = document.getElementById('sky');
const ctx = canvas.getContext('2d', { alpha: false });
const TOKEN = query.get('token') || '';
const FACING = number('facing', 180);
const AT = { lat: number('lat', 34.703), lon: number('lon', 33.0502) };
const FIXED_TIME = query.get('time') ? new Date(query.get('time')).getTime() || 0 : 0;
const FIXED_CODE = Math.trunc(number('code', -1));
const FIXED_CLOUDS = Math.trunc(number('clouds', -1));
// shine=0 leaves out the sun's shine: a still with and one without it show what it adds.
const SHINE = query.get('shine') !== '0';
const FIXED_PACK = query.get('pack') || '';
// Open-Meteo's forecast endpoint, set on the canvas like the launcher's weather_api.
const WEATHER_API = canvas.dataset.weatherApi;
const FIELDS = 'temperature_2m,weather_code,is_day,cloud_cover_low,cloud_cover_mid,cloud_cover_high,precipitation,'
  + 'rain,snowfall,wind_speed_10m,wind_direction_10m,visibility';
const MINUTE = 60000;
const WEATHER_MS = 10 * MINUTE;
const INDEX_MS = 5 * MINUTE;
const CURRENT_MS = 30000;
const FADE_MS = 1500;
// The moving picture's frame time: 15 frames a second (docs/live-sky.md, Frame rate).
const MOTION_MS = 66;
// The reading an override edits when no real one came in yet.
const MILD = { code: 0, cloudCover: 0, precipitation: 0, snowfall: 0, windKmh: 0, windFrom: 0, visibility: 50000 };

// The sky routes sit one folder above this page: /api/tv/device/sky/web/index.html.
const api = new URL('../', location.href);
const url = (path, extra = '') => `${new URL(path, api)}?token=${encodeURIComponent(TOKEN)}${extra}`;
const weatherLayer = new WeatherLayer();
// The moving picture (WebGL); without it the page shows the minute's still.
const living = Living.create();
const state = {
  revs: {}, order: [], wantedId: '', pack: null, frame: null, shown: null, fade: null,
  weather: null, weatherAt: 0, indexAt: 0, currentAt: 0, raysAt: 0,
  timer: 0, framePending: false, composing: false, again: false,
};

async function getJson(href) {
  const response = await fetch(href, { cache: 'no-store' });
  if (!response.ok) throw new Error(`${response.status} ${href.split('?')[0]}`);
  return response.json();
}

function image(href) {
  const img = new Image();
  img.src = href;
  return img.decode().then(() => img);
}

// One pack: scene.json and both masks now, each picture on first use; 4K pictures on a big screen. A
// surface wider than 2.5:1 (two screens side by side) takes the pack's 32:9 wide set when it has one.
async function loadPack(id, rev) {
  const extra = `&rev=${rev}`;
  const scene = await getJson(url(`${id}/scene.json`, extra));
  const wide = innerWidth / innerHeight > 2.5 && scene.wide;
  const dir = wide ? `${id}/wide` : id;
  const [sky, depth] = await Promise.all([image(url(`${dir}/sky.png`, extra)), image(url(`${dir}/depth.png`, extra))]);
  const suffix = Math.max(screen.width, innerWidth) * devicePixelRatio > 2000 ? '_4k' : '';
  const pictures = new Map();
  const picture = (variant) => {
    if (!pictures.has(variant)) {
      const loading = image(url(`${dir}/${variant}${suffix}.jpg`, extra));
      loading.catch(() => pictures.delete(variant));
      pictures.set(variant, loading);
    }
    return pictures.get(variant);
  };
  const horizon = Number((wide || scene).horizon ?? 0.5);
  return { id, rev, horizon, aspect: wide ? 32 / 9 : 16 / 9, sky, depth, picture };
}

async function fetchWeather() {
  state.weatherAt = Date.now();
  try {
    const href = `${WEATHER_API}?latitude=${AT.lat}&longitude=${AT.lon}&current=${FIELDS}&timezone=auto`;
    const c = (await getJson(href)).current;
    state.weather = {
      code: c.weather_code,
      cloudCover: SkyModel.seenCover(c.cloud_cover_low ?? 0, c.cloud_cover_mid ?? 0, c.cloud_cover_high ?? 0),
      precipitation: c.precipitation ?? 0,
      snowfall: c.snowfall ?? 0, windKmh: c.wind_speed_10m ?? 0, windFrom: c.wind_direction_10m ?? 0,
      visibility: c.visibility ?? 50000,
    };
    compose();
  } catch (e) {
    state.weatherAt = 0;   // offline: try again on the next minute tick
    console.warn('weather', e);
  }
}

// The live reading with the debug overrides of the URL.
function shownWeather() {
  if (FIXED_CODE < 0 && FIXED_CLOUDS < 0) return state.weather;
  const base = state.weather || MILD;
  return {
    ...base, code: FIXED_CODE >= 0 ? FIXED_CODE : base.code,
    cloudCover: FIXED_CLOUDS >= 0 ? FIXED_CLOUDS : base.cloudCover,
  };
}

async function fetchIndex() {
  state.indexAt = Date.now();
  try {
    const index = await getJson(url('index.json'));
    state.revs = index.packs || {};
    state.order = Array.isArray(index.order) ? index.order : [];
  } catch (e) {
    state.indexAt = 0;
    console.warn('index', e);
  }
}

// The pack every screen shows; without the server's pick, the newest pack of the index.
async function fetchCurrent() {
  state.currentAt = Date.now();
  const { revs, order } = state;
  try {
    state.wantedId = FIXED_PACK || (await getJson(url('current'))).id || '';
  } catch {
    state.wantedId = '';
  }
  if (!(state.wantedId in revs)) state.wantedId = order.find((id) => id in revs) || Object.keys(revs)[0] || '';
}

// The pack and the frame for the wanted pack on the current surface; both reused while they still fit.
async function target(width, height) {
  const { wantedId, pack, frame } = state;
  const rev = state.revs[wantedId] ?? 0;
  let next = pack;
  if (wantedId && (!pack || pack.id !== wantedId || pack.rev !== rev)) next = await loadPack(wantedId, rev);
  if (!next) return null;
  if (frame && frame.pack === next && frame.width === width && frame.height === height) return frame;
  return new SkyFrame(next, width, height, FACING);
}

// The composed frame goes on screen; a new pack crossfades from a still of the old one.
function show(frame, result) {
  const { width, height } = frame;
  if (state.shown && state.pack !== frame.pack && canvas.width === width && canvas.height === height) {
    const old = layer(width, height);
    old.ctx.drawImage(canvas, 0, 0);
    state.fade = { canvas: old.canvas, start: performance.now() };
  }
  if (canvas.width !== width || canvas.height !== height) {
    canvas.width = width;
    canvas.height = height;
  }
  state.pack = frame.pack;
  state.frame = frame;
  state.shown = result;
  wake();
}

// Composes the minute's frame; while one composition runs, one more waits.
async function compose() {
  if (state.composing) {
    state.again = true;
    return;
  }
  state.composing = true;
  try {
    const frame = await target(Math.round(innerWidth * devicePixelRatio), Math.round(innerHeight * devicePixelRatio));
    if (frame) {
      const reading = shownWeather();
      const fx = reading ? SkyModel.effects(reading, FACING) : SkyModel.CALM;
      const result = await frame.compose(FIXED_TIME || Date.now(), AT, fx, living);
      weatherLayer.set(fx, frame, result, ctx);
      show(frame, result);
    }
  } catch (e) {
    console.warn('compose', e);
  } finally {
    state.composing = false;
    if (state.again) {
      state.again = false;
      compose();
    }
  }
}

function drawFade(now) {
  const t = (now - state.fade.start) / FADE_MS;
  if (t >= 1) {
    state.fade = null;
    return;
  }
  ctx.globalAlpha = 1 - t * t * (3 - 2 * t);
  ctx.drawImage(state.fade.canvas, 0, 0, canvas.width, canvas.height);
  ctx.globalAlpha = 1;
}

function draw() {
  state.framePending = false;
  const { shown, frame } = state;
  if (!shown) return;
  const now = performance.now();
  const moving = living && living.ready;
  ctx.drawImage(moving ? living.render(frame, now, weatherLayer.fx.windDx) : shown.canvas, 0, 0);
  SkyBodies.twinkle(ctx, shown.stars, now);
  weatherLayer.draw(ctx, frame, now);
  const shine = SHINE && shown.shine;
  if (shine) {
    // The rays follow the drifting clouds once a second.
    if (now - state.raysAt >= 1000) {
      state.raysAt = now;
      const cover = weatherLayer.cover(frame, SunRays.GRID.W, SunRays.GRID.H);
      if (cover) SunRays.occlude(shine, cover);
    }
    SunRays.draw(ctx, shine, now);
  }
  if (state.fade) drawFade(now);
  let delay = state.fade ? 16 : weatherLayer.frameDelay(shown.stars.length > 0);
  if (moving) delay = delay === 0 ? MOTION_MS : Math.min(delay, MOTION_MS);
  if (shine) delay = delay === 0 ? SunRays.FRAME_MS : Math.min(delay, SunRays.FRAME_MS);
  if (delay > 0) state.timer = setTimeout(wake, delay);
}

// Draws on the next display frame, whatever was scheduled.
function wake() {
  clearTimeout(state.timer);
  if (state.framePending) return;
  state.framePending = true;
  requestAnimationFrame(draw);
}

// Once a minute, and at once on a resume: the index, the shared pick and the weather when due.
async function update() {
  const now = Date.now();
  if (now - state.indexAt >= INDEX_MS) await fetchIndex();
  if (now - state.currentAt >= CURRENT_MS) await fetchCurrent();
  if (now - state.weatherAt >= WEATHER_MS) fetchWeather();
  compose();
}

// The shared pick every 30 seconds; a new id swaps the pack at once.
async function poll() {
  const before = state.wantedId;
  await fetchCurrent();
  if (state.wantedId !== before) compose();
}

let resizeTimer = 0;
addEventListener('resize', () => {
  clearTimeout(resizeTimer);
  resizeTimer = setTimeout(compose, 300);
});
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') update();
});
setInterval(update, MINUTE);
setInterval(poll, CURRENT_MS);
update();
