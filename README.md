# TGWave

Music from your chats, rooms and channels.

TGWave is an unofficial, independent music player for your Telegram
account. Pick a source — a group room, a channel, a bot, a private chat
or Saved Messages — and play its music with progressive streaming, a
managed cache, background playback, favorites and your own playlists.

> TGWave is not affiliated with or endorsed by Telegram. Telegram is a
> trademark of its owner, named here only to describe what the app
> connects to. The app talks to Telegram's servers with your account;
> there are no TGWave servers and no data collection.

## Status

In development and being tested on a real phone. This repository hosts
the **app source code**, the **theme catalog** and theme documentation.
No public app release yet.

## Themes

- `themes/catalog/index.json` — the catalog the app reads
  (Settings → Appearance → Theme catalog). Each entry is
  hash-verified (SHA-256) before install and validated like a manual
  theme import.
- The catalog contains only downloadable themes that are **not**
  built into the app; the six built-in themes ship inside the APK and
  are not duplicated here.
- `themes/<theme-id>/theme.xml` — catalog theme definitions (colors,
  background-art declaration, particle animation), with `LICENSE.txt`
  and a `preview.svg`. Full zip packs with background art are
  distributed as GitHub Release assets (`themes-2027.01.02`) with
  `SHA256SUMS`; the repository `theme.xml` is a hash-verified fallback
  install without the background picture.
- Catalog themes: Winter Snowfall (snow), Sakura Spring (petals),
  Autumn Leaves (leaves), Neon Rain (rain), Ocean Depth (bubbles),
  Forest Fireflies (fireflies), Nebula Stars (stars) and
  Desert Sunset (embers).
- `docs/THEME-AUTHORING.md` — how to create a theme: colors, buttons,
  XML, icons, fonts, animation, the GitHub catalog, widgets.
- `tools/validate_theme.py` — validate a theme folder or zip before
  publishing: `python3 tools/validate_theme.py themes/winter-snowfall`

## Planned features

- Progressive streaming: playback starts after a short buffer, the rest
  downloads while you listen; the seek bar shows played, downloaded
  ahead, and not-yet-downloaded zones.
- Cache policies: favorites-only offline (default), smart LRU cache,
  or no cache.
- Background playback with notification and lock-screen controls.
- Favorites, playlists, queue, shuffle and repeat across sources.
- Built-in, imported and downloadable themes, including animated ones.
- Interface languages: English, Ukrainian, Russian, Polish.
- Big rooms (thousands of tracks) scroll in a virtualized list with a
  local metadata cache, position indicator and jump to top/bottom.
- Sleep timer with fade-out, playback speed, visualizer styles
  (bars/line/ring) and a fullscreen effects mode.
- Local listening statistics (most/recently played), one-file JSON
  backup export/import, "+N new" badges on pinned sources, track
  availability checks, and writing to music bots (including inline
  buttons) from the bot's track list.
- Media notification / lock screen: real cover art, progress and seek,
  source name and a favorite (heart) action.

## Support

If TGWave is useful to you, a small crypto donation option lives in
the app settings. Nothing is locked behind it.

## Building the app

Requirements: JDK 17, Android SDK (platform 34, build-tools 34), Kotlin
compiler, and TDLib built from the official source. We do not ship
`libtdjni.so` in this repository or as a separate release file —
build it yourself from the official repository:

- Source: https://github.com/tdlib/td at commit
  `ee3379b451a1abcbaec374481991b5edcb3e412f` (TDLib 1.8.73), the exact
  version TGWave 0.6 is built and tested with.
- Recipe: the official `example/android` build (RelWithDebInfo,
  `-flto -Oz`, static OpenSSL 1.1.1w, `c++_static`), arm64-v8a only,
  Android API 28. On memory-tight machines thin LTO
  (`-flto=thin`, `--thinlto-jobs=2`) links where full LTO runs out of
  RAM; that is the only deviation in our own build, TDLib sources are
  unmodified.
- Put the resulting `libtdjni.so` into `app/jniLibs/arm64-v8a/` and
  point `TD_SRC` in `app/build.sh` at the generated Java bindings
  (`td/example/android/tdlib/java/org/drinkless/tdlib`, containing
  `Client.java` and `TdApi.java`). Put the Media3/AndroidX AARs listed
  in `app/build.sh` into `app/deps/`.

The ready-made APK in a GitHub Release, when published, of course
contains the library inside it — that is the owner's build.

Telegram API credentials are **not** in this repository. Get your own
`api_id`/`api_hash` at https://my.telegram.org → *API development
tools*, then:

```bash
cd app
cp local.properties.example local.properties
# edit local.properties: telegram.api.id / telegram.api.hash
bash build.sh
```

`local.properties` is gitignored; `build.sh` generates `Secrets.kt`
from it and fails with a hint if credentials are missing. Never commit
your `api_id`/`api_hash`, keystore or passwords.

## For AI agents

See `AGENTS.md`: install the release APK when one exists, never ask
the person for their Telegram login code or password.
