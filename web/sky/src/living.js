import { layer } from './model.js';
import { VERTEX, FLOW_PASS, PICTURE } from './shaders.js';

// The motion of the picture (docs/live-sky.md, Motion): a slow camera drift with depth parallax and the photo's
// clouds flowing with the wind, drawn by WebGL from the minute's picture. The sky has depth 0, so the bodies stay
// at their real positions; they are cut by the moved sky mask, so they stay behind the hills.

// The camera path: periods in seconds and the amplitude in uv units (y is scaled by W / H at draw time).
export const PATH = { tx: 47, ty: 71, phase: 1.3, ax: 0.008, ay: 0.004 };
// The picture's clouds: speed at the top of the sky in widths per second, and the flow period in seconds.
export const FLOW = { speed: 0.0015, period: 10 };
// The most the motion's clock moves in one frame, in milliseconds: a late frame on a busy GPU slows the motion,
// it never jumps it.
export const MAX_STEP_MS = 100;
// The darkness that keeps the picture still, as a share of the light round it: smoothstep from low to high, then
// the most within 2 pixels, blurred 1 pixel and scaled by spread (a tree's halo stays still too).
export const DARK = { low: 0.15, high: 0.3, spread: 2 };

// The camera offset m(t) at seconds t.
export function path(t) {
  return [Math.sin(2 * Math.PI * t / PATH.tx), Math.sin(2 * Math.PI * t / PATH.ty + PATH.phase)];
}

// How far, in pixels of a picture width wide, the picture moves between the motion's clock t0 and t1 (seconds):
// the camera's shift of the nearest land, or the flow's shift at the top of the sky.
export function shift(t0, t1, width) {
  const [x0, y0] = path(t0), [x1, y1] = path(t1);
  const camera = Math.max(PATH.ax * Math.abs(x1 - x0), PATH.ay * Math.abs(y1 - y0));
  return width * Math.max(camera, FLOW.speed * Math.abs(t1 - t0));
}

const smooth = (a, b, x) => {
  const t = Math.max(0, Math.min(1, (x - a) / (b - a)));
  return t * t * (3 - 2 * t);
};

// The least or most (pick Math.min or Math.max) or the mean (pick null) value of a w x h map within rx pixels
// across and ry down, edges repeated, as two passes, one per axis.
function spread(map, w, h, rx, ry, pick) {
  const pass = (from, step, count, lines, lineStep, r) => {
    const out = new Float32Array(from.length);
    for (let line = 0; line < lines; line++) {
      const start = line * lineStep;
      for (let i = 0; i < count; i++) {
        let v = pick ? from[start + i * step] : 0;
        for (let k = i - r; k <= i + r; k++) {
          const x = from[start + Math.max(0, Math.min(count - 1, k)) * step];
          v = pick ? pick(v, x) : v + x;
        }
        out[start + i * step] = pick ? v : v / (2 * r + 1);
      }
    }
    return out;
  };
  return pass(pass(map, 1, w, h, w, rx), w, h, w, 1, ry);
}

// About a Gaussian of r pixels: three box means of radius r.
const blur = (map, w, h, r) => spread(spread(spread(map, w, h, r, r, null), w, h, r, r, null), w, h, r, r, null);

