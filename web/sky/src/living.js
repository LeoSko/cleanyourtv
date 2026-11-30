import { layer } from './model.js';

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

const VERTEX = `
attribute vec2 corner;
varying vec2 uv;
void main() {
  uv = corner;
  gl_Position = vec4(corner.x * 2.0 - 1.0, 1.0 - corner.y * 2.0, 0.0, 1.0);
}`;

const FRAGMENT = `
precision highp float;
uniform sampler2D base, bodies, sky, depth, moving;
uniform vec4 cut;
uniform vec2 amp, offset;
uniform float horizon, phase, flow;
varying vec2 uv;

vec2 mask(vec2 p) { return mix(cut.xy, cut.zw, p); }

// How much the picture may flow at p, 0 to 1 (flowMask).
float clear(vec2 p) { return texture2D(moving, mask(p)).r; }

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

// Smooth value noise, 0 to 1.
float noise(vec2 p) {
  vec2 i = floor(p), f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + 1.0), f.x), f.y);
}

const int STEPS = 10;
const float STEP = 1.0 / float(STEPS);

// Where the picture point at depth d shows at this pixel.
vec2 source(float d) { return 0.5 + (uv - 0.5) * (1.0 - 2.0 * amp * d) + amp * offset * d; }

void main() {
  // The source point s of this pixel: march from near to far and take the first land that reaches here, so
  // near land covers far land; the step is refined between the last miss and the hit.
  vec2 s = uv;
  float before = 1.0 + STEP, missed = -1.0;
  for (int i = 0; i <= STEPS; i++) {
    float d = 1.0 - float(i) * STEP;
    vec2 q = source(d);
    float over = texture2D(depth, mask(q)).r - d;
    if (over >= 0.0) {
      s = i == 0 ? q : source(mix(d, before, over / (over - missed)));
      break;
    }
    before = d;
    missed = over;
  }
  float open = texture2D(sky, mask(s)).r;
  vec3 color = texture2D(base, s).rgb;
  if (open > 0.004) {
    // Two phases of the flow; a sample that lands on the land gives way to the still picture.
    float v = flow * max(0.0, horizon - s.y) / horizon;
    float o = noise(s * vec2(3.0, 2.0));
    float p0 = fract(phase + o), p1 = fract(phase + o + 0.5);
    float w0 = 1.0 - abs(1.0 - 2.0 * p0);
    vec2 a = s - vec2(v * p0, 0.0), b = s - vec2(v * p1, 0.0);
    // Only clear sky moves and only clear sky is read: the soft rim of the mask holds land colour.
    float ka = w0 * clear(a), kb = (1.0 - w0) * clear(b);
    vec3 moved = texture2D(base, a).rgb * ka + texture2D(base, b).rgb * kb + color * (1.0 - ka - kb);
    color = mix(color, moved, clear(s));
  }
  vec4 lit = texture2D(bodies, uv);
  gl_FragColor = vec4(color * (1.0 - lit.a * open) + lit.rgb * open, 1.0);
}`;

const smooth = (a, b, x) => {
  const t = Math.max(0, Math.min(1, (x - a) / (b - a)));
  return t * t * (3 - 2 * t);
};

// The least (or most) value of a w x h map within r pixels, as two passes, one per axis.
function spread(map, w, h, r, pick) {
  const pass = (from, step, count, lines, lineStep) => {
    const out = new Float32Array(from.length);
    for (let line = 0; line < lines; line++) {
      const start = line * lineStep;
      for (let i = 0; i < count; i++) {
        let v = from[start + i * step];
        for (let k = Math.max(0, i - r); k <= Math.min(count - 1, i + r); k++) v = pick(v, from[start + k * step]);
        out[start + i * step] = v;
      }
    }
    return out;
  };
  return pass(pass(map, 1, w, h, w), w, h, w, 1);
}

