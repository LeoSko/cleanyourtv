// The motion of the picture (docs/live-sky.md, Motion): a slow camera drift with depth parallax and the photo's
// clouds flowing with the wind, drawn by WebGL from the minute's picture. The sky has depth 0, so the bodies stay
// at their real positions; they are cut by the moved sky mask, so they stay behind the hills.

// The camera path: periods in seconds and the amplitude in uv units (y is scaled by W / H at draw time).
export const PATH = { tx: 47, ty: 71, phase: 1.3, ax: 0.008, ay: 0.004 };
// The picture's clouds: speed at the top of the sky in widths per second, and the flow period in seconds.
export const FLOW = { speed: 0.0015, period: 10 };

// The camera offset m(t) at seconds t.
export function path(t) {
  return [Math.sin(2 * Math.PI * t / PATH.tx), Math.sin(2 * Math.PI * t / PATH.ty + PATH.phase)];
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
uniform sampler2D base, bodies, sky, depth;
uniform vec4 cut;
uniform vec2 amp, offset, texel;
uniform float horizon, phase, flow;
varying vec2 uv;

vec2 mask(vec2 p) { return mix(cut.xy, cut.zw, p); }

// Open sky far from any land: the mask's least value around p. The soft rim of sky.png covers branches and
// tree crowns, and they must not flow with the clouds.
float clear(vec2 p) {
  vec2 m = mask(p);
  float open = min(texture2D(sky, m).r, min(
    min(texture2D(sky, m + vec2(texel.x, 0.0)).r, texture2D(sky, m - vec2(texel.x, 0.0)).r),
    min(texture2D(sky, m + vec2(0.0, texel.y)).r, texture2D(sky, m - vec2(0.0, texel.y)).r)));
  return smoothstep(0.92, 1.0, open);
}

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
    for (const name of ['cut', 'amp', 'offset', 'texel', 'horizon', 'phase', 'flow']) {
      this.at[name] = gl.getUniformLocation(program, name);
    }
    this.textures = {};
    ['base', 'bodies', 'sky', 'depth'].forEach((name, unit) => {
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
    this.ready = false;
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
    // The erosion of the sky reads 3 mask pixels around a point.
    this.texel = [3 / sky.naturalWidth, 3 / sky.naturalHeight];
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

  // Draws the frame at now (milliseconds) into this.canvas; windDx gives the flow's direction.
  render(frame, now, windDx) {
    const gl = this.gl, t = now / 1000, [mx, my] = path(t);
    const cut = frame.cut;
    gl.viewport(0, 0, this.canvas.width, this.canvas.height);
    gl.uniform4f(this.at.cut, cut[0], cut[1], cut[2], cut[3]);
    gl.uniform2f(this.at.amp, PATH.ax, PATH.ay * frame.width / frame.height);
    gl.uniform2f(this.at.offset, mx, my);
    gl.uniform2f(this.at.texel, this.texel[0], this.texel[1]);
    gl.uniform1f(this.at.horizon, Math.max(0.05, frame.projection.horizonY / frame.height));
    gl.uniform1f(this.at.phase, (t / FLOW.period) % 1);
    // The shift over one period, in uv units: speed x period, toward the wind.
    gl.uniform1f(this.at.flow, (windDx < 0 ? -1 : 1) * FLOW.speed * FLOW.period);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    return this.canvas;
  }
}
