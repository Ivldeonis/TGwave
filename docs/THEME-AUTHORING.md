# Creating a theme for the player

This guide describes the player's own theme format. A theme changes how the
app looks — colors, buttons, seek bar, waveform, cards, chips, navigation,
icons, background art and type. A theme never changes what the app does:
layout, texts, login screens' wording, donation addresses and behavior are
fixed by the app and cannot be overridden by a theme. That boundary is
deliberate: a theme must not be able to imitate a login prompt, hide a
warning, or swap a support address.

The format is plain XML plus optional image/font files, packed in a ZIP.
There is no code, no scripting and no network access in a theme.

## 1. Package structure

A theme is a folder (for development) or a `.zip` with the same contents
(for sharing). The app imports the zip from Settings → Appearance → Import
theme.

```text
my-theme/
  theme.xml            required, the whole definition
  preview.png          recommended, 1080x1920 or 720x1280, shown in the picker
  assets/
    background.webp    optional, full-screen background art
    cover-placeholder.webp  optional, shown when a track has no artwork
    icons/
      play.xml         optional, custom vector icons (see section 9)
      pause.xml
      next.xml
      previous.xml
      heart.xml
      heart-filled.xml
      shuffle.xml
      repeat.xml
      queue.xml
      download.xml
      pin.xml
      search.xml
    fonts/
      display.ttf      optional, headline font (see section 10)
      body.ttf         optional, body font
  LICENSE.txt          required if you publish: who made the art, what reuse is allowed
```

Limits enforced on import:

- Whole zip: at most 8 MB. `theme.xml`: at most 256 KB.
- Images: WebP or PNG only, at most 2048 px on the long side, 2 MB each.
- Fonts: TTF or OTF only, at most 1.5 MB each.
- No nested zips, no executables, no symlinks, no absolute paths, no `..`
  in paths. The importer rejects the pack instead of guessing.
- XML must not contain a `<!DOCTYPE` or external entities. The parser runs
  with DTDs disabled.

## 2. theme.xml anatomy

```xml
<?xml version="1.0" encoding="utf-8"?>
<theme schemaVersion="1">
  <meta>...</meta>
  <colors>...</colors>
  <gradients>...</gradients>      <!-- optional -->
  <dimensions>...</dimensions>    <!-- optional, defaults exist -->
  <typography>...</typography>    <!-- optional -->
  <components>...</components>    <!-- optional, per-component overrides -->
  <assets>...</assets>            <!-- optional -->
</theme>
```

Rules that apply everywhere:

- Colors are `#RRGGBB` or `#AARRGGBB` (alpha first). No named colors.
- Dimensions are numbers in dp (density-independent pixels), e.g. `16`,
  `12.5`. No `px`, no percentages, except where a field says otherwise.
- Unknown elements and attributes are ignored, so newer themes still load
  in older app versions; missing optional values fall back to the built-in
  Amber Night theme.
- Every value is clamped to a sane range on load (for example corner radius
  0–40 dp, button size 40–96 dp). A theme cannot make controls untappable.

## 3. Metadata

```xml
<meta>
  <id>com.example.amber-night</id>
  <name>Amber Night</name>
  <author>Your name</author>
  <version>1.0.0</version>
  <minAppVersion>0.1.0</minAppVersion>
  <description>Dark ink-blue with an amber accent and a waveform motif.</description>
  <license>CC-BY-4.0</license>
  <variant>dark</variant>   <!-- dark | light -->
</meta>
```

- `id` is a reverse-domain style string, unique per theme. Updating a theme
  keeps the same `id` and bumps `version`.
- `variant` tells the app whether to use light or dark system bars and
  dialog defaults. It must match your background: a `light` theme with a
  near-black background will look broken in system UI.

## 4. Color tokens

These tokens are required. Every screen is painted from them, so a theme
that only sets colors already re-skins the whole app.

