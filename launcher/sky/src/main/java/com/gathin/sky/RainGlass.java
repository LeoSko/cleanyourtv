package com.gathin.sky;

import android.annotation.TargetApi;
import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.os.Build;

/**
 * Rain in one GPU pass over the whole frame (FLEET-577), where Android has runtime shaders (13 and up) and
 * the canvas is a hardware one: the frame is recorded into a render node, and an AGSL shader draws it with
 * the rain. The technique follows Martijn Steinrucken's "Heartfelt" (Shadertoy, 2017); the code is our own.
 * <ul>
 * <li>beads: two grids of small drops that grow and dry out on their own clocks, as many as the rain is strong;</li>
 * <li>runners: big drops that slide down in columns, stop and go as the glass holds them, and leave a trail
 * of small drops; the glass in the trail is wiped clear of beads;</li>
 * <li>each drop is a lens: it shows the live scene around it upside down and soft, with a dark rim and a
 * bright spot;</li>
 * <li>falling rain: two sheets of thin streaks slanted by the wind, lit by the day.</li>
 * </ul>
 * All sizes are in u, one pixel of a 1920-wide surface, so a drop looks the same on a phone and a TV.
 * Elsewhere (the projector, a software canvas) RainLayer and GlassDrops draw the rain.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
final class RainGlass {
    /** The motion's clock wraps at this many seconds, so float precision never coarsens the drops. */
    private static final float WRAP_S = 3600;

    private static final String SHADER = ""
            + "uniform shader scene;\n"
            + "uniform float2 size;\n"
            + "uniform float t;\n"
            + "uniform float amount;\n"
            + "uniform float slant;\n"
            + "uniform float unit;\n"
            + "uniform float light;\n"
            + "\n"
            + "float hash(float2 p) {\n"
            + "  p = fract(p * float2(233.34, 851.73));\n"
            + "  p += dot(p, p + 23.45);\n"
            + "  return fract(p.x * p.y);\n"
            + "}\n"
            + "\n"
            + "// The nearest lens so far: center xy, radius z (px), coverage w.\n"
            + "float4 bead(float2 p, float cell, float2 shift, float4 best) {\n"
            + "  float2 q = p / cell + shift;\n"
            + "  float2 id = floor(q);\n"
            + "  float a = hash(id), b = hash(id + 7.3), c = hash(id + 19.1);\n"
            + "  if (hash(id + 31.7) > 0.3 + 0.7 * amount) return best;\n"
            + "  float life = fract(t / (6.0 + 9.0 * a) + b);\n"
            + "  float grow = smoothstep(0.0, 0.05, life) * smoothstep(1.0, 0.8, life);\n"
            + "  float r = cell * (0.07 + 0.15 * c * c) * grow;\n"
            + "  float2 center = (id + 0.22 + 0.56 * float2(a, b) - shift) * cell;\n"
            + "  float d = length(p - center);\n"
            + "  float w = clamp((r - d) / 1.2, 0.0, 1.0);\n"
            + "  return w > best.w ? float4(center, r, w) : best;\n"
            + "}\n"
            + "\n"
            + "// A runner in its column: the lens, and in z of trail the wiped band (1 inside), in w its droplets.\n"
            + "float4 runner(float2 p, float col, float shift, out float4 trail) {\n"
            + "  trail = float4(0.0);\n"
            + "  float rowH = col * 3.2;\n"
            + "  float cx = floor(p.x / col);\n"
            + "  float y = p.y / rowH + hash(float2(cx, shift));\n"
            + "  float ry = floor(y);\n"
            + "  float2 id = float2(cx, ry + shift);\n"
            + "  float a = hash(id), b = hash(id + 3.1), c = hash(id + 5.7);\n"
            + "  if (hash(id + 13.9) > 0.25 + 0.6 * amount) return float4(0.0);\n"
            + "  float phase = fract(t / (5.0 + 6.0 * a) + b);\n"
            + "  // Stop and go: the glass holds the drop three times on its way down.\n"
            + "  float k = 6.2831853 * 3.0;\n"
            + "  float pos = phase - 0.9 * sin(phase * k) / k;\n"
            + "  float r = col * (0.11 + 0.08 * c);\n"
            + "  float wobble = 0.06 * sin(pos * 11.0 + a * 6.0) + 0.04 * sin(pos * 23.0 + b * 4.0);\n"
            + "  float2 center = float2((cx + 0.5 + 0.3 * (a - 0.5) + wobble) * col,\n"
            + "                         ((ry + pos) - hash(float2(cx, shift))) * rowH);\n"
            + "  float fade = smoothstep(0.0, 0.06, pos) * smoothstep(1.0, 0.9, pos);\n"
            + "  float2 dp = p - center;\n"
            + "  dp.y *= dp.y < 0.0 ? 0.75 : 1.05;\n"
            + "  float d = length(dp);\n"
            + "  float w = clamp((r * fade - d) / 1.2, 0.0, 1.0);\n"
            + "  // The trail above it: the drop's path wiped clear, with small drops left behind.\n"
            + "  float above = center.y - p.y;\n"
            + "  float span = (pos * rowH) * smoothstep(0.0, 0.1, pos);\n"
            + "  if (above > 0.0 && above < span) {\n"
            + "    float age = above / max(span, 1.0);\n"
            + "    float band = smoothstep(r * 1.1, r * 0.6, abs(p.x - center.x));\n"
            + "    trail.z = band * (1.0 - age * age);\n"
            + "    float gap = col * 0.32;\n"
            + "    float sy = floor(p.y / gap);\n"
            + "    float h = hash(float2(cx, sy) + shift);\n"
            + "    if (h > 0.35) {\n"
            + "      float2 dc = float2(center.x + (h - 0.65) * r * 0.8, (sy + 0.5) * gap);\n"
            + "      float rr = r * (0.18 + 0.22 * h) * (1.0 - age);\n"
            + "      float dw = clamp((rr - length(p - dc)) / 1.0, 0.0, 1.0);\n"
            + "      if (dw > 0.0) { trail.xy = dc; trail.w = dw; trail.z = rr; }\n"
            + "    }\n"
            + "  }\n"
            + "  return float4(center, r * fade, w);\n"
            + "}\n"
            + "\n"
            + "float3 at(float2 s) {\n"
            + "  return scene.eval(clamp(s, float2(0.5), size - 0.5)).rgb;\n"
            + "}\n"
            + "\n"
            + "// What a drop shows: the scene around it, upside down, wider and soft.\n"
            + "float3 lens(float2 p, float4 drop) {\n"
            + "  float2 n = (p - drop.xy) / max(drop.z, 1.0);\n"
            + "  float2 s = drop.xy - n * drop.z * 2.6 - float2(0.0, drop.z * 1.5);\n"
            + "  float b = drop.z * 0.35;\n"
            + "  float3 c = at(s) * 0.4 + (at(s + float2(b, 0)) + at(s - float2(b, 0))\n"
            + "      + at(s + float2(0, b)) + at(s - float2(0, b))) * 0.15;\n"
            + "  float rim = smoothstep(0.55, 1.0, length(n));\n"
            + "  c *= 1.0 - 0.45 * rim;\n"
            + "  float spot = smoothstep(0.3, 0.0, length(n - float2(-0.35, -0.42)));\n"
            + "  return c + spot * (0.25 + 0.35 * light);\n"
            + "}\n"
            + "\n"
            + "float streaks(float2 p, float scale, float speed, float seed) {\n"
            + "  float2 q = float2(p.x - p.y * slant, p.y);\n"
            + "  float w = 11.0 * unit * scale;\n"
            + "  float cx = floor(q.x / w);\n"
            + "  float a = hash(float2(cx, seed)), b = hash(float2(cx, seed + 9.0));\n"
            + "  if (b > 0.25 + 0.75 * amount) return 0.0;\n"
            + "  float len = (60.0 + 90.0 * a) * unit * scale;\n"
            + "  float period = (700.0 + 500.0 * b) * unit * scale;\n"
            + "  float y = mod(q.y - t * speed * unit + a * period, period);\n"
            + "  float along = smoothstep(0.0, len * 0.4, y) * smoothstep(len, len * 0.5, y);\n"
            + "  float x = abs(q.x - (cx + 0.2 + 0.6 * a) * w);\n"
            + "  float across = smoothstep(0.9 * unit * scale, 0.0, x);\n"
            + "  return along * across;\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 p) {\n"
            + "  float3 c = at(p) * (1.0 - 0.07 * amount);\n"
            + "  float4 trail;\n"
            + "  float4 run = runner(p, 100.0 * unit, 0.0, trail);\n"
            + "  float4 trail2;\n"
            + "  float4 run2 = runner(p, 66.0 * unit, 17.0, trail2);\n"
            + "  if (run2.w > run.w) { run = run2; }\n"
            + "  if (trail2.w > trail.w) { trail.xyw = trail2.xyw; }\n"
            + "  float wiped = max(trail.z, trail2.z);\n"
            + "  float4 drop = float4(0.0);\n"
            + "  if (wiped < 0.9) {\n"
            + "    drop = bead(p, 42.0 * unit, float2(0.0), drop);\n"
            + "    drop = bead(p, 24.0 * unit, float2(0.37, 0.61), drop);\n"
            + "    drop.w *= 1.0 - wiped;\n"
            + "  }\n"
            + "  if (trail.w > drop.w) { drop = float4(trail.xy, max(trail.z, 1.0), trail.w); }\n"
            + "  if (run.w > drop.w) { drop = run; }\n"
            + "  if (drop.w > 0.0) { c = mix(c, lens(p, drop), drop.w); }\n"
            + "  float3 tint = mix(float3(0.49, 0.55, 0.63), float3(0.89, 0.91, 0.94), light);\n"
            + "  float fall = streaks(p, 1.0, 1300.0, 1.0) * 0.16 + streaks(p, 1.9, 2300.0, 2.0) * 0.12;\n"
            + "  c += tint * fall * (0.4 + 0.6 * amount);\n"
            + "  return half4(half3(c), 1.0);\n"
            + "}\n";

    private final RuntimeShader shader = new RuntimeShader(SHADER);
    private final RenderNode node = new RenderNode("rain");

    /** Whether this canvas can draw the rain here: a hardware canvas on Android 13 and up. */
    static boolean usable(Canvas canvas) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated();
    }

    /** The canvas to draw the frame into, at the surface size. */
    RecordingCanvas begin(int width, int height) {
        node.setPosition(0, 0, width, height);
        return node.beginRecording(width, height);
    }

    /**
     * The recorded frame onto {@code canvas} with the rain: {@code now} in uptime milliseconds,
     * {@code amount} 0 to 1, {@code slant} the wind's x per y, {@code u} pixels per u, {@code light} 0
     * at night to 1 by day.
     */
    void end(Canvas canvas, long now, float amount, float slant, float u, float light) {
        node.endRecording();
        shader.setFloatUniform("size", node.getWidth(), node.getHeight());
        shader.setFloatUniform("t", (now / 1000f) % WRAP_S);
        shader.setFloatUniform("amount", amount);
        shader.setFloatUniform("slant", slant);
        shader.setFloatUniform("unit", u);
        shader.setFloatUniform("light", light);
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "scene"));
        canvas.drawRenderNode(node);
    }
}
