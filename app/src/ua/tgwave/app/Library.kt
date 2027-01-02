package ua.tgwave.app

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Local metadata cache for source track lists (v0.6).
 *
 * A big room can hold ~3500 tracks. The list UI is virtualized, and this
 * cache lets it open instantly and jump to the bottom without re-walking
 * every SearchChatMessages page: one JSON file per source with track
 * metadata only (chat/topic/message ids, title, performer, duration, file
 * unique id, date, size). No audio, no covers, no minithumbnails on disk.
 * All IO is on a background thread; callbacks land on the main thread.
 */
object TrackCache {
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tgwave-trackcache").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    data class Cached(val tracks: List<Track>, val total: Int, val updatedAt: Long)

    private fun fileFor(source: Source): File {
        val dir = File(Store.filesDir, "trackcache").apply { mkdirs() }
        return File(dir, "${source.chatId}_${source.topicId}.json")
    }

    fun load(source: Source, cb: (Cached?) -> Unit) {
        io.execute {
            val result = try {
                val f = fileFor(source)
                if (!f.isFile) null else {
                    val root = JSONObject(f.readText())
                    val arr = root.optJSONArray("tracks") ?: JSONArray()
                    val tracks = ArrayList<Track>(arr.length())
                    for (i in 0 until arr.length()) {
                        val t = Track.fromJson(arr.getJSONObject(i))
                        if (t.messageId != 0L) tracks.add(t)
                    }
                    Cached(tracks, root.optInt("total", tracks.size), root.optLong("updatedAt"))
                }
            } catch (e: Throwable) {
                Logg.log("TrackCache load ${source.key} failed: ${e.message}")
                null
            }
            main.post { cb(result) }
        }
    }

    fun save(source: Source, tracks: List<Track>, total: Int) {
        val copy = tracks.toList()
        io.execute {
            try {
                val root = JSONObject()
                    .put("version", 1)
                    .put("sourceKey", source.key)
                    .put("total", total)
                    .put("updatedAt", System.currentTimeMillis())
                    .put("tracks", JSONArray().also { a ->
                        copy.forEach { a.put(it.copy(miniThumb = "").toJson()) }
                    })
                val f = fileFor(source)
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(root.toString())
                tmp.renameTo(f)
                Logg.log(
                    "TrackCache saved ${source.title}: ${copy.size} tracks, " +
                        "total $total, ${f.length() / 1024} KB"
                )
            } catch (e: Throwable) {
                Logg.log("TrackCache save ${source.key} failed: ${e.message}")
            }
        }
    }
}

/**
 * One-file backup of the local library (v0.6): favorites, playlists,
 * pinned sources, listening history and player settings as versioned JSON.
 * Import validates the format, merges without duplicates (by track unique
 * id / message address) and reports how much was restored. An automatic
 * safety copy of the current library is written before every import.
 * Telegram session/credentials are never part of a backup.
 */
object Backup {
    const val FORMAT = "tgwave-backup"
    const val VERSION = 1
    private const val MAX_TRACKS = 20_000

    data class ImportReport(
        val favoritesAdded: Int,
        val playlistsAdded: Int,
        val playlistTracksAdded: Int,
        val pinnedAdded: Int,
        val historyAdded: Int
    )

    fun exportString(): String {
        Store.flushSave()
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("favorites", JSONArray().also { a ->
                Store.favorites.forEach { a.put(it.copy(miniThumb = "").toJson()) }
            })
            .put("playlists", JSONArray().also { a ->
                Store.playlists.forEach { p ->
                    a.put(JSONObject().put("name", p.name).put("tracks", JSONArray().also { t ->
                        p.tracks.forEach { t.put(it.copy(miniThumb = "").toJson()) }
                    }))
                }
            })
            .put("pinned", JSONArray().also { a -> Store.pinned.forEach { a.put(it.toJson()) } })
            .put("history", JSONArray().also { a ->
                Store.history.forEach { e ->
                    a.put(JSONObject().put("at", e.at)
                        .put("track", e.track.copy(miniThumb = "").toJson()))
                }
            })
            .put("settings", JSONObject()
                .put("themeId", Store.themeId)
                .put("themeAnimation", Store.themeAnimation)
                .put("visualizerType", Store.visualizerType)
                .put("effectsPreset", Store.effectsPreset)
                .put("showWave", Store.showWave)
                .put("showSourceChip", Store.showSourceChip)
                .put("playbackSpeed", Store.playbackSpeed.toDouble())
                .put("defaultRepeat", Store.defaultRepeat)
                .put("defaultShuffle", Store.defaultShuffle)
                .put("cacheMode", Store.cacheMode)
                .put("cacheLimitBytes", Store.cacheLimitBytes)
                .put("language", Store.language))
        return root.toString(2)
    }

    /** Write a safety copy before a risky operation; keeps the last 3. */
    fun autoBackup(): File? = try {
        val dir = File(Store.filesDir, "backups").apply { mkdirs() }
        val f = File(dir, "auto-${System.currentTimeMillis()}.json")
        f.writeText(exportString())
        dir.listFiles()?.filter { it.name.startsWith("auto-") }
            ?.sortedByDescending { it.lastModified() }?.drop(3)
            ?.forEach { it.delete() }
        Logg.log("Auto-backup written: ${f.name} (${f.length()} bytes)")
        f
    } catch (e: Throwable) {
        Logg.log("Auto-backup failed: ${e.message}")
        null
    }

