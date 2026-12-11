// Rain on the glass in one GPU pass (FLEET-577's phone rain, RainGlass.java, for the PCs): beads that grow and
// dry, runners that slide down in jerks and wipe a trail with small drops, each drop a lens of the scene, and two
// sheets of thin streaks. The technique follows Martijn Steinrucken's "Heartfelt" (Shadertoy, 2017); the code is
// our own. A canvas over the overlay draws only the rain: the moving picture under it shows through.
// All sizes are in u, one pixel of a 1920-wide surface. Without WebGL, rain.js and glass.js draw the rain.
import { link } from './living.js';

// The motion's clock wraps at this many seconds, so float precision never coarsens the drops.
const WRAP_S = 3600;

const RAIN = `
precision highp float;
varying vec2 uv;
uniform sampler2D scene;
uniform vec2 size;
uniform float t;
uniform float amount;
uniform float slant;
uniform float unit;
uniform float light;

float hash(vec2 p) {
  p = fract(p * vec2(233.34, 851.73));
  p += dot(p, p + 23.45);
  return fract(p.x * p.y);
}

// The nearest lens so far: center xy, radius z (px), coverage w.
vec4 bead(vec2 p, float cell, vec2 shift, vec4 best) {
  vec2 q = p / cell + shift;
  vec2 id = floor(q);
  float a = hash(id), b = hash(id + 7.3), c = hash(id + 19.1);
  if (hash(id + 31.7) > 0.3 + 0.7 * amount) return best;
  float life = fract(t / (6.0 + 9.0 * a) + b);
  float grow = smoothstep(0.0, 0.05, life) * smoothstep(1.0, 0.8, life);
  float r = cell * (0.07 + 0.15 * c * c) * grow;
  vec2 center = (id + 0.22 + 0.56 * vec2(a, b) - shift) * cell;
  float w = clamp((r - length(p - center)) / 1.2, 0.0, 1.0);
  return w > best.w ? vec4(center, r, w) : best;
}

// A runner in its column: the lens, and in z of trail the wiped band (1 inside), in w its droplets.
vec4 runner(vec2 p, float col, float shift, out vec4 trail) {
  trail = vec4(0.0);
  float rowH = col * 3.2;
  float cx = floor(p.x / col);
  float y = p.y / rowH + hash(vec2(cx, shift));
  float ry = floor(y);
  vec2 id = vec2(cx, ry + shift);
  float a = hash(id), b = hash(id + 3.1), c = hash(id + 5.7);
  if (hash(id + 13.9) > 0.25 + 0.6 * amount) return vec4(0.0);
  float phase = fract(t / (5.0 + 6.0 * a) + b);
  // Stop and go: the glass holds the drop three times on its way down.
  float k = 6.2831853 * 3.0;
  float pos = phase - 0.9 * sin(phase * k) / k;
  float r = col * (0.11 + 0.08 * c);
  float wobble = 0.06 * sin(pos * 11.0 + a * 6.0) + 0.04 * sin(pos * 23.0 + b * 4.0);
  vec2 center = vec2((cx + 0.5 + 0.3 * (a - 0.5) + wobble) * col, ((ry + pos) - hash(vec2(cx, shift))) * rowH);
  float fade = smoothstep(0.0, 0.06, pos) * smoothstep(1.0, 0.9, pos);
  vec2 dp = p - center;
  dp.y *= dp.y < 0.0 ? 0.75 : 1.05;
  float w = clamp((r * fade - length(dp)) / 1.2, 0.0, 1.0);
  // The trail above it: the drop's path wiped clear, with small drops left behind.
  float above = center.y - p.y;
  float span = (pos * rowH) * smoothstep(0.0, 0.1, pos);
  if (above > 0.0 && above < span) {
    float age = above / max(span, 1.0);
    trail.z = smoothstep(r * 1.1, r * 0.6, abs(p.x - center.x)) * (1.0 - age * age);
    float gap = col * 0.32;
    float sy = floor(p.y / gap);
    float h = hash(vec2(cx, sy) + shift);
    if (h > 0.35) {
      vec2 dc = vec2(center.x + (h - 0.65) * r * 0.8, (sy + 0.5) * gap);
      float rr = r * (0.18 + 0.22 * h) * (1.0 - age);
      float dw = clamp(rr - length(p - dc), 0.0, 1.0);
      if (dw > 0.0) { trail.xy = dc; trail.w = dw; trail.z = rr; }
    }
  }
  return vec4(center, r * fade, w);
}

vec3 at(vec2 s) {
  return texture2D(scene, clamp(s, vec2(0.5), size - 0.5) / size).rgb;
}

// What a drop shows: the scene around it, upside down, wider and soft.
vec3 lens(vec2 p, vec4 drop) {
  vec2 n = (p - drop.xy) / max(drop.z, 1.0);
  vec2 s = drop.xy - n * drop.z * 2.6 - vec2(0.0, drop.z * 1.5);
  float b = drop.z * 0.35;
  vec3 c = at(s) * 0.4 + (at(s + vec2(b, 0.0)) + at(s - vec2(b, 0.0))
      + at(s + vec2(0.0, b)) + at(s - vec2(0.0, b))) * 0.15;
  c *= 1.0 - 0.45 * smoothstep(0.55, 1.0, length(n));
  float spot = smoothstep(0.3, 0.0, length(n - vec2(-0.35, -0.42)));
  return c + spot * (0.25 + 0.35 * light);
}

float streaks(vec2 p, float scale, float speed, float seed) {
  vec2 q = vec2(p.x - p.y * slant, p.y);
  float w = 11.0 * unit * scale;
  float cx = floor(q.x / w);
  float a = hash(vec2(cx, seed)), b = hash(vec2(cx, seed + 9.0));
  if (b > 0.25 + 0.75 * amount) return 0.0;
  float len = (60.0 + 90.0 * a) * unit * scale;
  float period = (700.0 + 500.0 * b) * unit * scale;
  float y = mod(q.y - t * speed * unit + a * period, period);
  float along = smoothstep(0.0, len * 0.4, y) * smoothstep(len, len * 0.5, y);
  return along * smoothstep(0.9 * unit * scale, 0.0, abs(q.x - (cx + 0.2 + 0.6 * a) * w));
}

// Premultiplied: the drops cover the layers below, the glass dims them a little, the streaks add light.
void main() {
  vec2 p = uv * size;
  vec4 trail;
  vec4 run = runner(p, 100.0 * unit, 0.0, trail);
  vec4 trail2;
  vec4 run2 = runner(p, 66.0 * unit, 17.0, trail2);
  if (run2.w > run.w) run = run2;
  if (trail2.w > trail.w) trail.xyw = trail2.xyw;
  float wiped = max(trail.z, trail2.z);
  vec4 drop = vec4(0.0);
  if (wiped < 0.9) {
    drop = bead(p, 42.0 * unit, vec2(0.0), drop);
    drop = bead(p, 24.0 * unit, vec2(0.37, 0.61), drop);
    drop.w *= 1.0 - wiped;
  }
  if (trail.w > drop.w) drop = vec4(trail.xy, max(trail.z, 1.0), trail.w);
  if (run.w > drop.w) drop = run;
  vec3 c = drop.w > 0.0 ? lens(p, drop) * drop.w : vec3(0.0);
  vec3 tint = mix(vec3(0.49, 0.55, 0.63), vec3(0.89, 0.91, 0.94), light);
  float fall = streaks(p, 1.0, 1300.0, 1.0) * 0.16 + streaks(p, 1.9, 2300.0, 2.0) * 0.12;
  c += tint * fall * (0.4 + 0.6 * amount);
  gl_FragColor = vec4(c, drop.w + (1.0 - drop.w) * 0.07 * amount);
}`;

