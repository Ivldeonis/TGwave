#!/usr/bin/env python3
"""Validate a player theme pack (folder or .zip).

Checks the rules from docs/THEME-AUTHORING.md: XML safety, required color
tokens, color formats, contrast ratios, seek-zone separation, asset
existence and size limits, icon names.
Exit code 0 = ok (warnings allowed), 1 = errors found.
"""
import math
import os
import re
import sys
import zipfile
import xml.etree.ElementTree as ET

REQUIRED_COLORS = [
    "background", "backgroundElevated", "surface", "surfaceVariant",
    "outline", "textPrimary", "textSecondary", "textDisabled",
    "accent", "onAccent", "accentSoft", "success", "warning", "error",
    "seekPlayed", "seekBuffered", "seekRemaining", "waveform", "scrim",
]
KNOWN_ICONS = {
    "play", "pause", "next", "previous", "heart", "heart-filled",
    "shuffle", "repeat", "repeat-one", "queue", "download", "downloaded",
    "pin", "search", "close", "more", "settings", "sources", "library",
    "playlists", "cache", "support",
}
COLOR_RE = re.compile(r"^#(?:[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")
MAX_ZIP = 8 * 1024 * 1024
MAX_XML = 256 * 1024
MAX_IMAGE = 2 * 1024 * 1024
MAX_FONT = 1536 * 1024

errors, warnings = [], []


def err(msg):
    errors.append(msg)


def warn(msg):
    warnings.append(msg)


def read_pack(path):
    """Return {relative_path: bytes} for a folder or zip."""
    files = {}
    if os.path.isdir(path):
        for root, _dirs, names in os.walk(path):
            for name in names:
                full = os.path.join(root, name)
                rel = os.path.relpath(full, path).replace(os.sep, "/")
                with open(full, "rb") as fh:
                    files[rel] = fh.read()
    elif zipfile.is_zipfile(path):
        if os.path.getsize(path) > MAX_ZIP:
            err(f"zip is larger than {MAX_ZIP // 1024 // 1024} MB")
        with zipfile.ZipFile(path) as zf:
            for info in zf.infolist():
                name = info.filename
                if name.endswith("/"):
                    continue
                if name.startswith("/") or ".." in name.split("/"):
                    err(f"unsafe path in zip: {name}")
                    continue
                files[name] = zf.read(name)
    else:
        err(f"not a folder or zip: {path}")
    return files


def parse_color(value):
    """#RRGGBB or #AARRGGBB -> (r, g, b) 0-255, ignoring alpha."""
    h = value[1:]
    if len(h) == 8:
        h = h[2:]
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def luminance(rgb):
    def channel(c):
        c = c / 255.0
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = (channel(c) for c in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = luminance(a), luminance(b)
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)


def color_distance(a, b):
    return math.sqrt(sum((x - y) ** 2 for x, y in zip(a, b)))


def check_colors(colors_el, where):
    values = {}
    if colors_el is None:
        err(f"{where}: missing <colors>")
        return values
    for token in REQUIRED_COLORS:
        el = colors_el.find(token)
        if el is None or not (el.text or "").strip():
            err(f"{where}: missing required color token <{token}>")
            continue
        text = el.text.strip()
        if not COLOR_RE.match(text):
            err(f"{where}: <{token}> is not #RRGGBB/#AARRGGBB: {text!r}")
            continue
        values[token] = parse_color(text)
    for el in colors_el:
        if el.tag not in REQUIRED_COLORS:
            warn(f"{where}: unknown color token <{el.tag}> (ignored by the app)")

    def need(fg, bg, ratio, label):
        if fg in values and bg in values:
            got = contrast(values[fg], values[bg])
            if got < ratio:
                err(f"{where}: contrast {label} is {got:.2f}:1, need >= {ratio}:1")

    need("textPrimary", "background", 4.5, "textPrimary/background")
    need("textPrimary", "surface", 4.5, "textPrimary/surface")
    need("textSecondary", "background", 3.5, "textSecondary/background")
    need("onAccent", "accent", 4.5, "onAccent/accent")

    if "seekBuffered" in values and "seekRemaining" in values:
        d = color_distance(values["seekBuffered"], values["seekRemaining"])
        if d < 60:
            warn(f"{where}: seekBuffered and seekRemaining are hard to tell "
                 f"apart (distance {d:.0f}); buffered zone may be invisible")
    if "seekPlayed" in values and "seekBuffered" in values:
        d = color_distance(values["seekPlayed"], values["seekBuffered"])
        if d < 60:
            warn(f"{where}: seekPlayed and seekBuffered are hard to tell apart "
                 f"(distance {d:.0f})")
    return values


