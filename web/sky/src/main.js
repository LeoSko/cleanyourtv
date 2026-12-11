// The page: shows the pack every screen shares, keeps the weather and the frame up to date, and draws
// (a port of SkyController.java and SkyRenderer.java for Lively Wallpaper).
import * as SkyModel from './model.js';
import * as SkyBodies from './bodies.js';
import { SkyFrame } from './frame.js';
import { WeatherLayer } from './weather.js';
import * as SunRays from './rays.js';
import { Living, MAX_STEP_MS, shift } from './living.js';
import { RainGlass } from './rainglass.js';

const query = new URLSearchParams(location.search);
const number = (name, fallback) => {
  const v = parseFloat(query.get(name));
  return Number.isFinite(v) ? v : fallback;
};
// The overlay: stars and weather over the moving picture, or the still picture without WebGL.
const canvas = document.getElementById('sky');
const ctx = canvas.getContext('2d');
// The sun's shine, screened over the layers below by CSS. It is soft (a small ray map and a halo), so it draws
// at a quarter of the size and CSS stretches it.
const SHINE_SCALE = 0.25;
const shineCanvas = document.getElementById('shine');
const shineCtx = shineCanvas.getContext('2d');
// The old pack's last frame while the new pack fades in.
const fadeCanvas = document.getElementById('fade');
const TOKEN = query.get('token') || '';
const FACING = number('facing', 180);
const AT = { lat: number('lat', 34.703), lon: number('lon', 33.0502) };
const FIXED_TIME = query.get('time') ? new Date(query.get('time')).getTime() || 0 : 0;
const FIXED_CODE = Math.trunc(number('code', -1));
const FIXED_CLOUDS = Math.trunc(number('clouds', -1));
// shine=0 leaves out the sun's shine: a still with and one without it show what it adds.
const SHINE = query.get('shine') !== '0';
const FIXED_PACK = query.get('pack') || '';
// motion=<seconds> holds every moving part at that moment: two stills of one page are the same picture.
const FIXED_MOTION = query.has('motion') ? number('motion', 0) * 1000 : -1;
// Open-Meteo's forecast endpoint, set on the canvas like the launcher's weather_api.
const WEATHER_API = canvas.dataset.weatherApi;
const FIELDS = 'temperature_2m,weather_code,is_day,cloud_cover_low,cloud_cover_mid,cloud_cover_high,precipitation,'
  + 'rain,snowfall,wind_speed_10m,wind_direction_10m,visibility';
const MINUTE = 60000;
const WEATHER_MS = 10 * MINUTE;
const INDEX_MS = 5 * MINUTE;
const CURRENT_MS = 30000;
const FADE_MS = 1500;
// The moving picture draws again when it moved a pixel of a picture this wide: a 7680 px span draws as often
// as one 4K screen, about 5 times a second (docs/live-sky.md, Frame rate).
const STEP_WIDTH = 3840;
// The reading an override edits when no real one came in yet.
const MILD = { code: 0, cloudCover: 0, precipitation: 0, snowfall: 0, windKmh: 0, windFrom: 0, visibility: 50000 };

// The sky routes sit one folder above this page: /api/tv/device/sky/web/index.html.
const api = new URL('../', location.href);
const url = (path, extra = '') => `${new URL(path, api)}?token=${encodeURIComponent(TOKEN)}${extra}`;
// The rain on the glass, over the overlay and under the sun's shine; null without WebGL.
const rainGlass = RainGlass.create();
if (rainGlass) canvas.after(rainGlass.canvas);
const weatherLayer = new WeatherLayer(rainGlass);
// The moving picture (WebGL); without it the page shows the minute's still.
// scale=<0.25..1> draws the sky's flow at that share of the resolution; scale=auto picks it, and on a slower
// GPU a half-size page, once after the start. size=<0.25..1> composes the whole page at that share of the
// screen's resolution, CSS stretches it: on a weak GPU at 4K each full-size surface costs it much (FLEET-570).
const living = Living.create(query.get('scale') || 1, number('size', 1));
if (living) document.body.prepend(living.canvas);
const state = {
  revs: {}, order: [], wantedId: '', pack: null, frame: null, shown: null, fade: null,
  weather: null, weatherAt: 0, indexAt: 0, currentAt: 0, raysAt: 0,
  // What each layer last drew: the composition it drew from and when (the motion's clock for the picture).
  // frameAt: the last frame any layer drew in.
  drawn: {
    picture: null, flow: null, t: 0, overlay: null, overlayAt: 0, overlayUsed: false, overlayStill: false,
    shine: null, shineAt: 0, frameAt: -1,
  },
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
  return new SkyFrame(next, width, height, FACING, living ? 1 : 2);
}