| Token | Used for |
|---|---|
| `background` | Screen background (under optional background art) |
| `backgroundElevated` | Sheets, dialogs, floating navigation |
| `surface` | Cards, list rows, search field |
| `surfaceVariant` | Pressed/selected rows, chip background |
| `outline` | Hairline borders, dividers |
| `textPrimary` | Titles, track names |
| `textSecondary` | Artists, counts, hints |
| `textDisabled` | Disabled labels and icons |
| `accent` | Play button, active chip, links, favorite heart |
| `onAccent` | Icon/text drawn on top of `accent` |
| `accentSoft` | Accent at low emphasis: selected chip fill, badges |
| `success` | Downloaded, available offline |
| `warning` | Cache almost full, expiring items |
| `error` | Errors, destructive actions |
| `seekPlayed` | Seek bar: already played part |
| `seekBuffered` | Seek bar: downloaded ahead, not yet played |
| `seekRemaining` | Seek bar: not downloaded yet |
| `waveform` | Waveform bars in the player and mini player |
| `scrim` | Dim layer behind dialogs and sheets (use alpha) |

Example:

```xml
<colors>
  <background>#0B1424</background>
  <backgroundElevated>#12203A</backgroundElevated>
  <surface>#16263F</surface>
  <surfaceVariant>#1E3355</surfaceVariant>
  <outline>#2A4066</outline>
  <textPrimary>#EEF2FF</textPrimary>
  <textSecondary>#A9B7D4</textSecondary>
  <textDisabled>#5E6E8C</textDisabled>
  <accent>#F59E0B</accent>
  <onAccent>#1A1205</onAccent>
  <accentSoft>#3A2A10</accentSoft>
  <success>#34D399</success>
  <warning>#FBBF24</warning>
  <error>#F87171</error>
  <seekPlayed>#F59E0B</seekPlayed>
  <seekBuffered>#8FA3C4</seekBuffered>
  <seekRemaining>#33455F</seekRemaining>
  <waveform>#FBBF24</waveform>
  <scrim>#99040A16</scrim>
</colors>
```

The three seek colors must stay distinguishable: played, buffered and
remaining are information, not decoration. The validator warns when
`seekBuffered` and `seekRemaining` are too close.

## 5. Gradients

Optional. A gradient can replace a flat color for the background, the play
button and the cover placeholder.

```xml
<gradients>
  <gradient name="background" angle="180">
    <stop offset="0" color="#0D1830"/>
    <stop offset="1" color="#081020"/>
  </gradient>
  <gradient name="playButton" angle="135">
    <stop offset="0" color="#FBBF24"/>
    <stop offset="1" color="#F59E0B"/>
  </gradient>
</gradients>
```

- `angle` is degrees, 0 = left to right, 90 = top to bottom.
- 2–4 stops, `offset` between 0 and 1, ascending.
- If `background` gradient exists it wins over the flat `background` color;
  background art (section 8) is drawn above both.

## 6. Dimensions and shape

```xml
<dimensions>
  <cornerRadiusCard>20</cornerRadiusCard>
  <cornerRadiusCover>20</cornerRadiusCover>
  <cornerRadiusChip>999</cornerRadiusChip>   <!-- 999 = pill -->
  <cornerRadiusButton>999</cornerRadiusButton>
  <screenPadding>16</screenPadding>
  <cardPadding>14</cardPadding>
  <rowHeight>64</rowHeight>
  <coverSize>280</coverSize>
  <playButtonSize>68</playButtonSize>
  <iconButtonSize>48</iconButtonSize>
  <miniPlayerHeight>64</miniPlayerHeight>
  <navHeight>64</navHeight>
  <seekBarHeight>6</seekBarHeight>
  <seekThumbSize>16</seekThumbSize>
  <waveformBarWidth>4</waveformBarWidth>
  <waveformBarGap>3</waveformBarGap>
  <borderWidth>1</borderWidth>
</dimensions>
```

Hard rules the app enforces regardless of theme values:

- Touch targets are never smaller than 48 dp, even if the drawn button is
  smaller. `iconButtonSize` below 48 only shrinks the artwork.
- `rowHeight` is clamped to 56–88 dp so long titles in other languages
  still fit. Remember English is the main language, but Ukrainian, Russian
  and Polish strings are often longer — leave room.
- Text sizes are not themeable below the system accessibility scale; the
  theme sets relative scale only (section 10).

## 7. Buttons and components

This is where a theme gets its character. Each component accepts a shape,
fill, stroke, icon tint and per-state overrides. States are `default`,
`pressed`, `selected`, `disabled` and, for the play button, `playing`.

