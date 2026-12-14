# Live sky wallpaper

The Home wallpaper follows the real sky and the weather. The home PC turns each picture of the day into
a set of aligned time-of-day variants plus masks (a "sky pack"). The launcher blends the variants by the
real sun altitude, draws the sun, the moon, the planets and the stars at their real positions, and
animates the live weather over it.

## Sky pack

One pack per picture, named by the picture id (`DailyWallpaper.id(urlbase)`, for example `BrownSloth`).
The home PC publishes it to contabo, and tg-intel serves it to the launcher token:

- `GET /api/tv/device/sky/index.json?token=` lists the ready packs: `{"packs": {"BrownSloth": 3, ...}}`.
  The number is the pack revision; a higher one replaces the copy on the projector.
- `GET /api/tv/device/sky/<id>/<file>?token=` returns one file of a pack.

Files in a pack:

| File | Size | Content |
| --- | --- | --- |
| `scene.json` | | `{"id", "rev", "horizon": 0.0-1.0}`: the horizon as a fraction of the height from the top |
| `day.jpg` | 1920x1080 | The original picture, center-cropped to 16:9 |
| `dawn.jpg` | 1920x1080 | Sun just above the horizon, warm light from the left (east) |
| `dusk.jpg` | 1920x1080 | Sun just above the horizon, warm light from the right (west) |
| `blue.jpg` | 1920x1080 | Blue hour: sun 4-6 degrees under the horizon, lights coming on |
| `night.jpg` | 1920x1080 | Night: dark sky, artificial lights on, moonlight-neutral |
| `*_4k.jpg` | 3840x2160 | The same five pictures at 4K, for the PC monitors |
| `sky.png` | 960x540 | 8-bit gray: 255 is open sky, 0 is not sky, soft edges |
| `depth.png` | 960x540 | 8-bit gray: 255 is near, 0 is far (the sky is 0) |

All five pictures have the same geometry: the home PC warps every variant onto `day.jpg`, so a pixel is
the same place in every file. The variants show no sun disc, no moon and no stars: the launcher draws them.

## Blend by sun altitude

`h` is the sun altitude in degrees. Before solar noon the warm variant is `dawn`, after it `dusk`.

| `h` | Picture |
| --- | --- |
| above 10 | `day` |
| 10 to 0 | `day` to warm |
| 0 to -6 | warm to `blue` |
| -6 to -12 | `blue` to `night` |
| under -12 | `night` |

From sunset on a black veil darkens the picture: `0.7 * sqrt(-h / 18)` (0 at `h` = 0, 0.35 at -4.5, 0.7 from
-18), because the light outside falls fastest just after sunset and a night photo is brighter than the eye's night.

## Sky bodies

Each screen has a facing azimuth: the compass direction the viewer looks (`sky_facing`). The projector is
on the south wall (180), the home PC desk faces west (270), the work PC desk faces east (90). Azimuth `A`
(degrees from north, clockwise) and altitude `h` map to the screen as follows, with `W`, `H` the screen
size, `wrap` mapping an angle to -180..180, `d` the pixels per degree of azimuth (`W / 180`, or `H / 180`
on a portrait screen), and `v = min(d, horizon * H / 90)` the pixels per degree of altitude:

- `x = W / 2 + wrap(A - facing) * d`: for the projector, east (90) is the left edge and west (270) the right edge.
- `y = horizon * H - h * v`: the zenith fits on the screen, so the noon sun shows also under a high
  horizon. Under a high horizon the altitude is squeezed.

Pictures are center-cropped to the screen aspect, so a portrait phone shows the middle of the picture.

A body under the horizon or out of the screen is not drawn. Bodies draw only in the sky (`sky.png`), so
the hills and the buildings cover them as they set.

