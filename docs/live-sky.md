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

- Clouds: drifting cloud layer in the sky, opacity from `cloud_cover`, speed and direction from the wind.
  Overcast also hides the stars and the bodies and dims the picture.
- Rain, drizzle, showers: falling streaks, count from `precipitation`, slant from the wind.
- Snow: slow flakes.
- Fog (codes 45, 48, or `visibility` under 1 km): fog layer weighted by `depth.png` (far is denser).
- Thunderstorm (95-99): rain plus a rare flash.

## Screens

- Projector: the launcher (Java), facing 180.
- Phone: an Android live wallpaper with the same Java renderer, portrait.
- Home PC (2 x 4K monitors) and work PC: a web page in Lively Wallpaper, which pauses it while a full-screen
  app or a game runs. Home PC facing 270, work PC facing 90.

### PC web page

`web/sky/index.html` is the same renderer in one self-contained page (Canvas 2D). `web/sky/build.py` makes it
from the modules in `web/sky/src` and the star catalog; run it after a change and commit both. The server
serves it at `/api/tv/device/sky/web/index.html?token=T&facing=270`, so every route below is relative to it.

- URL parameters: `token` (required), `facing` (default 180), `lat`, `lon` (default Limassol), and the debug
  overrides `time=2026-11-12T19:30` (local time), `code=<WMO code>`, `clouds=<0-100>`, `shine=0` (no sun shine), `pack=<id>` (one pack, not the shared pick).
- All screens show the same pack: `GET /api/tv/device/sky/current?token=` gives `{"id"}`, read every 30
  seconds; without it, the first id of the index's `order`, else the first pack. A new id crossfades in.
- The desktop takes no clicks: a double click once sent Next and moved every screen, the work PC too, back to
  an older picture (FLEET-407). Next is on the dashboard and the projector.
- The index every 5 minutes, the weather every 10, a new frame every minute. The `_4k` pictures load when
  the screen is wider than 2000 device pixels.

## Cost on the projector

The static layers (blended picture, sky bodies, stars) compose into one bitmap once a minute. Only the
weather layers and the star twinkle animate on top, and only while Home is on screen. Without rain, snow,
fog or clouds the frame rate drops to a few frames per second.

## Home PC pipeline

`tools/sky/` runs on the home PC once a day, and only when no game runs (ollama-gate `running_game()`):

1. Get the Bing archive pictures the launcher can show.
2. For each new picture: four edits with P-H3-Image (w4a8, ComfyUI), the sky mask, the depth map, and the
   alignment of each variant onto the original.
3. Upload the pack to contabo.