```xml
<components>
  <playButton>
    <shape>circle</shape>            <!-- circle | rounded | squircle -->
    <fill ref="gradient:playButton"/> <!-- or a color: #F59E0B or token:accent -->
    <stroke width="0" color="#00000000"/>
    <iconTint ref="token:onAccent"/>
    <elevation>6</elevation>
    <state name="pressed">
      <scale>0.96</scale>
      <fill>#D97706</fill>
    </state>
    <state name="disabled">
      <fill ref="token:surfaceVariant"/>
      <iconTint ref="token:textDisabled"/>
    </state>
  </playButton>

  <iconButton>
    <shape>circle</shape>
    <fill>#00000000</fill>
    <iconTint ref="token:textPrimary"/>
    <state name="pressed"><fill ref="token:surfaceVariant"/></state>
    <state name="selected"><iconTint ref="token:accent"/></state>
    <state name="disabled"><iconTint ref="token:textDisabled"/></state>
  </iconButton>

  <chip>
    <fill ref="token:surface"/>
    <textColor ref="token:textSecondary"/>
    <stroke width="1" color="#2A4066"/>
    <state name="selected">
      <fill ref="token:accent"/>
      <textColor ref="token:onAccent"/>
      <stroke width="0" color="#00000000"/>
    </state>
  </chip>

  <card>
    <fill ref="token:surface"/>
    <stroke width="1" color="#22365A"/>
    <elevation>0</elevation>
    <state name="pressed"><fill ref="token:surfaceVariant"/></state>
  </card>

  <bottomNav>
    <fill ref="token:backgroundElevated"/>
    <iconTint ref="token:textSecondary"/>
    <labelColor ref="token:textSecondary"/>
    <state name="selected">
      <iconTint ref="token:accent"/>
      <labelColor ref="token:textPrimary"/>
      <indicator ref="token:accentSoft"/>
    </state>
  </bottomNav>

  <miniPlayer>
    <fill ref="token:backgroundElevated"/>
    <progressColor ref="token:accent"/>
    <progressTrackColor ref="token:seekRemaining"/>
  </miniPlayer>

  <seekBar>
    <playedColor ref="token:seekPlayed"/>
    <bufferedColor ref="token:seekBuffered"/>
    <remainingColor ref="token:seekRemaining"/>
    <thumbColor ref="token:accent"/>
    <thumbStroke width="2" color="#0B1424"/>
    <bufferedLabelColor ref="token:textSecondary"/>
  </seekBar>

  <waveform>
    <barColor ref="token:waveform"/>
    <playedBarColor ref="token:accent"/>
    <barCornerRadius>2</barCornerRadius>
    <mirror>false</mirror>   <!-- true = bars grow both up and down -->
  </waveform>

  <switch>
    <trackOn ref="token:accent"/>
    <trackOff ref="token:surfaceVariant"/>
    <thumbOn ref="token:onAccent"/>
    <thumbOff ref="token:textSecondary"/>
  </switch>

  <slider>
    <activeColor ref="token:accent"/>
    <inactiveColor ref="token:seekRemaining"/>
    <thumbColor ref="token:accent"/>
  </slider>

  <dialog>
    <fill ref="token:backgroundElevated"/>
    <cornerRadius>24</cornerRadius>
  </dialog>

  <badge>
    <fill ref="token:accentSoft"/>
    <textColor ref="token:accent"/>
  </badge>
</components>
```

Value references: a literal `#RRGGBB`, `token:<name>` for a color token, or
`gradient:<name>` where a fill accepts gradients (play button, background,
cover placeholder). Anything else is rejected with the element name in the
error, in plain language.

What components cannot do: move, resize beyond the clamps in section 6,
hide labels, change icons' meaning (the heart is always favorite), or add
text. The notification and lock-screen controls use system styling with
your `accent` color only — Android does not allow themed notification
layouts, and pretending otherwise would be dishonest.

## 8. Background art and cover placeholder

```xml
<assets>
  <background file="assets/background.webp" dim="0.35" blur="0"/>
  <coverPlaceholder file="assets/cover-placeholder.webp"/>
  <preview file="preview.png"/>
</assets>
```

- `dim` (0–0.85) darkens art under text with a gradient scrim. Outside
  the player screen the app dims a little more, so lists stay readable.
