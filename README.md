# TGWave

**Music from your chats, rooms and channels.**

<p align="center">
  <strong>Android</strong> · version 0.6 · <a href="https://github.com/Ivldeonis/TGwave/releases/tag/V0.6">Download the APK</a> · Windows version planned
</p>

TGWave is an unofficial, independent **Android** music player for your
Telegram account. Pick a source — a group room, a channel, a bot, a private chat
or Saved Messages — and play its music with progressive streaming, a
managed cache, background playback, favorites and your own playlists.

> TGWave is not affiliated with or endorsed by Telegram. Telegram is a
> trademark of its owner, named here only to describe what the app
> connects to. The app talks to Telegram's servers with your account;
> there are no TGWave servers and no data collection.

## Screenshots

<p align="center">
  <img src="docs/sources.jpg" width="270" alt="TGWave sources screen with a pinned room and mini player">
  <img src="docs/player.jpg" width="270" alt="TGWave player in the Sakura Spring theme, with sleep timer and fullscreen buttons">
  <img src="docs/settings.jpg" width="270" alt="TGWave settings: language, visualizer, theme animation, sleep timer and playback speed">
</p>

<p align="center">
  <em>Pinned sources and mini player · Player (Sakura Spring theme) · Language, visualizer, sleep timer and speed settings</em>
</p>

## Download

Current version: **0.6** for Android.