- Sun: disc and glow, when `h` is above -1. Partial clouds dim it by at most 30 percent, and the cloud
  layer thins over the disc with a bright rim around it, so the sun shows through. Overcast hides it.
  On Home the dark shade over the picture has a soft clear hole at the sun. By day the shade is light
  (top 25 %, middle none, bottom 45 %, more on a bright picture) so the sky keeps its colour.
- Shine (`SunRays.java`, `rays.js`): god rays and a halo while `h` is above -1 and the sky is not
  overcast. Once a minute the bright sky of the composed frame (the disc, lit clouds) is blurred toward
  the sun at 240x135, so the land blocks the light, and the depth map weights it: far air scatters more
  than near air. Once a second the live cloud layer, where it has drifted to, blocks that light, so the
  rays break and move with the cloud gaps near the sun. Angular shafts fixed per pack, a 7 s breath, a 23 s sway of a turned copy and a 5 s
  swell of the halo keep it moving slowly; the shine draws at 15 frames a second.
- Moon: 8 u radius (about three times the real 0.26 degree, so its maria show at 1080p), each pixel a point of
  the sphere lit at the real phase, with the albedo of the LRO near-side map (launcher/sky/src/main/assets/moon.jpg)
  turned to the moon's north on screen. The unlit side lets the sky through; earthshine shows only on a thin
  crescent (lit under 0.3) once the sun is 6 degrees down. The launcher (MoonDisc.java) and the web page
  (bodies.js moonDisc) draw the same pixels.
- Planets: Mercury, Venus, Mars, Jupiter, Saturn as points sized by magnitude, when the sky is dark enough.
- Stars: the bright-star catalog to magnitude 4.5, at real positions, with a slow twinkle, when `h` is
  under -6.

Location: the launcher's `weather_location` (Limassol, 34.7030,33.0502).

## Weather

Open-Meteo current values every 10 minutes: `weather_code`, `cloud_cover`, `precipitation`, `rain`,
`snowfall`, `wind_speed_10m`, `wind_direction_10m`, `visibility`, `temperature_2m`.

- Clouds: two drifting cloud layers in the sky, opacity from `cloud_cover`, speed and direction from the
  wind (see Motion).
  Overcast also hides the stars and the bodies and dims the picture.
- Rain, drizzle, showers: falling streaks, count from `precipitation`, slant from the wind.
  On Android 13 and up with a hardware canvas (the phone), `RainGlass` draws all rain in one AGSL pass
  over the recorded frame (FLEET-577): beads that grow and dry, runners that slide down in jerks and wipe a
  trail with small drops in it, each drop a lens that shows the live scene upside down and soft, and two
  sheets of thin streaks. Technique after Steinrucken's "Heartfelt" (Shadertoy, 2017), own code. The PC
  page draws the same rain with WebGL (`web/sky/src/rainglass.js`) on a canvas over the overlay; its drops
  show the minute's composed picture. The projector, older Android and a page without WebGL keep the CPU
  rain (`RainLayer`, `GlassDrops`). A debug skywall build takes
  `am broadcast -a com.gathin.skywall.SKY_DEBUG --ei code 65 --ei clouds 80` (code -1: real weather).
- Snow: slow flakes.
- Fog (codes 45, 48, or `visibility` under 1 km): fog layer weighted by `depth.png` (far is denser).
- Thunderstorm (95-99): rain plus a rare flash.

## Screens

- Projector: the launcher (Java), facing 180.
- Phone: an Android live wallpaper with the same Java renderer, portrait. Its sky and weather follow the phone's
  coarse location (once an hour while visible, a move of 10 km or more; the last place stays for the next start).
  Its settings have "Download new wallpaper only via Wi-Fi", on by default: on mobile data it shows the packs it
  holds and downloads none (FLEET-618).
- Home PC (2 x 4K monitors) and work PC: a web page in Lively Wallpaper, which pauses it while a full-screen
  app or a game runs. Home PC facing 270, work PC facing 90.

### PC web page