- Art is center-cropped to the screen and decoded sampled to screen size.
  Keep the middle calm: lists and the mini player sit on top of it.
- `assets/background.webp` must be a real WebP, at most 2048x2048 and
  2 MB. A broken or missing file falls back to the themed gradient.
  Only the full zip pack carries background art; a theme.xml-only catalog
  fallback install keeps colors and particles without the picture.
- The cover placeholder replaces the generated wave/moon art when a track
  has no artwork. Square, at least 512x512.

## 9. Custom icons (vector XML)

Icons are Android-style vector drawables, 24x24 viewport, one or more paths.
Only `pathData`, `fillColor` and `fillAlpha` are read; strokes, gradients
and clip paths inside icons are ignored, and the app tints icons from the
component's `iconTint`, so draw them in a single flat color.

```xml
<!-- assets/icons/play.xml -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
  <path
      android:fillColor="#FFFFFF"
      android:pathData="M8,5v14l11,-7z"/>
</vector>
```

Recognized file names: `play`, `pause`, `next`, `previous`, `heart`,
`heart-filled`, `shuffle`, `repeat`, `repeat-one`, `queue`, `download`,
`downloaded`, `pin`, `search`, `close`, `more`, `settings`, `sources`,
`library`, `playlists`, `cache`, `support`. Missing icons fall back to the
built-in set one by one, so you can replace only the heart if you want.

Keep icons recognizable at 20 dp: bold shapes, no thin details, no text
inside icons. The favorite heart, download and pin states also differ by
fill, not only color, so color-blind users can tell them apart — keep that
property in custom art.

## 10. Typography

```xml
<typography>
  <displayFont file="assets/fonts/display.ttf"/>
  <bodyFont file="assets/fonts/body.ttf"/>
  <titleScale>1.0</titleScale>   <!-- 0.9–1.15 -->
  <bodyScale>1.0</bodyScale>     <!-- 0.9–1.1 -->
  <letterSpacingTitle>0</letterSpacingTitle>
</typography>
```

- Only bundle fonts you have the right to redistribute; put the font license
  in `LICENSE.txt`. Open fonts (OFL) are the safe choice.
- The font must cover Latin and Cyrillic. A display font without Cyrillic
  makes Ukrainian/Russian/Polish titles fall back mid-word, which looks
  broken. The validator checks glyph coverage for `A`, `a`, `А`, `а`, `ї`,
  `ł` and digits.
- Scales multiply the user's system font size; they never override it.

## 11. Light and dark variants in one pack

A pack may ship both variants; the app picks by system setting or the user's
choice in Appearance.

```xml
<theme schemaVersion="1">
  <meta>...</meta>
  <variant name="dark">  <colors>...</colors> <components>...</components> </variant>
  <variant name="light"> <colors>...</colors> <components>...</components> </variant>
</theme>
```

If only one variant exists it is used in both modes, and `meta/variant`
says which system-bar style to pair with it.

## 12. Accessibility checklist

- `textPrimary` on `background` and on `surface`: contrast at least 4.5:1.
- `textSecondary` on `background`: at least 3.5:1 (it carries real
  information: artists, counts, buffered position).
- `onAccent` on `accent`: at least 4.5:1 — it sits inside the play button
  and selected chips.
- Seek zones distinguishable without color vision: played is the most
  saturated, buffered mid, remaining darkest (or lightest in light themes).
- Do not encode state by color alone anywhere; the built-in icons already
  change shape/fill, keep custom icons that way.
- Test with system font size at maximum and with TalkBack: a theme must not
  clip labels or shrink targets.

The bundled validator checks the numeric parts of this list.

## 13. Validate before sharing

```bash
python3 tools/validate_theme.py themes/my-theme
python3 tools/validate_theme.py my-theme.zip
```

It checks: XML well-formedness, required tokens, color formats, contrast
ratios, seek-zone separation, asset existence and size limits, icon names,
font glyph coverage (when fontTools is available), and the security rules
from section 1. Fix errors, read warnings, then zip the folder contents
(not the folder itself) so `theme.xml` sits at the zip root.

## 14. Publishing

- Include `LICENSE.txt` naming the author of the art and fonts and the
  reuse terms. Do not bundle other players' skins or artwork: a theme pack
  with someone else's art will be removed from any catalog we run, and
  importing a file you made yourself is the supported path.