// Where the picture may flow, at the size of the sky mask: open sky 3 pixels away from land, with a soft edge,
// and not near anything much darker than its surroundings. sky.png counts fog and haze as sky, also with trees in
// it (FLEET-507): a tree or a branch is a fifth or more darker than the blur round it in max(R, G, B), the shaded
// edge of a cloud about a tenth. Box spreads of a darkness in levels held still squares along every cloud's edge
// while the rest of the cloud flowed (FLEET-631): the darkness is now a share of the light round it, with soft edges.
export function flowMask(sky, day) {
  const w = sky.naturalWidth, h = sky.naturalHeight;
  const read = (image) => {
    const { ctx } = layer(w, h);
    ctx.drawImage(image, 0, 0, w, h);
    return ctx.getImageData(0, 0, w, h).data;
  };
  const skyPx = read(sky), dayPx = read(day);
  const open = new Float32Array(w * h), v = new Float32Array(w * h);
  for (let i = 0; i < v.length; i++) {
    open[i] = skyPx[i * 4] / 255;
    v[i] = Math.max(dayPx[i * 4], dayPx[i * 4 + 1], dayPx[i * 4 + 2]);
  }
  const around = blur(v, w, h, 2);
  const dark = new Float32Array(w * h);
  for (let i = 0; i < dark.length; i++) {
    dark[i] = smooth(DARK.low, DARK.high, Math.max(0, around[i] - v[i]) / Math.max(around[i], 1));
  }
  const eroded = blur(spread(open, w, h, 3, 3, Math.min), w, h, 1);
  const detail = blur(spread(dark, w, h, 2, 2, Math.max), w, h, 1);
  const out = new ImageData(w, h);
  for (let i = 0; i < open.length; i++) {
    const f = Math.round(255 * smooth(0.92, 1, eroded[i]) * (1 - Math.min(1, DARK.spread * detail[i])));
    out.data.set([f, f, f, 255], i * 4);
  }
  return out;
}

// The cells of the reach grid, in depth-mask pixels on a side.
const CELL = 4;

// The nearest depth (0 to 255) that a march at each cell can meet, on a grid of CELL x CELL cells over the
// depth mask: the most within the largest shift of a march, rx and ry mask pixels, and a cell more for the
// texture's filtering.
function reachOf(depth, rx, ry) {
  const w = depth.width, h = depth.height, gw = Math.ceil(w / CELL), gh = Math.ceil(h / CELL);
  const px = depth.getContext('2d').getImageData(0, 0, w, h).data;
  const grid = new Float32Array(gw * gh);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const i = Math.floor(y / CELL) * gw + Math.floor(x / CELL);
      grid[i] = Math.max(grid[i], px[(y * w + x) * 4]);
    }
  }
  const near = spread(grid, gw, gh, Math.ceil(rx / CELL) + 1, Math.ceil(ry / CELL) + 1, Math.max);
  const out = new ImageData(gw, gh);
  for (let i = 0; i < near.length; i++) out.data.set([near[i], near[i], near[i], 255], i * 4);
  return out;
}

function compile(gl, type, source) {
  const shader = gl.createShader(type);
  gl.shaderSource(shader, source);
  gl.compileShader(shader);
  if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(shader));
  return shader;
}

// The full-screen quad of the vertex shader, its corners at attribute 0.
export function quad(gl) {
  gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([0, 0, 1, 0, 0, 1, 1, 1]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0);
  gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
}

// A texture bound on its unit. Pictures of any size: no mipmaps, clamped edges (WebGL 1 shows a
// non-power-of-two texture black otherwise).
export function texture(gl, unit, filter) {
  gl.activeTexture(gl.TEXTURE0 + unit);
  const t = gl.createTexture();
  gl.bindTexture(gl.TEXTURE_2D, t);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, filter);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, filter);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
  return t;
}

// The uniforms both programs set.
const SHARED = ['cut', 'horizon', 'phase', 'flow'];

// A program of the fragment shader, its uniforms and its samplers on their texture units.
export function link(gl, fragment, uniforms, units) {
  const program = gl.createProgram();
  gl.attachShader(program, compile(gl, gl.VERTEX_SHADER, VERTEX));
  gl.attachShader(program, compile(gl, gl.FRAGMENT_SHADER, fragment));
  gl.bindAttribLocation(program, 0, 'corner');
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(program));
  gl.useProgram(program);
  const at = {};
  for (const name of uniforms) at[name] = gl.getUniformLocation(program, name);
  for (const [name, unit] of Object.entries(units)) gl.uniform1i(gl.getUniformLocation(program, name), unit);
  return { program, at };
}

// scale=auto on a slow GPU, after warm frames: a frame (the median of samples, each waited for) over flowMs
// draws the flow at half resolution, and one still over pictureMs then draws the whole page at half size,
// stretched by CSS: the overlay, shine and fade canvases too, each a full-screen surface (FLEET-570).
const AUTO = { half: 0.5, flowMs: 30, pictureMs: 60, warm: 30, samples: 5 };