def check_refs(root, color_tokens, gradient_names):
    for el in root.iter():
        ref = el.get("ref")
        if not ref:
            continue
        if ref.startswith("token:"):
            if ref[6:] not in color_tokens:
                err(f"<{el.tag}> references unknown token {ref!r}")
        elif ref.startswith("gradient:"):
            if ref[9:] not in gradient_names:
                err(f"<{el.tag}> references unknown gradient {ref!r}")
        else:
            err(f"<{el.tag}> has unsupported ref {ref!r} "
                "(use token:name or gradient:name)")


ANIMATION_TYPES = {
    "background": {"gradientDrift", "aurora", "none"},
    "waveform": {"reactive", "idle", "none"},
    "particles": {"dust", "notes", "stars", "snow", "petals", "leaves",
                  "rain", "bubbles", "fireflies", "embers", "none"},
    "coverGlow": {"breathing", "reactive", "none"},
    "playButtonRing": {"pulse", "none"},
    "seekThumb": {"glow", "none"},
    "transitions": {"fadeSlide", "fade", "none"},
    "listEntrance": {"stagger", "fade", "none"},
}


def check_animations(root):
    animations = root.find("animations")
    if animations is None:
        return
    for el in animations:
        if el.tag not in ANIMATION_TYPES:
            warn(f"<animations>: unknown effect <{el.tag}> (ignored by the app)")
            continue
        kind = el.get("type", "")
        if kind not in ANIMATION_TYPES[el.tag]:
            err(f"<animations><{el.tag}>: unknown type {kind!r}, "
                f"expected one of {sorted(ANIMATION_TYPES[el.tag])}")
        for attr, lo, hi in (("durationMs", 120, 20000),
                             ("staggerMs", 0, 200),
                             ("intensity", 0, 1),
                             ("sensitivity", 0, 1),
                             ("smoothing", 0, 1),
                             ("speed", 0.1, 1)):
            raw = el.get(attr)
            if raw is None:
                continue
            try:
                value = float(raw)
            except ValueError:
                err(f"<animations><{el.tag}>: {attr}={raw!r} is not a number")
                continue
            if not lo <= value <= hi:
                err(f"<animations><{el.tag}>: {attr}={value} outside {lo}-{hi}")
            if attr == "intensity" and value > 0.8:
                warn(f"<animations><{el.tag}>: intensity {value} is very strong")
            if attr == "durationMs" and el.tag in ("background", "coverGlow",
                                                   "particles") and value < 3000:
                warn(f"<animations><{el.tag}>: ambient loop under 3 s "
                     "looks cheap and costs battery")
        count = el.get("count")
        if count is not None:
            try:
                limit = 140 if el.get("type") in ("snow", "rain", "stars") else 80
                if int(count) > limit:
                    err(f"<animations><{el.tag}>: count {count} over the {limit} limit")
            except ValueError:
                err(f"<animations><{el.tag}>: count={count!r} is not a number")