export class RainGlass {
  // Null without WebGL.
  static create() {
    const canvas = document.createElement('canvas');
    const gl = canvas.getContext('webgl', { antialias: false, premultipliedAlpha: true });
    if (!gl) return null;
    try {
      return new RainGlass(canvas, gl);
    } catch (e) {
      console.warn('rain glass', e);
      return null;
    }
  }

  constructor(canvas, gl) {
    this.canvas = canvas;
    this.gl = gl;
    canvas.hidden = true;
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([0, 0, 1, 0, 0, 1, 1, 1]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0);
    gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
    gl.activeTexture(gl.TEXTURE0);
    gl.bindTexture(gl.TEXTURE_2D, gl.createTexture());
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    this.rain = link(gl, RAIN, ['size', 't', 'amount', 'slant', 'unit', 'light'], { scene: 0 });
    this.picture = null;
  }

  // The scene the drops show: the minute's composed picture.
  set(picture) {
    if (picture === this.picture) return;
    this.picture = picture;
    const gl = this.gl;
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, picture);
  }

  // One frame at now (ms) over a frame of width x height: amount 0 to 1, slant the wind's x per y, u pixels per
  // u, light 0 at night to 1 by day.
  draw(width, height, now, amount, slant, u, light) {
    const { gl, canvas, rain: { at } } = this;
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
    }
    canvas.hidden = false;
    gl.viewport(0, 0, width, height);
    gl.uniform2f(at.size, width, height);
    gl.uniform1f(at.t, (now / 1000) % WRAP_S);
    gl.uniform1f(at.amount, amount);
    gl.uniform1f(at.slant, slant);
    gl.uniform1f(at.unit, u);
    gl.uniform1f(at.light, light);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
  }

  // No rain: no full-size surface either, it costs a small GPU much of its memory.
  hide() {
    if (this.canvas.hidden) return;
    this.canvas.hidden = true;
    this.canvas.width = this.canvas.height = 1;
  }
}
