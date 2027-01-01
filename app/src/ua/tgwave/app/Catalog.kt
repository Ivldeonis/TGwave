package ua.tgwave.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Theme catalog from GitHub (v0.4). Only plain GETs to raw.githubusercontent /
 * github.com, no tracking, no account. The index lists themes with a
 * download URL (theme.xml or zip pack) and its SHA-256; install verifies
 * the hash and runs the same validation as manual import.
 */
object ThemeCatalog {
    const val INDEX_URL =
        "https://raw.githubusercontent.com/Ivldeonis/TGwave/main/themes/catalog/index.json"

    data class Entry(
        val id: String,
        val name: String,
        val author: String,
        val version: String,
        val animated: Boolean,
        val license: String,
        val sizeBytes: Long,
        val downloadUrl: String,
        val sha256: String,
        val colors: Map<String, Int>
    )

    sealed class Result {
        data class Ok(val entries: List<Entry>) : Result()
        data class Err(val message: String) : Result()
    }

    private fun get(url: String, maxBytes: Int): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000
        conn.readTimeout = 20000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "TGWave/0.4")
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP " + conn.responseCode)
            }
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16384)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) throw IllegalStateException("too big")
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /** Blocking; call from a background thread. */
    fun fetchIndex(): Result {
        return try {
            val bytes = get(INDEX_URL, 512 * 1024)
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            val arr = root.optJSONArray("themes")
                ?: return Result.Err("empty")
            val entries = mutableListOf<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val colors = mutableMapOf<String, Int>()
                val colorsObj = o.optJSONObject("colors")
                if (colorsObj != null) {
                    for (token in Themes.requiredTokens) {
                        Themes.parseColor(colorsObj.optString(token))
                            ?.let { colors[token] = it }
                    }
                }
                entries.add(
                    Entry(
                        id = o.optString("id"),
                        name = o.optString("name").ifBlank { o.optString("id") },
                        author = o.optString("author"),
                        version = o.optString("version"),
                        animated = o.optBoolean("animated"),
                        license = o.optString("license"),
                        sizeBytes = o.optLong("sizeBytes"),
                        downloadUrl = o.optString("downloadUrl"),
                        sha256 = o.optString("sha256").lowercase(),
                        colors = colors
                    )
                )
            }
            Logg.log("Theme catalog: ${entries.size} entries")
            Result.Ok(entries)
        } catch (e: Throwable) {
            Logg.log("Theme catalog fetch failed: ${e.message}")
            Result.Err(e.message ?: "network")
        }
    }

    /**
     * Download + verify + parse one catalog theme. Blocking; background thread.
     * Throws ThemeParseException for a bad pack, IllegalStateException for
     * network/hash problems.
     */
    fun install(entry: Entry): ThemeDef {
        if (!entry.downloadUrl.startsWith("https://")) {
            throw IllegalStateException("bad url")
        }
        val bytes = get(entry.downloadUrl, 8 * 1024 * 1024)
        if (entry.sha256.isNotEmpty() && sha256(bytes) != entry.sha256) {
            throw IllegalStateException("hash mismatch")
        }
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() &&
            bytes[1] == 'K'.code.toByte()
        return if (isZip) Themes.parseZip(bytes)
        else Themes.parseXml(String(bytes, Charsets.UTF_8))
    }
}