def main():
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    files = read_pack(sys.argv[1])
    if "theme.xml" not in files:
        err("theme.xml not found at pack root")
        report()
        return 1
    raw = files["theme.xml"]
    if len(raw) > MAX_XML:
        err(f"theme.xml is larger than {MAX_XML // 1024} KB")
    if b"<!DOCTYPE" in raw or b"<!ENTITY" in raw:
        err("theme.xml contains DOCTYPE/ENTITY, which is forbidden")
        report()
        return 1
    try:
        root = ET.fromstring(raw.decode("utf-8"))
    except Exception as exc:  # noqa: BLE001 - report any parse failure plainly
        err(f"theme.xml is not well-formed XML: {exc}")
        report()
        return 1
    if root.tag != "theme":
        err(f"root element must be <theme>, got <{root.tag}>")

    meta = root.find("meta")
    if meta is None:
        err("missing <meta>")
    else:
        for field in ("id", "name", "author", "version", "variant"):
            el = meta.find(field)
            if el is None or not (el.text or "").strip():
                err(f"<meta> is missing <{field}>")
        variant_el = meta.find("variant")
        if variant_el is not None and (variant_el.text or "").strip() not in ("dark", "light"):
            err("<meta><variant> must be 'dark' or 'light'")

    gradient_names = set()
    gradients = root.find("gradients")
    if gradients is not None:
        for grad in gradients.findall("gradient"):
            name = grad.get("name")
            if not name:
                err("<gradient> without name")
                continue
            gradient_names.add(name)
            stops = grad.findall("stop")
            if not 2 <= len(stops) <= 4:
                err(f"gradient {name!r}: needs 2-4 stops, has {len(stops)}")
            for stop in stops:
                color = stop.get("color", "")
                if not COLOR_RE.match(color):
                    err(f"gradient {name!r}: bad stop color {color!r}")

    variants = root.findall("variant")
    if variants:
        all_tokens = set()
        for var in variants:
            name = var.get("name", "?")
            values = check_colors(var.find("colors"), f"variant {name}")
            all_tokens.update(values)
        check_refs(root, all_tokens, gradient_names)
    else:
        values = check_colors(root.find("colors"), "theme")
        check_refs(root, set(values), gradient_names)

    check_animations(root)

    # Assets referenced from XML must exist; sizes and kinds are limited.
    for el in root.iter():
        file_attr = el.get("file")
        if file_attr:
            if file_attr not in files:
                err(f"<{el.tag}> references missing file {file_attr!r}")
    for name, data in files.items():
        lower = name.lower()
        if lower.endswith((".webp", ".png")) and len(data) > MAX_IMAGE:
            err(f"{name}: image larger than {MAX_IMAGE // 1024 // 1024} MB")
        if lower.endswith((".ttf", ".otf")) and len(data) > MAX_FONT:
            err(f"{name}: font larger than {MAX_FONT // 1024} KB")
        if lower.endswith((".jpg", ".jpeg", ".gif", ".bmp")):
            warn(f"{name}: only WebP/PNG images are loaded; convert it")
        if name.startswith("assets/icons/") and lower.endswith(".xml"):
            icon = os.path.basename(name)[:-4]
            if icon not in KNOWN_ICONS:
                warn(f"{name}: unknown icon name {icon!r} (ignored by the app)")
            if b"<!DOCTYPE" in data:
                err(f"{name}: DOCTYPE is forbidden in icons")
            try:
                ET.fromstring(data.decode("utf-8"))
            except Exception as exc:  # noqa: BLE001
                err(f"{name}: not well-formed XML: {exc}")

    if "LICENSE.txt" not in files:
        warn("no LICENSE.txt: required before publishing, so users know "
             "who made the art and fonts")
    if "preview.png" not in files and "preview.webp" not in files and "preview.svg" not in files:
        warn("no preview image: the theme picker will show a generated preview")
    bg = files.get("assets/background.webp")
    if bg is not None:
        if len(bg) < 30 or bg[:4] != b"RIFF" or bg[8:12] != b"WEBP":
            err("assets/background.webp is not a WebP file")
        else:
            kind = bg[12:16]
            width = height = 0
            if kind == b"VP8X" and len(bg) >= 30:
                width = int.from_bytes(bg[24:27], "little") + 1
                height = int.from_bytes(bg[27:30], "little") + 1
            elif kind == b"VP8L" and len(bg) >= 25:
                bits = int.from_bytes(bg[21:25], "little")
                width = (bits & 0x3FFF) + 1
                height = ((bits >> 14) & 0x3FFF) + 1
            elif kind == b"VP8 " and len(bg) >= 30:
                width = bg[26] | ((bg[27] & 0x3F) << 8)
                height = bg[28] | ((bg[29] & 0x3F) << 8)
            if not (1 <= width <= 2048 and 1 <= height <= 2048):
                err(f"assets/background.webp dimensions {width}x{height} outside 1..2048")

    report()
    return 1 if errors else 0


def report():
    for msg in warnings:
        print(f"warning: {msg}")
    for msg in errors:
        print(f"error: {msg}")
    if errors:
        print(f"FAILED: {len(errors)} error(s), {len(warnings)} warning(s)")
    else:
        print(f"OK: theme is valid ({len(warnings)} warning(s))")


if __name__ == "__main__":
    sys.exit(main())
