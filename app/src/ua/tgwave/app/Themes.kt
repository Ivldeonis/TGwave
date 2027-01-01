package ua.tgwave.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Skins/themes. Built-in themes plus user-imported zip packs in the format
 * from docs/THEME-AUTHORING.md (theme.xml color tokens + animations).
 * Applying a theme rewrites the [Th] tokens; screens are re-rendered.
 * This file deliberately avoids android.graphics so the parser/validator
 * can be host-tested in the sandbox.
 */
data class ThemeDef(
    val id: String,
    val name: String,
    val colors: Map<String, Int>,
    val animated: Boolean = false,
    val animType: String = "none", // gradientDrift | aurora | none
    val animIntensity: Float = 0.35f,
    val imported: Boolean = false,
    val particleType: String = "dust",
    val particleCount: Int = 26,
    val particleSpeed: Float = 0.4f,
    val backgroundPath: String = "",
    val backgroundDim: Float = 0.45f
) {
    fun color(token: String): Int = colors[token] ?: Themes.builtins[0].colors[token] ?: 0xFF000000.toInt()

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name)
        .put("animated", animated).put("animType", animType)
        .put("animIntensity", animIntensity.toDouble())
        .put("particleType", particleType).put("particleCount", particleCount)
        .put("particleSpeed", particleSpeed.toDouble())
        .put("backgroundPath", backgroundPath)
        .put("backgroundDim", backgroundDim.toDouble())
        .put("colors", JSONObject().also { o ->
            colors.forEach { (k, v) -> o.put(k, String.format("#%08X", v)) }
        })

    companion object {
        fun fromJson(o: JSONObject): ThemeDef? {
            val colorsObj = o.optJSONObject("colors") ?: return null
            val colors = mutableMapOf<String, Int>()
            for (token in Themes.requiredTokens) {
                val raw = colorsObj.optString(token)
                colors[token] = Themes.parseColor(raw) ?: return null
            }
            val id = o.optString("id").ifBlank { return null }
            return ThemeDef(
                id, o.optString("name").ifBlank { id }, colors,
                o.optBoolean("animated"), o.optString("animType", "none"),
                o.optDouble("animIntensity", 0.35).toFloat(), imported = true,
                particleType = o.optString("particleType", "dust"),
                particleCount = o.optInt("particleCount", 26),
                particleSpeed = o.optDouble("particleSpeed", 0.4).toFloat(),
                backgroundPath = o.optString("backgroundPath", ""),
                backgroundDim = o.optDouble("backgroundDim", 0.45).toFloat()
            )
        }
    }
}

enum class ThemeError {
    TOO_BIG, NOT_ZIP, NO_THEME_XML, XML_TOO_BIG, DOCTYPE, BAD_XML,
    MISSING_TOKEN, BAD_COLOR, CONTRAST, SEEK_ZONES, UNSAFE_ENTRY, BAD_META
}

class ThemeParseException(val error: ThemeError, val detail: String = "") : Exception(error.name)

object Themes {
    val requiredTokens = listOf(
        "background", "backgroundElevated", "surface", "surfaceVariant",
        "outline", "textPrimary", "textSecondary", "textDisabled",
        "accent", "onAccent", "accentSoft", "success", "warning", "error",
        "seekPlayed", "seekBuffered", "seekRemaining", "waveform", "scrim"
    )

    private fun theme(
        id: String, name: String, animated: Boolean, animType: String,
        vararg pairs: Pair<String, String>
    ): ThemeDef {
        val colors = pairs.associate { it.first to (parseColor(it.second) ?: 0) }
        return ThemeDef(id, name, colors, animated, animType)
    }