// Where the picture may flow, at the size of the sky mask: open sky 3 pixels away from land, and not near
// anything darker than its surroundings. sky.png counts fog and haze as sky, also with trees in it
// (FLEET-507); trees, branches and rock are dark in every colour, the blue sky beside a cloud is not.
export function flowMask(sky, day) {
  const w = sky.naturalWidth, h = sky.naturalHeight;
  const read = (image, filter) => {
    const { ctx } = layer(w, h);
    ctx.filter = filter;
    ctx.drawImage(image, 0, 0, w, h);
    return ctx.getImageData(0, 0, w, h);
  };
  const open = new Float32Array(w * h);
  const skyPx = read(sky, 'none').data;
  for (let i = 0; i < open.length; i++) open[i] = skyPx[i * 4] / 255;
  // The brightest channel, and the same blurred.
  const value = layer(w, h);
  const dayPx = read(day, 'none');
  const v = new Float32Array(w * h);
  for (let i = 0; i < v.length; i++) {
    const m = Math.max(dayPx.data[i * 4], dayPx.data[i * 4 + 1], dayPx.data[i * 4 + 2]);
    v[i] = m;
    dayPx.data.set([m, m, m, 255], i * 4);
  }
  value.ctx.putImageData(dayPx, 0, 0);
  const blurred = read(value.canvas, 'blur(3px)').data;
  const dark = new Float32Array(w * h);
  for (let i = 0; i < dark.length; i++) dark[i] = Math.max(0, blurred[i * 4] - v[i]);
  const eroded = spread(open, w, h, 3, Math.min);
  const detail = spread(dark, w, h, 2, Math.max);
  const out = new ImageData(w, h);
  for (let i = 0; i < open.length; i++) {
    const f = Math.round(255 * smooth(0.92, 1, eroded[i]) * (1 - smooth(10, 25, detail[i])));
    out.data.set([f, f, f, 255], i * 4);
  }
  return out;
}

function compile(gl, type, source) {
  const shader = gl.createShader(type);
  gl.shaderSource(shader, source);
  gl.compileShader(shader);
  if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(shader));
  return shader;
}

export class Living {
  // Null when the browser has no WebGL: the page then shows the still picture.
  static create() {
    const canvas = document.createElement('canvas');
    const gl = canvas.getContext('webgl', { alpha: false, antialias: false, premultipliedAlpha: true });
    if (!gl) return null;
    try {
      return new Living(canvas, gl);
    } catch (e) {
      console.warn('living', e);
      return null;
    }
  }

  constructor(canvas, gl) {
    this.canvas = canvas;
    this.gl = gl;
    const program = gl.createProgram();
    gl.attachShader(program, compile(gl, gl.VERTEX_SHADER, VERTEX));
    gl.attachShader(program, compile(gl, gl.FRAGMENT_SHADER, FRAGMENT));
    gl.linkProgram(program);
    if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(program));
    gl.useProgram(program);
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([0, 0, 1, 0, 0, 1, 1, 1]), gl.STATIC_DRAW);
    const corner = gl.getAttribLocation(program, 'corner');
    gl.enableVertexAttribArray(corner);
    gl.vertexAttribPointer(corner, 2, gl.FLOAT, false, 0, 0);
    this.at = {};
    for (const name of ['cut', 'amp', 'offset', 'horizon', 'phase', 'flow']) {
      this.at[name] = gl.getUniformLocation(program, name);
    }
    this.textures = {};
    ['base', 'bodies', 'sky', 'depth', 'moving'].forEach((name, unit) => {
      gl.uniform1i(gl.getUniformLocation(program, name), unit);
      gl.activeTexture(gl.TEXTURE0 + unit);
      const texture = gl.createTexture();
      gl.bindTexture(gl.TEXTURE_2D, texture);
      // Pictures of any size: no mipmaps, clamped edges (WebGL 1 shows a non-power-of-two texture black otherwise).
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
      this.textures[name] = { unit, texture };
    });
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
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
  }

  // The minute's picture without the bodies, and the bodies (glow, sun, moon, planets) on their own layer.
  set(frame, base, bodies) {
    this.masks(frame);
    if (this.canvas.width !== frame.width || this.canvas.height !== frame.height) {
      this.canvas.width = frame.width;
      this.canvas.height = frame.height;
    }
    this.upload('base', base);
    this.upload('bodies', bodies);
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
    const gl = this.gl, [mx, my] = path(t);
    const cut = frame.cut;
    gl.viewport(0, 0, this.canvas.width, this.canvas.height);
    gl.uniform4f(this.at.cut, cut[0], cut[1], cut[2], cut[3]);
    gl.uniform2f(this.at.amp, PATH.ax, PATH.ay * frame.width / frame.height);
    gl.uniform2f(this.at.offset, mx, my);
    gl.uniform1f(this.at.horizon, Math.max(0.05, frame.projection.horizonY / frame.height));
    gl.uniform1f(this.at.phase, (t / FLOW.period) % 1);
    // The shift over one period, in uv units: speed x period, toward the wind.
    gl.uniform1f(this.at.flow, (windDx < 0 ? -1 : 1) * FLOW.speed * FLOW.period);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    return this.canvas;
  }
}
