# Projector bridge and self-update

The launcher can poll a server for two things: words to put on ("put on some landscape videos"), and a
newer APK of itself. The server side lives in tg-intel (`tg_intel/dash_tv.py`, the dashboard's Projector
panel). Without the two settings below, the bridge stays off and nothing polls.

## Settings

In `launcher/local.properties` (git ignores this file):

```
tv.bridge.url=https://dash.seapy.org
tv.bridge.token=<the dashboard token named "projector">
```

## One-off grant

The self-update installs with no prompt only when the launcher may install packages. The manifest
also declares UPDATE_PACKAGES_WITHOUT_USER_ACTION, which Android 12 needs for the same reason:

```bash
tools/venv/bin/python -I tools/tv.py "appops set com.gathin.tvhome REQUEST_INSTALL_PACKAGES allow"
```

## Publishing an update

1. Commit the change. The versionCode is the commit count, so each commit is newer.
2. Run `launcher/publish.sh`. It builds HEAD in a clean worktree, so uncommitted edits do not ship.
3. The next time the projector is on, the bridge gets the new APK, checks its SHA-256 and installs it.

Sign every build with the same debug keystore. An APK with a different signature does not install over
the old one.

## Put on

The dashboard drops the leading verb ("put on", "play", "включи"). The launcher searches YouTube with
the TV client, signed in if the Continue watching row is signed in, and opens the first video or music
video in SmartTube. A command that no poll takes in 5 minutes expires.