- Screenshots in the catalog must be real screenshots of the theme in the
  app, not renders.
- Bump `version` on every change; keep `id` stable so updates replace the
  old copy instead of duplicating it.
- Schema changes are additive: new optional tokens may appear in later app
  versions, old themes keep working with defaults filling the gaps.

## 15. Animation

Yes, themes can be animated. Animation is declarative, like everything else
in the pack: the theme names an effect and its parameters, the app renders
it. No code, no shaders, no video files in a theme.

```xml
<animations>
  <background type="gradientDrift" durationMs="12000" intensity="0.35"/>
  <waveform type="reactive" sensitivity="0.8" smoothing="0.6"/>
  <particles type="dust" count="24" speed="0.4" color="token:accent"/>
  <coverGlow type="breathing" durationMs="3200" intensity="0.5"/>
  <playButtonRing type="pulse" durationMs="1800" intensity="0.6"/>
  <seekThumb type="glow" intensity="0.5"/>
  <transitions type="fadeSlide" durationMs="240"/>
  <listEntrance type="stagger" durationMs="320" staggerMs="24"/>
</animations>
```

Available effects:

| Element | Types | What moves |
|---|---|---|
| `background` | `gradientDrift`, `aurora`, `none` | Background gradient slowly shifts hue/angle; aurora adds soft moving light bands |
| `waveform` | `reactive`, `idle`, `none` | Bars react to the music level; idle is a gentle sine when paused |
| `particles` | `dust`, `notes`, `stars`, `snow`, `petals`, `leaves`, `rain`, `bubbles`, `fireflies`, `embers`, `none` | Declarative particles over the background art, under content: snow falls and sways, petals/leaves tumble, rain streaks, bubbles/fireflies/embers rise, stars twinkle |
| `coverGlow` | `breathing`, `reactive`, `none` | Glow behind the cover art |
| `playButtonRing` | `pulse`, `none` | Ring expanding from the play button while playing |
| `seekThumb` | `glow`, `none` | Soft glow on the seek thumb while dragging |
| `transitions` | `fadeSlide`, `fade`, `none` | Screen-to-screen motion |
| `listEntrance` | `stagger`, `fade`, `none` | Rows appearing one after another |

Parameters and hard limits (the app clamps, the validator reports):

- `durationMs`: 120–20000. Ambient loops (background, glow, particles)
  should be slow: 3 s and longer. Fast loops look cheap and cost battery.
- `intensity`: 0–1. Above 0.8 the validator warns.
- `particles count`: at most 140 for `snow`/`rain`/`stars`, 80 for other types. `speed`: 0.1–1.
- `waveform sensitivity` and `smoothing`: 0–1.
- Nothing may flash more than 3 times per second (photosensitivity rule);
  pulse effects are fades, never strobes.
- Animated background art: an animated WebP may replace the static
  background (at most 30 fps, 120 frames, 4 MB). It pauses off-screen.
  Lottie files are not accepted in schema 1; the declarative effects above
  cover the same ground without a second runtime.

How the app runs animation, so themes stay cheap on mid-range phones
(the reference device is a Helio G95):

- Ambient animation runs only while the player screen is visible. In the
  background, with the screen off, or in the mini player, everything
  ambient stops; background playback itself is unaffected.
- Ambient effects render at 30 fps; direct manipulation (seek dragging,
  button press) at display rate.
- The waveform level comes from the app's own playback pipeline (RMS of the
  decoded audio), not the microphone. No extra permission, nothing recorded.
- A settings toggle "Theme animation" (on / reduced / off) and the system
  animator-duration scale are always respected. Reduced keeps transitions
  and the reactive waveform, shows background art with only a sparse static
  particle field, and drops drift and pulse. Off keeps art + gradient only. A theme cannot override the user's choice.
- Battery saver mode forces reduced. Themes must still look complete with
  animation off: the static frame is the design, motion is the garnish.

## 16. Downloading themes from GitHub (theme catalog)

Themes are distributed through a public GitHub repository, so nobody needs
our server and every pack is inspectable before download.

Repository layout:

```text
themes-catalog/
  index.json                 the catalog the app reads
  themes/
    amber-night/
      theme.xml
      preview.png
      LICENSE.txt
      assets/...
  tools/
    validate_theme.py        same validator as in the app repo
  .github/workflows/
    validate.yml             CI runs the validator on every pull request
```