    val builtins: List<ThemeDef> = listOf(
        theme(
            "amber-night", "Amber Night", true, "gradientDrift",
            "background" to "#0B1424", "backgroundElevated" to "#12203A",
            "surface" to "#16263F", "surfaceVariant" to "#1E3355",
            "outline" to "#2A4066", "textPrimary" to "#EEF2FF",
            "textSecondary" to "#A9B7D4", "textDisabled" to "#5E6E8C",
            "accent" to "#F59E0B", "onAccent" to "#1A1205",
            "accentSoft" to "#3A2A10", "success" to "#34D399",
            "warning" to "#FBBF24", "error" to "#F87171",
            "seekPlayed" to "#F59E0B", "seekBuffered" to "#8FA3C4",
            "seekRemaining" to "#33455F", "waveform" to "#FBBF24",
            "scrim" to "#99040A16"
        ),
        theme(
            "deep-teal", "Deep Teal", true, "aurora",
            "background" to "#06202B", "backgroundElevated" to "#0A2E3D",
            "surface" to "#0E3A4A", "surfaceVariant" to "#155263",
            "outline" to "#1E6B7A", "textPrimary" to "#E6FFFA",
            "textSecondary" to "#A7D8D2", "textDisabled" to "#5F8A8A",
            "accent" to "#2DD4BF", "onAccent" to "#04211D",
            "accentSoft" to "#0B3B3A", "success" to "#34D399",
            "warning" to "#FBBF24", "error" to "#F87171",
            "seekPlayed" to "#2DD4BF", "seekBuffered" to "#7FC8BC",
            "seekRemaining" to "#1C4A55", "waveform" to "#5EEAD4",
            "scrim" to "#99031A20"
        ),
        theme(
            "violet-dusk", "Violet Dusk", true, "aurora",
            "background" to "#140E2E", "backgroundElevated" to "#1E1544",
            "surface" to "#281C58", "surfaceVariant" to "#35247A",
            "outline" to "#4B379E", "textPrimary" to "#F1EFFF",
            "textSecondary" to "#C4B9EC", "textDisabled" to "#7E72B8",
            "accent" to "#A78BFA", "onAccent" to "#1E1033",
            "accentSoft" to "#2E1F5C", "success" to "#34D399",
            "warning" to "#FBBF24", "error" to "#FB7185",
            "seekPlayed" to "#A78BFA", "seekBuffered" to "#B8A9E8",
            "seekRemaining" to "#3B2D6E", "waveform" to "#C4B5FD",
            "scrim" to "#990B0620"
        ),
        theme(
            "crimson-noir", "Crimson Noir", false, "none",
            "background" to "#160A0E", "backgroundElevated" to "#241016",
            "surface" to "#30161E", "surfaceVariant" to "#42202A",
            "outline" to "#5C2E3A", "textPrimary" to "#FFF1F2",
            "textSecondary" to "#E4B7BE", "textDisabled" to "#9A6B72",
            "accent" to "#FB7185", "onAccent" to "#2A0A10",
            "accentSoft" to "#3D1620", "success" to "#34D399",
            "warning" to "#FBBF24", "error" to "#F87171",
            "seekPlayed" to "#FB7185", "seekBuffered" to "#D89AA3",
            "seekRemaining" to "#4A2530", "waveform" to "#FDA4AF",
            "scrim" to "#9912070B"
        ),
        theme(
            "emerald-night", "Emerald Night", false, "none",
            "background" to "#071A12", "backgroundElevated" to "#0C2A1D",
            "surface" to "#123826", "surfaceVariant" to "#1A4D34",
            "outline" to "#256B47", "textPrimary" to "#ECFFF5",
            "textSecondary" to "#A9D8BE", "textDisabled" to "#63917A",
            "accent" to "#34D399", "onAccent" to "#04241A",
            "accentSoft" to "#0E3A28", "success" to "#4ADE80",
            "warning" to "#FBBF24", "error" to "#F87171",
            "seekPlayed" to "#34D399", "seekBuffered" to "#8FD0AE",
            "seekRemaining" to "#1E4D36", "waveform" to "#6EE7B7",
            "scrim" to "#9904100B"
        ),
        theme(
            "porcelain-light", "Porcelain Light", false, "none",
            "background" to "#F6F3EC", "backgroundElevated" to "#FFFFFF",
            "surface" to "#FFFFFF", "surfaceVariant" to "#ECE5D8",
            "outline" to "#D8CDB8", "textPrimary" to "#211A12",
            "textSecondary" to "#5C5346", "textDisabled" to "#9A8F7D",
            "accent" to "#B45309", "onAccent" to "#FFFFFF",
            "accentSoft" to "#FDE8C8", "success" to "#15803D",
            "warning" to "#B45309", "error" to "#DC2626",
            "seekPlayed" to "#B45309", "seekBuffered" to "#9C8B72",
            "seekRemaining" to "#D9CFBB", "waveform" to "#D97706",
            "scrim" to "#66211A12"
        )
    )

    var current: ThemeDef = builtins[0]
        private set

    fun all(): List<ThemeDef> = builtins + Store.importedThemes