`web/sky/index.html` is the same renderer in one self-contained page (Canvas 2D). `web/sky/build.py` makes it
from the modules in `web/sky/src` and the star catalog; run it after a change and commit both. The server
serves it at `/api/tv/device/sky/web/index.html?token=T&facing=270`, so every route below is relative to it.

- URL parameters: `token` (required), `facing` (default 180), `lat`, `lon` (default Limassol), and the debug
  overrides `time=2026-11-12T19:30` (local time), `code=<WMO code>`, `clouds=<0-100>`, `shine=0` (no sun shine), `pack=<id>` (one pack, not the shared pick),
  `motion=<seconds>` (every moving part held at that moment: two stills of one page are the same picture).
- `scale=<0.25-1>` draws the sky's flow at that share of the resolution (1 by default). `scale=auto`, which
  the installer sets on every PC (owner, FLEET-570), measures a frame after the warm-up: over 30 ms the flow
  draws at half resolution and is measured again; still over 60 ms the whole moving picture draws at half
  size, stretched by CSS (softer land, for a GPU like the work PC's 2 GB Quadro P400). Both happen within
  seconds of the start, never later.
- Layers, bottom up (FLEET-570): the moving picture in its own WebGL canvas, a transparent overlay for stars
  and weather (shrunk to 1x1 while it shows nothing), the sun's shine at a quarter of the size with
  `mix-blend-mode: screen`, and the fade of a new pack. Nothing copies the WebGL picture into a 2D canvas. At
  4K and up, each full-size canvas costs a 2 GB GPU much of its memory, so the page keeps few of them.
- Lively spans the page over the real screens only: while a virtual display adapter (Sunshine's SudoMaker,
  Parsec, IddSample) has a screen, `set.ps1` puts one sky per real screen and `heal.ps1` switches back and
  forth within 2 minutes (`screens.ps1`).
- All screens show the same pack: `GET /api/tv/device/sky/current?token=` gives `{"id"}`, read every 30
  seconds; without it, the first id of the index's `order`, else the first pack. A new id crossfades in.
- The desktop takes no clicks: a double click once sent Next and moved every screen, the work PC too, back to
  an older picture (FLEET-407). Next is on the dashboard and the projector.
- Each PC downloads a pack's files once (FLEET-612). The server marks a pack file asked at its `rev` immutable
  for a year, and every player keeps one profile: `install-lively.ps1` sets Lively's `CefDiskCache`, so the
  HTTP cache sits in `%LOCALAPPDATA%\Lively Wallpaper\WebView2\Lively.Player.WebView2\Span`, and the lock
  still (`lockscreen.ps1`) keeps Edge's cache in `%LOCALAPPDATA%\LiveSky\lock-cache`. A new player, a reboot
  or a lock still then costs the page's 304 and the small JSON reads only.
- The index every 5 minutes, the weather every 10, a new frame every minute. The `_4k` pictures load when
  the screen is wider than 2000 device pixels.

## Motion

The picture is never still (FLEET-507). Three motions run all the time, time-based, while the screen shows the
sky. All numbers are fractions of the surface width `W`, height `H` and horizon line `hY = horizon * H`.

### Camera parallax

A slow camera drift moves near land more than far land. `d` is `depth.png` (0 far, 1 near), blurred by about
1.5 px of the map. The sky has depth 0, so the sun, the moon, the stars and the sky stay at their real positions.

- Path: `m(t) = (sin(2 pi t / 47 s), sin(2 pi t / 71 s + 1.3))`, a Lissajous curve that never repeats exactly.
- Amplitude: `a = (0.008, 0.004 * W / H)` in uv units (0.8 % of the width across, half of that in height).
- The shown pixel at `uv` takes the picture at `s = 0.5 + (uv - 0.5) * (1 - 2 a d) + a * m(t) * d`, with `d`
  read at `s` (a march of 10 steps from near to far with a refine on the web). The `(1 - 2 a d)` term zooms
  near land a little, so the shift never reads outside the picture. `|s - uv| <= 2 a d`, so a grid of the
  nearest depth within that reach lets the march start one step above the first that can meet land: sky
  pixels read the depth twice instead of eleven times, with the same output.
- The sky mask moves with the land (read at `s`): the bodies, the clouds and the rays stay behind the hills.
- On a snow picture (`make_packs.SNOW`) each animal standing on the field takes one depth, the median of its
  body (`layers.flat_bodies`, FLEET-597): the depth model gives its head and rim less depth than its middle,
  and the drift bent it by 3 to 5 px at 4K.
- The main object's outline comes from a matte (`layers.snap_edges`, BiRefNet, SKY-76), not from the depth
  model's soft edge. Each piece of the matte with a depth spread under `BODY_SPREAD` is one body: all of it
  takes its median depth and is no sky, so the drift moves it as one piece (SKY-78). Outside it, the depth
  spill falls back to the depth behind only where a real step lies behind, so the ground at an animal's feet
  keeps its depth.
- The segmenter reads a grey blurred backdrop as sky and cut the twigs in front of it into pieces. A sky
  pixel that the depth model puts `SNOW_NEAR` nearer than the depth's opening (`LOCAL_PX`) is land
  (`layers.near_land`), and a land island with the backdrop's depth is sky (`layers.far_islands`), so the
  backdrop takes the clouds' tint in one piece.
- A photo from straight above (the vision model, `vision.from_above`, once per pack: `scene.json` `flat`)
  has one depth, `FLAT_DEPTH`, for all its land: the depth model drew a slope and a ridge on its sea.
- The projector and the phone draw the warp as a mesh. Each vertex at `src` goes to
  `0.5 + (src - 0.5 - a * m(t) * d) / (1 - 2 a d)`, with `d` read at the vertex.

### Clouds of the picture

The clouds in the photo drift sideways with the wind. Clouds near the horizon are far and move slowly on
screen, clouds overhead move fastest. The speed of a row is `v(y) = V * dir * max(0, hY - y) / hY`, with
`V = 0.0015 W` per second and `dir` the sign of the wind across the view (`windDx`), `+1` without wind.

- Two-phase flow (Valve water flow): phase `p_k = fract(t / T + o + k / 2)` for `k = 0, 1`, `T = 10 s`. Each
  phase reads the picture shifted back by `v(y) * p_k * T` and weighs `w_k = 1 - |1 - 2 p_k|` (they sum to 1).
- `o` is a smooth noise of the position, so the two phases do not swap everywhere at once.
- Only where the flow mask allows, made once per pack at the size of `sky.png`: open sky 3 mask pixels away
  from land, with a 1 px soft edge, times 1 minus the darkness detail. The darkness is how far max(R,G,B)
  falls under its 2 px blur, as a share of that blur, fade 0.15 to 0.30; the most within 2 px, blurred 1 px,
  scaled by 2.
  `sky.png` counts fog and haze as sky, also with trees in it: a tree is a fifth or more darker than its
  surroundings, the shaded edge of a cloud about a tenth. A darkness in levels with box spreads held still
  squares along every cloud's edge (FLEET-631).
- The shift falls to 0 at the side the clouds come from (web) or the edge cell stretches (Android), so no
  sample leaves the picture.

### Weather clouds

Two layers of the cloud texture, each sliding with the wind at its own speed, both cut by the sky mask:

| Layer | Rows (of `hY`) | Tile width | Speed (of the wind drift) | Opacity (of cover x 0.6) |
| --- | --- | --- | --- | --- |
| Far, low | 0.35 to 1.05 | 0.45 W | 0.45 | 0.55 |
| Near, high | 0 to 0.8 | 1.1 W | 1.5 | 0.55 |

The rays read the cover of both layers.

### Frame rate

- PC web page: the picture draws when it moved a pixel of a 3840 px wide picture since its last frame (the
  flow at the top of the sky moves `0.0015 W` a second: under 6 frames a second at 4K, and the same on a
  7680 px span, 2 px a step). The overlay draws clouds and fog 5 times a second (40 ms under rain or snow),
  the shine 5 frames a second; a layer past half its period draws in the frame another layer draws in. Each
  frame of any layer makes the compositor draw the whole screen again: on a
  7680 x 2160 span, 11.5 picture frames and 10 overlay and shine frames a second cost 2.6 times the GPU load of
  these rates (FLEET-570).
- Projector and phone: 15 frames a second (40 ms under rain or snow); the phone under GPU rain 60 (16 ms).
- The motion runs on its own clock, which moves by at most 100 ms a frame: a late frame on a busy GPU slows
  the motion, it never jumps it.
- No frames while the screen does not show the sky: Lively pauses the page, Home is not on screen, or the phone
  wallpaper is hidden.

## Cost on the projector

The static layers (blended picture, sky bodies, stars) compose into one bitmap once a minute. Only the
weather layers, the star twinkle and the motion (see Motion) animate on top, and only while Home is on screen.

## Home PC pipeline

`tools/sky/` runs on the home PC once a day, and only when no game runs (ollama-gate `running_game()`):

1. Get the Bing archive pictures the launcher can show.
2. For each new picture: four edits with Ideogram 4.6 Dev (int8, ComfyUI v0.48), the sky mask, the depth
   map, and the alignment of each variant onto the original. `tools/sky/comfy.py` builds the graph of ComfyUI's
   Ideogram 4.6 image edit template: the picture and any reference images go in as reference latents
   (image 1, image 2, ...), 12 steps with no CFG and no snapback. A relight is a 4 MP edit that Real-ESRGAN
   brings to 4K: as sharp as an 8 MP edit at under half the time (80-100 s against 200-230 s on the
   RTX 5070 Ti; a Q6_K GGUF took 579 s at 8 MP). The relights send the prompt as written; the logos go
   through the magic prompt (below).
3. Upload the pack to contabo.

## App icons

The projector's Home tiles show each app's logo drawn again for the picture that shows (FLEET-501).

1. Home sends its apps and their own icons (256 px PNG) to `POST /api/tv/device/apps` when the list of
   apps changes. tg-intel keeps them in `data/tv/apps/`.
2. `tools/sky/make_icons.py` draws each logo with Ideogram 4.6 Dev: image 1 is the app's icon on white,
   image 2 is the pack's day picture. The magic prompt rewrites the prompt with both pictures in view, so
   the logo takes on the scene's materials. The logo is a die-cut sticker (thick white, then thin dark
   outline), so it stands out from the picture (owner pick, 2026-12-03). The white ground is cut away (only ground joined to the border),
   and so is a round white blob inside the logo: the ground seen through a ring (FLEET-686).
   A seed with no clean cut-out gives way to the next of 6: a logo that fills 0.8 of its box or has an opaque
   edge on 3 sides is a square of scenery (YouTube's rounded rectangle excepted). An app with no clean cut-out
   in 6 seeds is recorded and shows its own icon until its app or the prompt changes.
   `tools/sky/test_icons.py <folder>` checks a published set icon by icon.
3. The set goes to `data/tv/sky/icons/<pack>/`: `<package>.png`, `index.json` {package: icon hash} for
   the launcher, and `drawn.json` {package: app icon hash} for the next run.
4. When it runs:
   - `make_packs.py` draws the set of each new pack after it publishes the pack.
   - The `sky-icons` timer (every 20 min) draws new apps and packs with no set, the shown pack first.
   - On demand: `make_icons.py --pack <id> --force` draws a pack's set again.
5. Home (`PackIcons`) reads the shown pack from `files/sky/shared.txt`, and looks at its `index.json` on
   each tile reload and palette change, at most every 10 min. A drawn logo keeps its own colours and
   darkens on a dark picture. Without one, a tile shows the theme's icon, or the app's own icon cut out,
   in the background's colours.