export class Living {
  // Null when the browser has no WebGL: the page then shows the still picture. scale: the flow pass's share of
  // the full resolution, 1 for none; 'auto' picks it, and the page's size, from the measured frame time.
  // size: the page's share of the screen's resolution.
  static create(scale, size) {
    const canvas = document.createElement('canvas');
    const gl = canvas.getContext('webgl', { alpha: false, antialias: false, premultipliedAlpha: true });
    if (!gl) return null;
    try {
      return new Living(canvas, gl, scale, size);
    } catch (e) {
      console.warn('living', e);
      return null;
    }
  }

  constructor(canvas, gl, scale, size) {
    this.canvas = canvas;
    this.gl = gl;
    quad(gl);
    this.textures = {};
    // moon is the eighth texture unit, the most WebGL 1 promises.
    ['base', 'bodies', 'sky', 'depth', 'moving', 'reach', 'flown', 'moon'].forEach((name, unit) => {
      // The reach grid is a bound: blending two cells could lower it.
      this.textures[name] = { unit, texture: texture(gl, unit, name === 'reach' ? gl.NEAREST : gl.LINEAR) };
    });
    // A texture the picture never samples still needs a size.
    this.upload('flown', new ImageData(1, 1));
    this.upload('moon', new ImageData(1, 1));
    const units = (names) => Object.fromEntries(names.map((name) => [name, this.textures[name].unit]));
    this.flowPass = link(gl, FLOW_PASS, SHARED, units(['base', 'moving']));
    this.picture = link(gl, PICTURE, [...SHARED, 'amp', 'offset', 'split', 'moonAt'],
      units(['base', 'moving', 'bodies', 'sky', 'depth', 'reach', 'flown', 'moon']));
    // The flow pass draws into the flown texture.
    this.target = gl.createFramebuffer();
    gl.bindFramebuffer(gl.FRAMEBUFFER, this.target);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, this.textures.flown.texture, 0);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
    this.auto = scale === 'auto';
    this.scale = this.auto ? 1 : Math.max(0.25, Math.min(1, Number(scale) || 1));
    // The page's share of the screen's resolution: the frame is composed at this size.
    this.size = Math.max(0.25, Math.min(1, size));
    this.flownSize = '';
    // The moon sprite's box in uv: x, y, width, height; width 0 when no moon shows.
    this.moonAt = [0, 0, 0, 0];
    this.frames = 0;
    this.costs = [];
    this.pack = null;
    this.flow = null;
    this.ready = false;
    this.clock = 0;
    this.last = 0;
  }

  upload(name, source) {
    const gl = this.gl, t = this.textures[name];
    gl.activeTexture(gl.TEXTURE0 + t.unit);
    gl.bindTexture(gl.TEXTURE_2D, t.texture);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, source);
  }

  // The masks of a frame's pack, once per pack. The depth is grown by a pixel (the nearer value wins), so the
  // rim of near land moves with it and does not stay behind as a ghost on the far land.
  masks(frame) {
    if (this.pack === frame.pack) return;
    this.pack = frame.pack;
    const { sky, depth } = frame.pack;
    this.upload('sky', sky);
    // Nothing flows until the flow mask of the pack is made from its day picture.
    this.upload('moving', new ImageData(1, 1));
    const pack = frame.pack;
    pack.picture('day').then((day) => {
      if (this.pack !== pack) return;
      // The flow mask in use: a new one is a reason to draw again.
      this.flow = flowMask(sky, day);
      this.upload('moving', this.flow);
    }).catch((e) => console.warn('flow mask', e));
    const grown = document.createElement('canvas');
    grown.width = depth.naturalWidth;
    grown.height = depth.naturalHeight;
    const g = grown.getContext('2d');
    g.drawImage(depth, 0, 0);
    g.globalCompositeOperation = 'lighten';
    for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) g.drawImage(depth, dx, dy);
    this.upload('depth', grown);
    this.grown = grown;
    this.reachFor = null;
  }

  // The reach grid of a frame: how far a march can shift, in depth-mask pixels, follows from the camera's
  // amplitude, the frame's shape and the part of the pack it shows. |source(d) - uv| <= 2 amp d.
  reach(frame) {
    if (this.reachFor === frame) return;
    this.reachFor = frame;
    const [x0, y0, x1, y1] = frame.cut, { width, height } = this.grown;
    const rx = 2 * PATH.ax * Math.abs(x1 - x0) * width;
    const ry = 2 * PATH.ay * frame.width / frame.height * Math.abs(y1 - y0) * height;
    this.upload('reach', reachOf(this.grown, rx, ry));
  }

  // The minute's picture without the bodies, the bodies (glow, sun, moon halo, planets) on their own layer, and
  // the moon's full-size sprite {canvas, x, y} or null (SkyBodies.draw).
  set(frame, base, bodies, moon) {
    this.masks(frame);
    this.reach(frame);
    this.upload('base', base);
    this.upload('bodies', bodies);
    this.moonAt = [0, 0, 0, 0];
    if (moon) {
      this.upload('moon', moon.canvas);
      const { width, height } = moon.canvas;
      this.moonAt = [moon.x / frame.width, moon.y / frame.height, width / frame.width, height / frame.height];
    }
    this.ready = true;
  }

  // The motion's clock in seconds at now (milliseconds).
  advance(now) {
    if (this.last) this.clock += Math.max(0, Math.min(MAX_STEP_MS, now - this.last));
    this.last = now;
    return this.clock / 1000;
  }

  // Draws the frame at the motion's clock t (seconds) into this.canvas; windDx gives the flow's direction.
  render(frame, t, windDx) {
    const gl = this.gl, start = performance.now(), [mx, my] = path(t);
    const shared = (at) => {
      const cut = frame.cut;
      gl.uniform4f(at.cut, cut[0], cut[1], cut[2], cut[3]);
      gl.uniform1f(at.horizon, Math.max(0.05, frame.projection.horizonY / frame.height));
      gl.uniform1f(at.phase, (t / FLOW.period) % 1);
      // The shift over one period, in uv units: speed x period, toward the wind.
      gl.uniform1f(at.flow, (windDx < 0 ? -1 : 1) * FLOW.speed * FLOW.period);
    };
    const split = this.scale < 1;
    if (split) {
      const w = Math.max(1, Math.round(frame.width * this.scale)), h = Math.max(1, Math.round(frame.height * this.scale));
      if (this.flownSize !== `${w}x${h}`) {
        this.flownSize = `${w}x${h}`;
        this.upload('flown', new ImageData(w, h));
      }
      gl.bindFramebuffer(gl.FRAMEBUFFER, this.target);
      gl.viewport(0, 0, w, h);
      gl.useProgram(this.flowPass.program);
      shared(this.flowPass.at);
      gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
      gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    }
    const w = frame.width, h = frame.height;
    if (this.canvas.width !== w || this.canvas.height !== h) {
      this.canvas.width = w;
      this.canvas.height = h;
    }
    const at = this.picture.at;
    gl.viewport(0, 0, w, h);
    gl.useProgram(this.picture.program);
    shared(at);
    gl.uniform2f(at.amp, PATH.ax, PATH.ay * frame.width / frame.height);
    gl.uniform2f(at.offset, mx, my);
    gl.uniform1i(at.split, split ? 1 : 0);
    gl.uniform4fv(at.moonAt, this.moonAt);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    this.measure(start);
    return this.canvas;
  }

  // The cost of a frame after the warm-up: each sampled frame is waited for. Under scale=auto a slow GPU gets
  // the half-resolution flow and is measured again, a still slow one the half-size picture: all within seconds
  // of the start, so the picture never changes later.
  measure(start) {
    this.frames++;
    if (this.frames <= AUTO.warm || this.costs.length >= AUTO.samples) return;
    this.gl.readPixels(0, 0, 1, 1, this.gl.RGBA, this.gl.UNSIGNED_BYTE, new Uint8Array(4));
    this.costs.push(performance.now() - start);
    if (!this.auto || this.costs.length < AUTO.samples) return;
    const ms = [...this.costs].sort((a, b) => a - b)[AUTO.samples >> 1];
    if (this.scale === 1 && ms > AUTO.flowMs) {
      this.scale = AUTO.half;
      this.frames = 0;
      this.costs = [];
    } else if (this.size === 1 && ms > AUTO.pictureMs) {
      this.size = AUTO.half;
    }
  }
}
