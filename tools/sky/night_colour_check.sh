#!/bin/bash
# Night colour regression test (FLEET-335), on the projector over ADB. Usage: tools/sky/night_colour_check.sh
# FLEET-335 regression test on the drawn frame colour: pack NorthWindow at 2026-11-12 23:28 (the red-sky
# report) must draw the night picture's colour: sky chroma within 0.03 of night.jpg, blue above red.
set -e
cd ~/git/cleanyourtv
# Do not take the projector from someone using it: up and another app in front -> stop.
if ping -c1 -W2 192.168.10.81 >/dev/null; then
  front=$(cd ~/git/cleanyourtv && TV_HOST=192.168.10.81 TV_PORT=5555 tools/venv/bin/python -I tools/tv.py "dumpsys activity activities | grep -m1 ResumedActivity" 2>/dev/null)
  case "$front" in *com.gathin.tvhome*|*Somnambulator*|*DreamActivity*|"") ;; *) echo "projector in use: $front"; exit 3;; esac
fi
ha() { python3 -c "
import json,sys,urllib.request; c=json.load(open('$HOME/.agent-mesh/config.json'))
r=urllib.request.Request('http://192.168.2.179:8123/api/services/script/'+sys.argv[1], data=b'{}', headers={'Authorization':'Bearer '+c['ha_token'],'Content-Type':'application/json'})
urllib.request.urlopen(r, timeout=30)" "$1"; }
was_off=0; ping -c1 -W2 192.168.10.81 >/dev/null || { was_off=1; ha projector_on; for i in $(seq 30); do ping -c1 -W2 192.168.10.81 >/dev/null && break; sleep 3; done; sleep 40; }
tv() { TV_HOST=192.168.10.81 TV_PORT=5555 tools/venv/bin/python -I tools/tv.py "$@"; }
B='am broadcast -a com.gathin.tvhome.SKY_DEBUG -p com.gathin.tvhome'
tv "input keyevent KEYCODE_HOME; sleep 3; logcat -c; $B --es pack NorthWindow --es time 2026-11-12T23:28 --ei code 0 --ei clouds 0 >/dev/null; sleep 15; screencap -p /sdcard/f335.png; $B --ez clear true >/dev/null; logcat -d | grep -E 'SkyRenderer: frame NorthWindow' | tail -1" | sed -E 's/^.*SkyRenderer: /repro: /'
d=$(mktemp -d); tv --pull /sdcard/f335.png $d/s.png >/dev/null
scp -q root@80.241.209.41:/opt/tg-intel/data/tv/sky/NorthWindow/night.jpg $d/n.jpg
[ "$was_off" = 1 ] && ha projector_off
~/git/cleanyourtv/tools/sky/.venv/bin/python - "$d/s.png" "$d/n.jpg" <<'EOF'
import sys, numpy as np
from PIL import Image
s = np.asarray(Image.open(sys.argv[1]).convert("RGB"), float)
n = np.asarray(Image.open(sys.argv[2]).convert("RGB").resize((1920, 1080)), float)
box = (slice(250, 520), slice(450, 900))   # open sky left of the arch, under the clock
a, b = s[box].reshape(-1, 3).mean(0), n[box].reshape(-1, 3).mean(0)
ch = lambda v: v / v.sum(); dist = float(np.abs(ch(a) - ch(b)).sum())
print("projector sky RGB", a.round(1).tolist(), "| night.jpg sky RGB", b.round(1).tolist())
print(f"chroma distance {dist:.3f} (red sky of the report: far, red above blue); brightness {a.sum() / b.sum():.2f} of night.jpg (the FLEET-345 night veil darkens it on purpose)")
assert dist < 0.03 and a[2] > a[0], "night picture colour"
print("OK: the night picture, not red")
EOF