**[Download TGWave 0.6 for Android (APK, 11.1 MB)](https://github.com/Ivldeonis/TGwave/releases/download/V0.6/tgwave-0.6.apk)**

Release page with notes and all files:
https://github.com/Ivldeonis/TGwave/releases/tag/V0.6

SHA-256 of `tgwave-0.6.apk`:
`ae235db48efcb1e891919315b089e353a7ef69831d61ce94fe27328b15810d00`

Requirements: Android 9 or newer, arm64 device. There is no build for
other architectures yet.

Sign-in happens inside the app, by you, with your phone number and the
code Telegram sends you (2FA password supported). Never give your
login code or password to anyone else.

## Platforms

| Platform | Status |
| --- | --- |
| **Android 9+ (arm64)** | Available now — [download the APK](https://github.com/Ivldeonis/TGwave/releases/download/V0.6/tgwave-0.6.apk) |
| **Windows** | Planned for the future, after the Android version. There is no Windows build yet; the core logic and file formats (JSON playlists and themes, external strings) are kept portable so a desktop version stays possible. |


## Status

In active development and tested on a real phone. This repository
hosts the **app source code**, the **theme catalog** and theme
documentation. Features below describe v0.6.

## Features

### Sources and library

- Play music from group rooms (including forum topics), channels,
  music bots, private chats and Saved Messages.
- Real Telegram folders, source visibility settings (groups, channels,
  bots, private chats, Saved), search and filters.
- Pin your favorite places to the main page; pinned sources show a
  "+N new" badge when new tracks arrive, cleared when you open them.
- Real cover art where a track has one, a generated wave graphic
  where it does not.
- Big rooms with thousands of tracks scroll in a virtualized list
  with a local metadata cache, a position indicator ("1 240 / 3 500")
  and jump to top/bottom. Reopening a known source is instant.
- "Check tracks" scans a source's metadata, stores the exact address
  of every track and marks unavailable ones — without downloading
  the files.
- Music bots: write commands to a bot right from its track list
  (messages go from your account, the app warns you first), replies
  and new audio appear in the list, and inline buttons work.

### Playback

- Progressive streaming: playback starts after a short buffer, the
  rest downloads while you listen. The seek bar shows three zones —
  played, downloaded ahead, and not yet downloaded — and far seeks
  download from the needed offset.
- Before playing, a track is re-read and refreshed, so a stale file
  reference does not turn into a dead Play button; an unavailable
  track shows a human-readable message and playback moves on.
- Background playback with a media notification and lock-screen
  controls: real cover art, progress with seek, source name, a
  favorite (heart) action and the active theme's accent.
- Queue with shuffle and repeat; the queue and playback position
  survive the app being killed.
- Playback speed 0.5×–2× and a sleep timer (15/30/45/60 minutes or
  end of track) with a smooth fade-out.
- Cache policies: favorites-only offline (default), smart LRU cache,
  or no cache — with a size limit and cleanup that reports how much
  space was freed.

### Favorites, playlists and backup

- Favorites and your own playlists across all sources.
- "Most played" (with counters) and "Recently played" categories,
  computed locally on your phone.
- One-file JSON backup export/import: favorites, playlists, pinned
  sources, history and settings. Import merges without duplicates
  and reports the result in numbers. Your Telegram session is never
  part of the backup.

### Themes and visualizer

- Six built-in themes: Amber Night, Deep Teal, Violet Dusk,
  Crimson Noir, Emerald Night and Porcelain Light.
- Animated themes with background art and particles (snow, petals,
  leaves, rain, bubbles, fireflies, stars, embers). Animation runs
  only on the visible player screen and can be set to on, reduced
  or off; the main page, settings and mini player stay static.
- A wave driven by the real level of the app's own playback — no
  microphone and no extra permission.
- Visualizer styles: bars, line, ring, or off, plus a fullscreen
  music-effects mode.
- Player appearance settings live in one place: visualizer,
  animation, sleep timer, speed, shuffle/repeat, wave and source
  chip. Buttons keep a visible outline in every theme, including
  the light one.
- Import your own theme packs (zip) with security, contrast and
  seek-zone validation, or install downloadable themes from the
  in-app catalog (below). Older theme packs keep working.

### Languages and diagnostics

- Interface languages: English, Ukrainian, Russian and Polish,
  chosen on first launch before sign-in.
- A diagnostic log with a copy button, so a problem report can say
  exactly what happened instead of guessing.

## Themes catalog

- `themes/catalog/index.json` — the catalog the app reads
  (Settings → Appearance → Theme catalog). Each entry is
  hash-verified (SHA-256) before install and validated like a manual
  theme import.
- The catalog contains only downloadable themes that are **not**
  built into the app; the six built-in themes ship inside the APK
  and are not duplicated here.
- Catalog themes (version 1.1.0): Winter Snowfall (snow),
  Sakura Spring (petals), Autumn Leaves (leaves), Neon Rain (rain),
  Ocean Depth (bubbles), Forest Fireflies (fireflies),
  Nebula Stars (stars) and Desert Sunset (embers) — each with
  background art and its own particle animation.
- `themes/<theme-id>/theme.xml` — catalog theme definitions
  (colors, background-art declaration, particle animation), with
  `LICENSE.txt` and a `preview.svg`. Full zip packs with background
  art are distributed as GitHub Release assets
  (`themes-2027.01.03`) with `SHA256SUMS`; the repository
  `theme.xml` is a hash-verified fallback install without the
  background picture.
- `docs/THEME-AUTHORING.md` — how to create a theme: colors,
  buttons, XML, icons, fonts, animation, the GitHub catalog,
  widgets.
- `tools/validate_theme.py` — validate a theme folder or zip before
  publishing: `python3 tools/validate_theme.py themes/winter-snowfall`

<p align="center">
  <img src="docs/themes-catalog.jpg" width="720" alt="The eight downloadable TGWave catalog themes">
</p>

<p align="center">
  <em>Winter Snowfall · Sakura Spring · Autumn Leaves · Neon Rain · Ocean Depth · Forest Fireflies · Nebula Stars · Desert Sunset</em>
</p>

## Privacy

- No TGWave servers, no accounts besides your own Telegram account,
  no analytics and no data collection.
- Favorites, playlists, statistics, cache and settings stay on your
  phone; the backup file goes only where you put it.
- The visualizer reads the level of the app's own playback, never
  the microphone.

## Support

If TGWave is useful to you, a small crypto donation option lives in
the app settings. Nothing is locked behind it.

## Building the app

Requirements: JDK 17, Android SDK (platform 34, build-tools 34),
Kotlin compiler, and TDLib built from the official source. We do not
ship `libtdjni.so` in this repository or as a separate release
file — build it yourself from the official repository:

- Source: https://github.com/tdlib/td at commit
  `ee3379b451a1abcbaec374481991b5edcb3e412f` (TDLib 1.8.73), the
  exact version TGWave 0.6 is built and tested with.
- Recipe: the official `example/android` build (RelWithDebInfo,
  `-flto -Oz`, static OpenSSL 1.1.1w, `c++_static`), arm64-v8a only,
  Android API 28. On memory-tight machines thin LTO
  (`-flto=thin`, `--thinlto-jobs=2`) links where full LTO runs out
  of RAM; that is the only deviation in our own build, TDLib
  sources are unmodified.
- Put the resulting `libtdjni.so` into `app/jniLibs/arm64-v8a/` and
  point `TD_SRC` in `app/build.sh` at the generated Java bindings
  (`td/example/android/tdlib/java/org/drinkless/tdlib`, containing
  `Client.java` and `TdApi.java`). Put the Media3/AndroidX AARs
  listed in `app/build.sh` into `app/deps/`.

The ready-made APK in a GitHub Release of course contains the
library inside it — that is the owner's build.

Telegram API credentials are **not** in this repository. Get your
own `api_id`/`api_hash` at https://my.telegram.org → *API
development tools*, then:

```bash
cd app
cp local.properties.example local.properties
# edit local.properties: telegram.api.id / telegram.api.hash
bash build.sh
```

`local.properties` is gitignored; `build.sh` generates `Secrets.kt`
from it and fails with a hint if credentials are missing. Never
commit your `api_id`/`api_hash`, keystore or passwords.

## For AI agents

See `AGENTS.md`: install the release APK when one exists, never ask
the person for their Telegram login code or password.
