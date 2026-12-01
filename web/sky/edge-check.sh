#!/usr/bin/env bash
# The served page's cloud texture, run in headless Edge: the most alpha in its top and bottom rows and in its
# middle (FLEET-586). The top and bottom must be near 0 (2 at most), or each cloud layer ends in a straight line across
# the sky; the page before the fix gave 72.
#   web/sky/edge-check.sh [PAGE]   (PAGE: a local index.html in place of the served one)
set -euo pipefail
token=$(grep '^tv.bridge.token' "$(dirname "$0")/../../launcher/local.properties" | cut -d= -f2-)
page=$( [ -n "${1:-}" ] && cat "$1" || curl -s "https://dash.seapy.org/api/tv/device/sky/web/index.html?token=$token")
pick() { python3 -c 'import re,sys; s=sys.stdin.read(); m=re.search(r"\nfunction "+sys.argv[1]+r"\(.*?\n}\n", s, re.S); print(m.group(0))' "$1" <<<"$page"; }
dir=/mnt/c/Android/tmp
mkdir -p "$dir"
cat > "$dir/clouds.html" <<HTML
<body><pre id=out></pre><script>
const rgba = (c, a) => 'rgba(' + ((c >> 16) & 255) + ',' + ((c >> 8) & 255) + ',' + (c & 255) + ',' + a + ')';
$(pick seeded)
$(pick layer)
$(pick radial)
$(pick cloudTexture)
const t = cloudTexture(), d = t.getContext('2d').getImageData(0, 0, 512, 256).data;
const row = (y) => { let m = 0; for (let x = 0; x < 512; x++) m = Math.max(m, d[(y * 512 + x) * 4 + 3]); return m; };
document.getElementById('out').textContent = 'top=' + row(0) + ' bottom=' + row(255) + ' middle=' + row(128);
</script></body>
HTML
out=$("/mnt/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe" --headless=new --disable-gpu --dump-dom \
  'C:\Android\tmp\clouds.html' 2>/dev/null | grep -o 'top=[0-9]* bottom=[0-9]* middle=[0-9]*')
echo "$out"
read -r top bottom < <(echo "$out" | sed 's/top=\([0-9]*\) bottom=\([0-9]*\).*/\1 \2/')
[ "$top" -le 2 ] && [ "$bottom" -le 2 ]