    /** Apply the stored theme (or Amber Night fallback). Returns applied theme. */
    fun applyStored(): ThemeDef {
        val def = all().firstOrNull { it.id == Store.themeId } ?: builtins[0]
        apply(def)
        return def
    }

    fun apply(def: ThemeDef) {
        current = def
        Th.bg = def.color("background")
        Th.bgElevated = def.color("backgroundElevated")
        Th.surface = def.color("surface")
        Th.surfaceVariant = def.color("surfaceVariant")
        Th.outline = def.color("outline")
        Th.textPrimary = def.color("textPrimary")
        Th.textSecondary = def.color("textSecondary")
        Th.textDisabled = def.color("textDisabled")
        Th.accent = def.color("accent")
        Th.onAccent = def.color("onAccent")
        Th.accentSoft = def.color("accentSoft")
        Th.success = def.color("success")
        Th.warning = def.color("warning")
        Th.error = def.color("error")
        Th.seekPlayed = def.color("seekPlayed")
        Th.seekBuffered = def.color("seekBuffered")
        Th.seekRemaining = def.color("seekRemaining")
        Th.waveform = def.color("waveform")
        Th.scrim = def.color("scrim")
        Th.isLight = luminance(def.color("background")) > 0.5
    }

    fun parseColor(raw: String): Int? {
        val s = raw.trim()
        if (!Regex("^#(?:[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$").matches(s)) return null
        val hex = s.substring(1)
        val v = hex.toLong(16)
        return if (hex.length == 6) (0xFF000000L or v).toInt() else v.toInt()
    }

