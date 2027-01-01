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
  (Settings → Cache → Appearance → Theme catalog). Each entry is
  hash-verified (SHA-256) before install and validated like a manual
  theme import.
- `themes/<theme-id>/theme.xml` — theme packs (colors + animation),
  with `LICENSE.txt` and a token-generated `preview.svg`.
- Theme zip packs are distributed as GitHub Release assets
  (`themes-2027.01.01`) with `SHA256SUMS`.
- `docs/THEME-AUTHORING.md` — how to create a theme: colors, buttons,
  XML, icons, fonts, animation, the GitHub catalog, widgets.
- `tools/validate_theme.py` — validate a theme folder or zip before
  publishing: `python3 tools/validate_theme.py themes/amber-night`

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

## Support

If TGWave is useful to you, a small crypto donation option lives in
the app settings. Nothing is locked behind it.

## Building the app

Requirements: JDK 17, Android SDK (platform 34, build-tools 34), Kotlin
compiler, and TDLib built from the official source
(https://github.com/tdlib/td, `example/android` recipe, arm64-v8a).
Put the resulting `libtdjni.so` into `app/jniLibs/arm64-v8a/` and the
generated TDLib Java bindings where `app/build.sh` expects them
(`TD_SRC`), plus the Media3/AndroidX AARs listed in `app/build.sh`
into `app/deps/`.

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