    private fun parseTracks(arr: JSONArray?): List<Track> {
        if (arr == null) return emptyList()
        val out = ArrayList<Track>()
        for (i in 0 until minOf(arr.length(), MAX_TRACKS)) {
            val o = arr.optJSONObject(i) ?: continue
            val t = Track.fromJson(o)
            // A usable row must point at a real message; titles are capped.
            if (t.chatId == 0L || t.messageId == 0L) continue
            out.add(t.copy(title = t.title.take(300), performer = t.performer.take(300)))
        }
        return out
    }

    /**
     * Validate + merge. Throws IllegalArgumentException with a stable code
     * ("format" / "version" / "json") the UI turns into a human message.
     */
    fun importString(text: String): ImportReport {
        val root = try {
            JSONObject(text)
        } catch (_: Throwable) {
            throw IllegalArgumentException("json")
        }
        if (root.optString("format") != FORMAT) throw IllegalArgumentException("format")
        val version = root.optInt("version", 0)
        if (version < 1 || version > VERSION) throw IllegalArgumentException("version")

        autoBackup()

        // Favorites: merge by stable key, newest import order preserved.
        val incomingFavs = parseTracks(root.optJSONArray("favorites"))
        val favIdx = Logic.newKeyIndices(
            Store.favorites.map { it.key }.toSet(), incomingFavs.map { it.key }
        )
        favIdx.forEach { Store.favorites.add(incomingFavs[it]) }

        // Playlists: same name merges tracks, new name creates a playlist.
        var playlistsAdded = 0
        var playlistTracksAdded = 0
        val pls = root.optJSONArray("playlists")
        if (pls != null) {
            for (i in 0 until minOf(pls.length(), 500)) {
                val o = pls.optJSONObject(i) ?: continue
                val name = o.optString("name").take(120)
                if (name.isBlank()) continue
                val incoming = parseTracks(o.optJSONArray("tracks"))
                val existing = Store.playlists.firstOrNull { it.name == name }
                val target = existing ?: Playlist(name, mutableListOf()).also {
                    Store.playlists.add(it); playlistsAdded++
                }
                val idx = Logic.newKeyIndices(
                    target.tracks.map { it.key }.toSet(), incoming.map { it.key }
                )
                idx.forEach { target.tracks.add(incoming[it]) }
                playlistTracksAdded += idx.size
            }
        }

        // Pinned sources: merge by chat:topic key.
        val incomingPins = ArrayList<PinnedSource>()
        val pinArr = root.optJSONArray("pinned")
        if (pinArr != null) {
            for (i in 0 until minOf(pinArr.length(), 1000)) {
                val o = pinArr.optJSONObject(i) ?: continue
                val pin = PinnedSource.fromJson(o)
                if (pin.chatId != 0L) incomingPins.add(pin)
            }
        }
        val pinIdx = Logic.newKeyIndices(
            Store.pinned.map { it.key }.toSet(), incomingPins.map { it.key }
        )
        pinIdx.forEach { Store.pinned.add(incomingPins[it]) }

        // History: merge by track key + timestamp, keep newest 500.
        var historyAdded = 0
        val histArr = root.optJSONArray("history")
        if (histArr != null) {
            val existingKeys = Store.history.map { it.track.key + "@" + it.at }.toSet()
            val incoming = ArrayList<PlayEvent>()
            for (i in 0 until minOf(histArr.length(), 2000)) {
                val o = histArr.optJSONObject(i) ?: continue
                val tObj = o.optJSONObject("track") ?: continue
                val t = Track.fromJson(tObj)
                if (t.chatId == 0L || t.messageId == 0L) continue
                incoming.add(PlayEvent(t, o.optLong("at")))
            }
            val idx = Logic.newKeyIndices(
                existingKeys, incoming.map { it.track.key + "@" + it.at }
            )
            idx.forEach { Store.history.add(incoming[it]) }
            historyAdded = idx.size
            Store.history.sortByDescending { it.at }
            while (Store.history.size > 500) Store.history.removeAt(Store.history.size - 1)
        }

        // Settings: apply known-safe values only.
        root.optJSONObject("settings")?.let { st ->
            val themeId = st.optString("themeId")
            if (Themes.all().any { it.id == themeId }) Store.themeId = themeId
            val anim = st.optString("themeAnimation")
            if (anim in setOf("on", "reduced", "off")) Store.themeAnimation = anim
            val viz = st.optString("visualizerType")
            if (viz in setOf("bars", "line", "ring", "off")) Store.visualizerType = viz
            val fx = st.optString("effectsPreset")
            if (fx in setOf("tunnel", "plasma", "ring", "particles")) Store.effectsPreset = fx
            if (st.has("showWave")) Store.showWave = st.optBoolean("showWave", true)
            if (st.has("showSourceChip")) Store.showSourceChip = st.optBoolean("showSourceChip", true)
            if (st.has("playbackSpeed")) {
                Store.playbackSpeed = Logic.clampSpeed(st.optDouble("playbackSpeed", 1.0).toFloat())
            }
            if (st.has("defaultRepeat")) Store.defaultRepeat = st.optInt("defaultRepeat", 0).coerceIn(0, 2)
            if (st.has("defaultShuffle")) Store.defaultShuffle = st.optBoolean("defaultShuffle", false)
            val cacheMode = st.optString("cacheMode")
            if (cacheMode in setOf("favorites", "smart", "none")) Store.cacheMode = cacheMode
        }

        Store.save()
        Store.flushSave()
        val report = ImportReport(
            favIdx.size, playlistsAdded, playlistTracksAdded, pinIdx.size, historyAdded
        )
        Logg.log(
            "Backup imported: +${report.favoritesAdded} favorites, " +
                "+${report.playlistsAdded} playlists/${report.playlistTracksAdded} tracks, " +
                "+${report.pinnedAdded} pinned, +${report.historyAdded} history"
        )
        return report
    }
}