    fun luminance(color: Int): Double {
        fun ch(c: Int): Double {
            val x = c / 255.0
            return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch((color shr 16) and 0xFF) +
            0.7152 * ch((color shr 8) and 0xFF) +
            0.0722 * ch(color and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun colorDistance(a: Int, b: Int): Double {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
    }

    private const val MAX_ZIP = 8 * 1024 * 1024
    private const val MAX_XML = 256 * 1024
    private const val MAX_IMAGE = 2 * 1024 * 1024

    val particleTypes = setOf(
        "none", "dust", "notes", "stars", "snow", "petals", "leaves",
        "rain", "bubbles", "fireflies", "embers"
    )

    private fun validateWebp(data: ByteArray, name: String) {
        fun bad(): Nothing = throw ThemeParseException(ThemeError.UNSAFE_ENTRY, name)
        if (data.size < 30) bad()
        if (String(data, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(data, 8, 4, Charsets.US_ASCII) != "WEBP") bad()
        val kind = String(data, 12, 4, Charsets.US_ASCII)
        var width = 0; var height = 0
        fun le24(off: Int) = (data[off].toInt() and 0xFF) or
            ((data[off + 1].toInt() and 0xFF) shl 8) or
            ((data[off + 2].toInt() and 0xFF) shl 16)
        when (kind) {
            "VP8X" -> { width = le24(24) + 1; height = le24(27) + 1 }
            "VP8L" -> {
                if (data.size < 25) bad()
                val bits = (data[21].toInt() and 0xFF) or
                    ((data[22].toInt() and 0xFF) shl 8) or
                    ((data[23].toInt() and 0xFF) shl 16) or
                    ((data[24].toInt() and 0xFF) shl 24)
                width = (bits and 0x3FFF) + 1
                height = ((bits shr 14) and 0x3FFF) + 1
            }
            "VP8 " -> {
                if (data.size < 30) bad()
                width = ((data[26].toInt() and 0xFF) or
                    ((data[27].toInt() and 0x3F) shl 8))
                height = ((data[28].toInt() and 0xFF) or
                    ((data[29].toInt() and 0x3F) shl 8))
            }
            else -> bad()
        }
        if (width !in 1..2048 || height !in 1..2048) bad()
    }
    private val forbiddenExt = listOf(
        ".zip", ".apk", ".dex", ".so", ".jar", ".sh", ".exe", ".bat", ".dll"
    )

    /**
     * Parse and validate an imported theme zip per THEME-AUTHORING.md:
     * size limits, no DOCTYPE/entities, no unsafe/nested/executable entries,
     * required tokens, color formats, contrast, seek-zone separation.
     * Throws [ThemeParseException] with a localizable error code.
     */
    fun parseZip(bytes: ByteArray): ThemeDef {
        if (bytes.size > MAX_ZIP) throw ThemeParseException(ThemeError.TOO_BIG)
        var xml: ByteArray? = null
        var background: ByteArray? = null
        var sawEntry = false
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    sawEntry = true
                    val name = entry.name.replace('\\', '/')
                    if (name.startsWith("/") || name.split('/').contains("..")) {
                        throw ThemeParseException(ThemeError.UNSAFE_ENTRY, name)
                    }
                    val lower = name.lowercase()
                    val isThemeXml = lower == "theme.xml" ||
                        (lower.endsWith("/theme.xml") && lower.count { it == '/' } == 1)
                    if (!entry.isDirectory && forbiddenExt.any { lower.endsWith(it) }) {
                        throw ThemeParseException(ThemeError.UNSAFE_ENTRY, name)
                    }
                    val isBackground = lower == "assets/background.webp" ||
                        (lower.endsWith("/assets/background.webp") && lower.count { it == '/' } == 2)
                    if (!entry.isDirectory && (lower.endsWith(".webp") || lower.endsWith(".png") ||
                            lower.endsWith(".jpg") || lower.endsWith(".jpeg"))) {
                        val data = zip.readBytes()
                        if (data.size > MAX_IMAGE) {
                            throw ThemeParseException(ThemeError.TOO_BIG, name)
                        }
                        if (isBackground) {
                            validateWebp(data, name)
                            background = data
                        }
                    } else if (isThemeXml && !entry.isDirectory) {
                        val data = zip.readBytes()
                        if (data.size > MAX_XML) throw ThemeParseException(ThemeError.XML_TOO_BIG)
                        xml = data
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: ThemeParseException) {
            throw e
        } catch (e: Throwable) {
            throw ThemeParseException(ThemeError.NOT_ZIP)
        }
        if (!sawEntry) throw ThemeParseException(ThemeError.NOT_ZIP)
        val xmlBytes = xml ?: throw ThemeParseException(ThemeError.NO_THEME_XML)
        val def = parseXml(String(xmlBytes, Charsets.UTF_8), background != null)
        val bg = background ?: return def
        val path = Store.saveThemeBackground(def.id, bg)
        return if (path.isBlank()) def else def.copy(backgroundPath = path)
    }

    fun parseXml(xml: String, hasBackground: Boolean = false): ThemeDef {
        val upper = xml.uppercase()
        if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) {
            throw ThemeParseException(ThemeError.DOCTYPE)
        }
        if (!Regex("<theme[\\s>]").containsMatchIn(xml) || !xml.contains("</theme>")) {
            throw ThemeParseException(ThemeError.BAD_XML)
        }
        fun tagText(parent: String, tag: String): String? {
            val block = Regex(
                "<$parent(?:\\s[^>]*)?>(.*?)</$parent>",
                setOf(RegexOption.DOT_MATCHES_ALL)
            ).find(xml)?.groupValues?.get(1) ?: return null
            return Regex(
                "<$tag(?:\\s[^>]*)?>(.*?)</$tag>",
                setOf(RegexOption.DOT_MATCHES_ALL)
            ).find(block)?.groupValues?.get(1)?.trim()
                ?.replace("&amp;", "&")?.replace("&lt;", "<")?.replace("&gt;", ">")
        }
        val id = tagText("meta", "id")?.takeIf { it.isNotBlank() }
            ?: throw ThemeParseException(ThemeError.BAD_META, "id")
        val name = tagText("meta", "name")?.takeIf { it.isNotBlank() }
            ?: throw ThemeParseException(ThemeError.BAD_META, "name")
        val variant = tagText("meta", "variant")
        if (variant != null && variant !in listOf("dark", "light")) {
            throw ThemeParseException(ThemeError.BAD_META, "variant")
        }

        val colorsBlock = Regex(
            "<colors(?:\\s[^>]*)?>(.*?)</colors>",
            setOf(RegexOption.DOT_MATCHES_ALL)
        ).find(xml)?.groupValues?.get(1)
            ?: throw ThemeParseException(ThemeError.MISSING_TOKEN, "colors")
        val colors = mutableMapOf<String, Int>()
        for (token in requiredTokens) {
            val raw = Regex("<$token(?:\\s[^>]*)?>(.*?)</$token>", RegexOption.DOT_MATCHES_ALL)
                .find(colorsBlock)?.groupValues?.get(1)?.trim()
                ?: throw ThemeParseException(ThemeError.MISSING_TOKEN, token)
            colors[token] = parseColor(raw)
                ?: throw ThemeParseException(ThemeError.BAD_COLOR, token)
        }

        fun need(fg: String, bg: String, ratio: Double) {
            if (contrast(colors.getValue(fg), colors.getValue(bg)) < ratio) {
                throw ThemeParseException(ThemeError.CONTRAST, "$fg/$bg")
            }
        }
        need("textPrimary", "background", 4.5)
        need("textPrimary", "surface", 4.5)
        need("textSecondary", "background", 3.5)
        need("onAccent", "accent", 4.5)
        if (colorDistance(colors.getValue("seekBuffered"), colors.getValue("seekRemaining")) < 45 ||
            colorDistance(colors.getValue("seekPlayed"), colors.getValue("seekBuffered")) < 45
        ) {
            throw ThemeParseException(ThemeError.SEEK_ZONES)
        }

        // Assets (optional): background art. The file itself is extracted
        // and validated by parseZip; XML only declares it and its dim.
        var backgroundDim = 0.45f
        val assetsBlock = Regex(
            "<assets(?:\\s[^>]*)?>(.*?)</assets>",
            setOf(RegexOption.DOT_MATCHES_ALL)
        ).find(xml)?.groupValues?.get(1)
        if (assetsBlock != null) {
            val bgTag = Regex("<background\\s+([^>]*)/?>").find(assetsBlock)?.groupValues?.get(1)
            if (bgTag != null) {
                fun attr(n: String) = Regex("$n\\s*=\\s*\"([^\"]*)\"")
                    .find(bgTag)?.groupValues?.get(1)
                val file = attr("file")
                if (file != null && file != "assets/background.webp") {
                    throw ThemeParseException(ThemeError.UNSAFE_ENTRY, file)
                }
                if (file != null && !hasBackground) {
                    // theme.xml-only catalog fallback: keep colors/particles,
                    // background art arrives with the full zip pack.
                    Logg.log("Theme $id declares background art; xml-only install has none")
                }
                attr("dim")?.toFloatOrNull()?.let { backgroundDim = it.coerceIn(0f, 0.85f) }
            }
        }

        // Animations (optional): background drift/aurora, particles and
        // the reactive waveform. Unknown types are ignored, never fatal.
        var animType = "none"
        var intensity = 0.35f
        var particleType = "dust"
        var particleCount = 26
        var particleSpeed = 0.4f
        val animBlock = Regex(
            "<animations(?:\\s[^>]*)?>(.*?)</animations>",
            setOf(RegexOption.DOT_MATCHES_ALL)
        ).find(xml)?.groupValues?.get(1)
        if (animBlock != null) {
            fun tagAttrs(tag: String) =
                Regex("<$tag\\s+([^>]*)/?>").find(animBlock)?.groupValues?.get(1)
            fun attr(attrs: String?, n: String) = attrs?.let {
                Regex("$n\\s*=\\s*\"([^\"]*)\"").find(it)?.groupValues?.get(1)
            }
            val bgTag = tagAttrs("background")
            if (bgTag != null) {
                val type = attr(bgTag, "type")
                if (type in listOf("gradientDrift", "aurora")) animType = type!!
                attr(bgTag, "intensity")?.toFloatOrNull()
                    ?.let { intensity = it.coerceIn(0f, 1f) }
            }
            val pTag = tagAttrs("particles")
            if (pTag != null) {
                val type = attr(pTag, "type")
                if (type in particleTypes) particleType = type!!
                val maxCount = if (particleType in setOf("snow", "rain", "stars")) 140 else 80
                attr(pTag, "count")?.toIntOrNull()
                    ?.let { particleCount = it.coerceIn(0, maxCount) }
                attr(pTag, "speed")?.toFloatOrNull()
                    ?.let { particleSpeed = it.coerceIn(0.1f, 1f) }
            }
        }
        return ThemeDef(
            id = if (id.startsWith("imported.")) id else "imported.$id",
            name = name,
            colors = colors,
            animated = animType != "none" || particleType != "none",
            animType = animType,
            animIntensity = intensity,
            imported = true,
            particleType = particleType,
            particleCount = particleCount,
            particleSpeed = particleSpeed,
            backgroundDim = backgroundDim
        )
    }

    fun importedToJson(list: List<ThemeDef>): JSONArray =
        JSONArray().also { a -> list.forEach { a.put(it.toJson()) } }
}