Each theme folder is zipped by CI into a release asset
(`amber-night-1.0.0.zip`), and `index.json` lists what the app may offer:

```json
{
  "schemaVersion": 1,
  "themes": [
    {
      "id": "example.amber-night",
      "name": "Amber Night",
      "author": "Example",
      "version": "1.0.0",
      "minAppVersion": "0.1.0",
      "variant": "dark",
      "animated": true,
      "license": "CC-BY-4.0",
      "tags": ["dark", "amber", "waveform"],
      "previewUrl": "https://raw.githubusercontent.com/OWNER/REPO/main/themes/amber-night/preview.png",
      "downloadUrl": "https://github.com/OWNER/REPO/releases/download/themes-v1/amber-night-1.0.0.zip",
      "sha256": "<hex sha-256 of the zip>",
      "sizeBytes": 123456
    }
  ]
}
```

How the app uses it (Settings → Appearance → Theme catalog):

1. Fetch `index.json` over HTTPS from the catalog repository (raw file or
   GitHub Pages). Cache it; offline, the last cached catalog and all
   installed themes keep working. No account, no tracking parameters.
2. Show name, author, preview, size, license and an "animated" badge.
3. On download, fetch the zip, verify its SHA-256 against `index.json`,
   then run exactly the same validation as for a manually imported pack
   (section 1 limits, XML safety, contrast). A hash mismatch or a failed
   check means the pack is discarded with a plain-language error.
4. Updates: when `index.json` carries a newer `version` for an installed
   `id`, the catalog offers an update. Nothing updates silently.
5. Removal is one tap and never touches playlists or settings.

Submitting a theme is a pull request adding the folder under `themes/`:
CI runs the validator, a maintainer checks the license file and that the
preview is a real screenshot, then merges. Because a theme contains no
code and cannot change texts, login wording or donation addresses
(section 1), the review surface stays small — but the hash pinning above
still applies, so what was reviewed is what users download.

The app itself is distributed the same way: APK in GitHub Releases with a
`SHA256SUMS` file, English README, and an `AGENTS.md` with install
instructions for AI agents (check Android version and arm64 first, install
the release APK rather than building from source, never ask the user for
their Telegram code). In-app update checks, if enabled, only read the
latest release tag from GitHub and link to it; the app never downloads or
installs an APK by itself.

## 17. Widgets follow the theme

Home-screen widgets are themed by the same pack, with no extra work for
the theme author. The app renders each widget as a static snapshot from
the active theme's tokens:

| Widget part | Theme source |
| --- | --- |
| Widget background | `backgroundElevated`, or the `background` gradient rendered once as a bitmap |
| Inner cards / source cells | `surface`, `surfaceVariant`, `outline` |
| Title / secondary text | `textPrimary`, `textSecondary` |
| Play button | `playButton` component (shape, fill, icon tint) |
| Icon buttons, heart | `iconButton` tint; favorite uses `accent` |
| Progress line | `seekPlayed`, `seekBuffered`, `seekRemaining` |
| Corner radius | `cardRadius`, clamped to launcher limits |
| Cover placeholder | `assets/cover-placeholder.webp` |
| Badges ("+3 new") | `accentSoft` background, `accent` text |

What does not carry over, by Android's design: animations (section 15),
the reactive waveform, custom fonts, and pressed-state scaling. A widget
is a snapshot the launcher redraws on request, so the theme's static
frame is what shows — one more reason section 15 requires the static
frame to be a complete design.

Rules:

- By default every widget follows the app's active theme. Changing the
  theme in the app redraws all widgets immediately; downloading a theme
  from the catalog (section 16) themes the widgets as soon as it is
  applied, no separate widget pack exists.
- Each widget's configuration screen can pin a fixed theme instead
  ("follow app" is the default), so a light widget can sit next to a
  dark one. The pin stores the theme `id`; if that theme is removed,
  the widget falls back to the app theme and says so in its config.
- The theme picker shows a widget preview next to the player preview,
  rendered from the same tokens, so authors and users see the home
  screen result before applying.
- Contrast rules from section 12 apply unchanged; the validator already
  guarantees readable widget text for any valid theme.
