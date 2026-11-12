#!/usr/bin/env bash
# Publish the launcher at HEAD for the projector's self-update (FLEET-330). Builds a release APK from a
# clean checkout of HEAD, so uncommitted edits never ship, copies it to tg-intel on contabo, and then
# writes launcher.json. The projector's bridge sees the new versionCode on its next poll and installs it.
#   launcher/publish.sh      (TV_PUBLISH_HOST=root@80.241.209.41 TV_PUBLISH_DIR=/opt/tg-intel/data/tv)
set -euo pipefail
cd "$(dirname "$0")"
. ./env.sh
HOST="${TV_PUBLISH_HOST:-root@80.241.209.41}"
DIR="${TV_PUBLISH_DIR:-/opt/tg-intel/data/tv}"
WORK="$(mktemp -d)"
trap 'git worktree remove --force "$WORK/tree" >/dev/null 2>&1; rm -rf "$WORK"' EXIT
git worktree add -q --detach "$WORK/tree" HEAD
cp local.properties "$WORK/tree/launcher/"
(cd "$WORK/tree/launcher" && ./gradlew assembleRelease -q --console=plain)
APK="$WORK/tree/launcher/app/build/outputs/apk/release/app-release.apk"
CODE=$(git rev-list --count HEAD)
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
ssh "$HOST" "mkdir -p '$DIR'"
scp -q "$APK" "$HOST:$DIR/launcher.apk.part"
# The APK first, the version last: the bridge offers only what launcher.json names.
ssh "$HOST" "mv '$DIR/launcher.apk.part' '$DIR/launcher.apk' && echo '{\"code\": $CODE, \"sha256\": \"$SHA\"}' > '$DIR/launcher.json'"
echo "published v$CODE $SHA"
