// The GLSL of the moving picture (living.js, docs/live-sky.md, Motion).

export const VERTEX = `
attribute vec2 corner;
varying vec2 uv;
void main() {
  uv = corner;
  gl_Position = vec4(corner.x * 2.0 - 1.0, 1.0 - corner.y * 2.0, 0.0, 1.0);
}`;

// What both passes share: the masks and the flow of the picture's clouds.
const COMMON = `
precision highp float;
uniform sampler2D base, moving;
uniform vec4 cut;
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

// The sky at s with its clouds flowed, from the still colour there: two phases of the flow; a sample that
// lands on the land gives way to the still picture.
vec3 flowed(vec2 s, vec3 still) {
  float v = flow * max(0.0, horizon - s.y) / horizon;
  float o = noise(s * vec2(3.0, 2.0));
  float p0 = fract(phase + o), p1 = fract(phase + o + 0.5);
  float w0 = 1.0 - abs(1.0 - 2.0 * p0);
  // The shift falls to 0 at the side the clouds come from, so no sample leaves the picture: a clamped edge
  // column drew streaks there (FLEET-631). The edge band stretches, as on Android.
  v *= min(1.0, (v > 0.0 ? s.x : 1.0 - s.x) / max(abs(v), 1e-4));
  vec2 a = s - vec2(v * p0, 0.0), b = s - vec2(v * p1, 0.0);
  // Only clear sky moves and only clear sky is read: the soft rim of the mask holds land colour.
  float ka = w0 * clear(a), kb = (1.0 - w0) * clear(b);
  return texture2D(base, a).rgb * ka + texture2D(base, b).rgb * kb + still * (1.0 - ka - kb);
}
`;

// The flowed sky alone, at a lower resolution: the sky has depth 0, so it does not move with the camera.
export const FLOW_PASS = `${COMMON}
void main() {
  vec3 still = texture2D(base, uv).rgb;
  // Where nothing may flow the picture pass does not read this.
  if (clear(uv) > 0.0) still = flowed(uv, still);
  gl_FragColor = vec4(still, 1.0);
}`;

// The picture: the camera's parallax, the flowed sky (here, or from the flow pass when split) and the bodies.
export const PICTURE = `${COMMON}
uniform sampler2D bodies, sky, depth, reach, flown, moon;
uniform vec2 amp, offset;
// The moon's full-size sprite over the half-size bodies layer: its box in uv, width 0 when no moon shows.
uniform vec4 moonAt;
uniform bool split;

const int STEPS = 10;
const float STEP = 1.0 / float(STEPS);
// A depth jump this big between the last miss and the hit (beyond the step itself) is an object's edge, not a
// slope: the refine would pull the object's rim over the uncovered background and smear it in stripes
// (FLEET-600). 0.08: the depth map's soft rim, a band of middle depth, read as a slope at 0.15 and left fine
// dark wisps along a wing. There the ray passed beside the near object, so the pixel shows the background: the last of
// FINE smaller steps that misses, next to the edge (a whole step would leave teeth of amp * STEP of the width
// along it, a comb).
const float EDGE = 0.08;
const int FINE = 8;

// Where the picture point at depth d shows at this pixel.
vec2 source(float d) { return 0.5 + (uv - 0.5) * (1.0 - 2.0 * amp * d) + amp * offset * d; }

void main() {
  // The source point s of this pixel: march from near to far and take the first land that reaches here, so
  // near land covers far land; the step is refined between the last miss and the hit.
  vec2 s = uv;
  // Where the sky mask is read: s, and at an edge also the last whole step that missed, farther from the
  // object. The mask's soft rim beside the edge holds part land, so the uncovered sky there took less of the
  // sunset glow and showed a pale ghost of the object (FLEET-622).
  vec2 far = uv;
  bool edge = false;
  float before = 1.0 + STEP, missed = -1.0;
  // No land within this pixel's reach is nearer than top, so the steps above it all miss: start one step
  // before the first that can hit, for the refine.
  int first = int(floor((1.0 - texture2D(reach, mask(uv)).r) * float(STEPS))) - 1;
  for (int i = 0; i <= STEPS; i++) {
    if (i < first) continue;
    float d = 1.0 - float(i) * STEP;
    vec2 q = source(d);
    float over = texture2D(depth, mask(q)).r - d;
    if (over >= 0.0) {
      if (i == 0 || i == first) {
        // No miss before this hit: the steps above first were skipped, not missed.
        s = q;
      } else if (over - missed - STEP > EDGE) {
        s = source(before);
        far = s;
        edge = true;
        for (int j = 1; j <= FINE; j++) {
          float e = mix(before, d, float(j) / float(FINE));
          vec2 p = source(e);
          if (texture2D(depth, mask(p)).r >= e) break;
          s = p;
        }
      } else {
        s = source(mix(d, before, over / (over - missed)));
      }
      break;
    }
    before = d;
    missed = over;
  }
  float open = texture2D(sky, mask(s)).r;
  if (edge) open = max(open, texture2D(sky, mask(far)).r);
  vec3 color = texture2D(base, s).rgb;
  float k = open > 0.004 ? clear(s) : 0.0;
  // The flow pass drew bottom up (row 0 of a framebuffer is its bottom); the pictures are uploaded top down.
  if (k > 0.0) color = mix(color, split ? texture2D(flown, vec2(s.x, 1.0 - s.y)).rgb : flowed(s, color), k);
  vec4 lit = texture2D(bodies, uv);
  vec2 m = (uv - moonAt.xy) / max(moonAt.zw, 1e-6);
  if (moonAt.z > 0.0 && m == clamp(m, 0.0, 1.0)) {
    vec4 disc = texture2D(moon, m);
    lit = disc + lit * (1.0 - disc.a);
  }
  gl_FragColor = vec4(color * (1.0 - lit.a * open) + lit.rgb * open, 1.0);
}`;