// The composed frame goes on screen; a new pack crossfades from a still of the old one.
function show(frame, result) {
  const { width, height } = frame;
  const old = state.frame;
  if (state.shown && state.pack !== frame.pack && old.width === width && old.height === height) {
    fadeCanvas.width = width;
    fadeCanvas.height = height;
    const last = fadeCanvas.getContext('2d');
    // The WebGL picture is readable only in the task that draws it.
    if (living && living.ready) {
      last.drawImage(living.render(old, state.drawn.t, weatherLayer.fx.windDx), 0, 0, width, height);
    }
    if (!canvas.hidden) last.drawImage(canvas, 0, 0);
    if (!shineCanvas.hidden) {
      last.globalCompositeOperation = 'screen';
      last.drawImage(shineCanvas, 0, 0, width, height);
    }
    fadeCanvas.style.opacity = 1;
    fadeCanvas.hidden = false;
    state.fade = { start: performance.now() };
  }
  const small = [Math.ceil(width * SHINE_SCALE), Math.ceil(height * SHINE_SCALE)];
  if (shineCanvas.width !== small[0] || shineCanvas.height !== small[1]) {
    [shineCanvas.width, shineCanvas.height] = small;
    shineCtx.setTransform(SHINE_SCALE, 0, 0, SHINE_SCALE, 0, 0);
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
    const size = devicePixelRatio * (living ? living.size : 1);
    const frame = await target(Math.round(innerWidth * size), Math.round(innerHeight * size));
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
    fadeCanvas.hidden = true;
    // A full-size canvas costs a small GPU much of its memory: keep none while no fade runs.
    fadeCanvas.width = fadeCanvas.height = 1;
    return;
  }
  fadeCanvas.style.opacity = 1 - t * t * (3 - 2 * t);
}

// Whether a layer that last drew at `at` waits on at `now`, drawing every `period` ms: once half its period
// passed, it joins a frame another layer draws in, so the compositor gets fewer frames (FLEET-570).
function waits(at, period, now) {
  return now - at < (state.drawn.frameAt === now ? period / 2 : period);
}

// The moving picture, when it moved a step since its last frame or the minute's composition changed;
// milliseconds until it looks again, 0 without WebGL.
function drawPicture(shown, frame, now) {
  if (!living || !living.ready) {
    if (living) living.canvas.hidden = true;
    return 0;
  }
  living.canvas.hidden = false;
  const drawn = state.drawn;
  const t = FIXED_MOTION >= 0 ? FIXED_MOTION / 1000 : living.advance(now);
  const step = Math.min(frame.width, STEP_WIDTH);
  if (drawn.picture !== shown || drawn.flow !== living.flow || shift(drawn.t, t, step) >= 1) {
    living.render(frame, t, weatherLayer.fx.windDx);
    // scale=auto halved the page on a slow GPU: compose the frame at the new size.
    if (Math.round(innerWidth * devicePixelRatio * living.size) !== frame.width) compose();
    drawn.picture = shown;
    drawn.flow = living.flow;
    drawn.t = t;
    drawn.frameAt = now;
  }
  // A step takes 170 ms or more: look again as often as the motion's clock may move.
  return MAX_STEP_MS;
}

// Stars and weather over the picture (the still picture itself without WebGL), at the weather's own rate;
// milliseconds until the next frame, 0 when nothing moves.
function drawOverlay(shown, frame, now, still) {
  const drawn = state.drawn;
  const delay = weatherLayer.frameDelay(shown.stars.length > 0);
  if (drawn.overlay === shown && drawn.overlayStill === still) {
    if (delay === 0) return 0;
    if (waits(drawn.overlayAt, delay, now)) return delay - (now - drawn.overlayAt);
  }
  const used = still || shown.stars.length > 0 || SkyModel.animated(weatherLayer.fx);
  // Full size only while it shows something: a full-size canvas costs a small GPU much of its memory.
  const [w, h] = used ? [frame.width, frame.height] : [1, 1];
  if (canvas.width !== w || canvas.height !== h) {
    canvas.width = w;
    canvas.height = h;
  } else if (drawn.overlayUsed) {
    ctx.clearRect(0, 0, w, h);
  }
  if (still) ctx.drawImage(shown.canvas, 0, 0);
  if (used) {
    SkyBodies.twinkle(ctx, shown.stars, now);
    weatherLayer.draw(ctx, frame, now);
  }
  canvas.hidden = !used;
  drawn.overlay = shown;
  drawn.overlayAt = now;
  drawn.overlayUsed = used;
  drawn.overlayStill = still;
  drawn.frameAt = now;
  return delay;
}

// The sun's shine, breathing; milliseconds until its next frame, 0 without shine.
function drawShine(shown, frame, now) {
  const shine = SHINE && shown.shine;
  shineCanvas.hidden = !shine;
  if (!shine) return 0;
  const drawn = state.drawn;
  // The rays follow the drifting clouds once a second, and a new composition's rays at once.
  if (drawn.shine !== shown || now - state.raysAt >= 1000) {
    state.raysAt = now;
    const cover = weatherLayer.cover(frame, SunRays.GRID.W, SunRays.GRID.H);
    if (cover) SunRays.occlude(shine, cover);
  }
  if (drawn.shine === shown && waits(drawn.shineAt, SunRays.FRAME_MS, now)) return SunRays.FRAME_MS - (now - drawn.shineAt);
  shineCtx.clearRect(0, 0, frame.width, frame.height);
  SunRays.draw(shineCtx, shine, now);
  drawn.shine = shown;
  drawn.shineAt = now;
  drawn.frameAt = now;
  return SunRays.FRAME_MS;
}

function draw() {
  state.framePending = false;
  const { shown, frame } = state;
  if (!shown) return;
  const now = FIXED_MOTION >= 0 ? FIXED_MOTION : performance.now();
  const picture = drawPicture(shown, frame, now);
  const delays = [picture, drawOverlay(shown, frame, now, picture === 0), drawShine(shown, frame, now)];
  if (state.fade) {
    drawFade(now);
    delays.push(16);
  }
  const due = delays.filter((d) => d > 0);
  if (due.length) state.timer = setTimeout(wake, Math.min(...due));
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
