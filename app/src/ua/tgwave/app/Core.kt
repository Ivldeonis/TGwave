package ua.tgwave.app

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Diagnostic log: ring buffer in memory + append to a file. Copyable from the Cache tab. */
object Logg {
    private val lines = ArrayDeque<String>()
    private var file: File? = null
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "diagnostic.log")
        log("TGWave start, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}")
    }

    @Synchronized
    fun log(msg: String) {
        val line = fmt.format(Date()) + " " + msg
        lines.addLast(line)
        while (lines.size > 400) lines.removeFirst()
        try {
            file?.appendText(line + "\n")
            val f = file
            if (f != null && f.length() > 512 * 1024) {
                val tail = f.readLines().takeLast(400)
                f.writeText(tail.joinToString("\n") + "\n")
            }
        } catch (_: Throwable) {
        }
    }

    fun dump(): String = synchronized(this) { lines.joinToString("\n") }
}

data class Track(
    val chatId: Long,
    val messageId: Long,
    val fileId: Int,
    val uniqueId: String,
    val title: String,
    val performer: String,
    val durationSec: Int,
    val sizeBytes: Long,
    val sourceTitle: String,
    val sourceChatId: Long = 0,
    val sourceTopicId: Int = 0,
    val sourceKind: String = "",
    val thumbFileId: Int = 0,
    val miniThumb: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("chatId", chatId).put("messageId", messageId).put("fileId", fileId)
        .put("uniqueId", uniqueId).put("title", title).put("performer", performer)
        .put("durationSec", durationSec).put("sizeBytes", sizeBytes)
        .put("sourceTitle", sourceTitle)
        .put("sourceChatId", sourceChatId).put("sourceTopicId", sourceTopicId)
        .put("sourceKind", sourceKind).put("thumbFileId", thumbFileId)
        .put("miniThumb", miniThumb)

    companion object {
        fun fromJson(o: JSONObject): Track = Track(
            o.optLong("chatId"), o.optLong("messageId"), o.optInt("fileId"),
            o.optString("uniqueId"), o.optString("title"), o.optString("performer"),
            o.optInt("durationSec"), o.optLong("sizeBytes"), o.optString("sourceTitle"),
            o.optLong("sourceChatId"), o.optInt("sourceTopicId"),
            o.optString("sourceKind"), o.optInt("thumbFileId"), o.optString("miniThumb")
        )

        fun fromMessage(m: TdApi.Message, source: Source): Track? {
            val content = m.content as? TdApi.MessageAudio ?: return null
            val a = content.audio
            val title = a.title?.takeIf { it.isNotBlank() }
                ?: a.fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                ?: "Audio"
            val thumb = a.albumCoverThumbnail?.file
                ?: a.externalAlbumCovers?.firstOrNull()?.file
            if (thumb != null) synchronized(Td.files) { Td.files[thumb.id] = thumb }
            val mini = a.albumCoverMinithumbnail?.data?.let {
                android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP)
            } ?: ""
            return Track(
                m.chatId, m.id, a.audio.id, a.audio.remote?.uniqueId ?: "",
                title, a.performer ?: "", a.duration,
                if (a.audio.size > 0) a.audio.size else a.audio.expectedSize,
                source.title, source.chatId, source.topicId, source.kind.name,
                thumb?.id ?: 0, mini
            )
        }
    }
}

data class Playlist(val name: String, val tracks: MutableList<Track>)

/** Local persistence: favorites, playlists, settings, saved queue. Plain JSON files. */
object Store {
    private lateinit var dir: File
    val favorites = mutableListOf<Track>()
    val playlists = mutableListOf<Playlist>()
    var cacheLimitBytes: Long = 2L * 1024 * 1024 * 1024
    var pinFavorites: Boolean = false
    var language: String = "" // "" = not chosen yet, "en", "uk", "ru", "pl"
    var languageChosen: Boolean = false
    var themeId: String = "amber-night"
    var themeAnimation: String = "on" // on | reduced | off
    // v0.4: main theme must match the concept; reset once on update.
    var themeResetV04: Boolean = false
    // Cache policy: "favorites" (default, only favorites kept offline),
    // "smart" (LRU with limit), "none" (stream only).
    var cacheMode: String = "favorites"
    var cacheCleanupV04Done: Boolean = false
    // Source visibility on Home (pinned always shown).
    var showGroups: Boolean = true
    var showChannels: Boolean = true
    var showBots: Boolean = true
    var showPrivate: Boolean = true
    var showSaved: Boolean = true
    /** Selected Telegram folder ids; empty = no folder restriction. */
    val selectedFolderIds = mutableSetOf<Int>()
    /** Every track file we have seen, so cache policy can delete non-favorites. */
    val knownTracks = LinkedHashMap<Int, Track>()

    fun registerKnown(tracks: Collection<Track>) {
        var changed = false
        for (t in tracks) if (t.fileId != 0 && knownTracks[t.fileId]?.uniqueId != t.uniqueId) {
            knownTracks[t.fileId] = t; changed = true
        }
        if (changed) save()
    }
    fun favoriteFileIds(): Set<Int> = favorites.map { it.fileId }.toSet()
    fun kindVisible(kind: SourceKind): Boolean = when (kind) {
        SourceKind.GROUP, SourceKind.ROOM -> showGroups
        SourceKind.CHANNEL -> showChannels
        SourceKind.BOT -> showBots
        SourceKind.PRIVATE -> showPrivate
        SourceKind.SAVED -> showSaved
    }
    val importedThemes = mutableListOf<ThemeDef>()
    /** Ordered pinned sources with title/type snapshots: shown instantly,
     *  before chat sync finishes, and survive restarts. */
    val pinned = mutableListOf<PinnedSource>()
    val pinnedKeys: Set<String> get() = pinned.map { it.key }.toSet()

    fun isPinned(source: Source): Boolean = pinned.any { it.key == source.key }

    /** Returns true if now pinned. */
    fun togglePin(source: Source): Boolean {
        val existing = pinned.firstOrNull { it.key == source.key }
        return if (existing != null) {
            pinned.remove(existing); save(); false
        } else {
            pinned.add(PinnedSource.from(source)); save(); true
        }
    }

    /** Refresh a snapshot when the real chat data arrives (legacy pins). */
    fun refreshPinSnapshot(source: Source) {
        val i = pinned.indexOfFirst { it.key == source.key }
        if (i >= 0 && pinned[i].title.isBlank()) {
            pinned[i] = PinnedSource.from(source)
            save()
        }
    }

    private var initialized = false

    /** Persist a theme pack's background art; returns its local path. */
    fun saveThemeBackground(themeId: String, bytes: ByteArray): String {
        if (!initialized) return ""
        return try {
            val safe = themeId.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val d = File(dir, "themes/$safe").apply { mkdirs() }
            val f = File(d, "background.webp")
            f.writeBytes(bytes)
            f.absolutePath
        } catch (e: Throwable) {
            Logg.log("Theme background save failed: ${e.message}")
            ""
        }
    }

    fun deleteThemeBackground(themeId: String) {
        if (!initialized) return
        try {
            val safe = themeId.replace(Regex("[^A-Za-z0-9._-]"), "_")
            File(dir, "themes/$safe").deleteRecursively()
        } catch (_: Throwable) {
        }
    }

    fun init(ctx: Context) {
        dir = ctx.filesDir
        initialized = true
        try {
            val f = File(dir, "library.json")
            if (f.exists()) {
                val root = JSONObject(f.readText())
                favorites.clear()
                val fav = root.optJSONArray("favorites") ?: JSONArray()
                for (i in 0 until fav.length()) favorites.add(Track.fromJson(fav.getJSONObject(i)))
                playlists.clear()
                val pls = root.optJSONArray("playlists") ?: JSONArray()
                for (i in 0 until pls.length()) {
                    val p = pls.getJSONObject(i)
                    val tracks = mutableListOf<Track>()
                    val arr = p.optJSONArray("tracks") ?: JSONArray()
                    for (j in 0 until arr.length()) tracks.add(Track.fromJson(arr.getJSONObject(j)))
                    playlists.add(Playlist(p.optString("name"), tracks))
                }
                cacheLimitBytes = root.optLong("cacheLimitBytes", cacheLimitBytes)
                pinFavorites = root.optBoolean("pinFavorites", false)
                language = root.optString("language", "")
                // Users who already picked a language in settings (v0.2)
                // are not asked again; everyone else sees the picker once.
                languageChosen = root.optBoolean("languageChosen", language.isNotEmpty())
                themeId = root.optString("themeId", "amber-night")
                themeAnimation = root.optString("themeAnimation", "on")
                themeResetV04 = root.optBoolean("themeResetV04", false)
                if (!themeResetV04) {
                    // Owner: the main theme must be the concept theme.
                    themeId = "amber-night"
                    themeResetV04 = true
                }
                cacheMode = root.optString("cacheMode", "favorites")
                cacheCleanupV04Done = root.optBoolean("cacheCleanupV04Done", false)
                showGroups = root.optBoolean("showGroups", true)
                showChannels = root.optBoolean("showChannels", true)
                showBots = root.optBoolean("showBots", true)
                showPrivate = root.optBoolean("showPrivate", true)
                showSaved = root.optBoolean("showSaved", true)
                selectedFolderIds.clear()
                val folderArr = root.optJSONArray("selectedFolderIds") ?: JSONArray()
                for (i in 0 until folderArr.length()) selectedFolderIds.add(folderArr.optInt(i))
                knownTracks.clear()
                val knownArr = root.optJSONArray("knownTracks") ?: JSONArray()
                for (i in 0 until knownArr.length()) {
                    val t = Track.fromJson(knownArr.getJSONObject(i))
                    if (t.fileId != 0) knownTracks[t.fileId] = t
                }
                favorites.forEach { if (it.fileId != 0) knownTracks[it.fileId] = it }
                playlists.forEach { pl -> pl.tracks.forEach {
                    if (it.fileId != 0) knownTracks[it.fileId] = it } }
                importedThemes.clear()
                val themesArr = root.optJSONArray("importedThemes") ?: JSONArray()
                for (i in 0 until themesArr.length()) {
                    ThemeDef.fromJson(themesArr.getJSONObject(i))?.let { importedThemes.add(it) }
                }
                pinned.clear()
                val pinList = root.optJSONArray("pinnedList")
                if (pinList != null) {
                    for (i in 0 until pinList.length()) {
                        pinned.add(PinnedSource.fromJson(pinList.getJSONObject(i)))
                    }
                } else {
                    // v0.1 legacy: keys only, title filled in when chats load.
                    val pins = root.optJSONArray("pinnedSources") ?: JSONArray()
                    for (i in 0 until pins.length()) {
                        val parts = pins.optString(i).split(":")
                        val chatId = parts.getOrNull(0)?.toLongOrNull() ?: continue
                        val topicId = parts.getOrNull(1)?.toIntOrNull() ?: 0
                        pinned.add(PinnedSource(chatId, topicId, "", SourceKind.GROUP, "", false))
                    }
                }
            }
        } catch (e: Throwable) {
            Logg.log("Store load failed: ${e.message}")
        }
    }

    @Synchronized
    fun save() {
        try {
            val root = JSONObject()
            root.put("favorites", JSONArray().also { a -> favorites.forEach { a.put(it.toJson()) } })
            root.put("playlists", JSONArray().also { a ->
                playlists.forEach { p ->
                    a.put(JSONObject().put("name", p.name)
                        .put("tracks", JSONArray().also { t -> p.tracks.forEach { t.put(it.toJson()) } }))
                }
            })
            root.put("cacheLimitBytes", cacheLimitBytes)
            root.put("pinFavorites", pinFavorites)
            root.put("language", language)
            root.put("languageChosen", languageChosen)
            root.put("themeId", themeId)
            root.put("themeAnimation", themeAnimation)
            root.put("themeResetV04", themeResetV04)
            root.put("cacheMode", cacheMode)
            root.put("cacheCleanupV04Done", cacheCleanupV04Done)
            root.put("showGroups", showGroups)
            root.put("showChannels", showChannels)
            root.put("showBots", showBots)
            root.put("showPrivate", showPrivate)
            root.put("showSaved", showSaved)
            root.put("selectedFolderIds", JSONArray(selectedFolderIds.toList()))
            root.put("knownTracks", JSONArray().also { a ->
                knownTracks.values.toList().takeLast(2000).forEach { a.put(it.toJson()) } })
            root.put("importedThemes", Themes.importedToJson(importedThemes))
            root.put("pinnedList", JSONArray().also { a -> pinned.forEach { a.put(it.toJson()) } })
            root.put("pinnedSources", JSONArray(pinned.map { it.key }))
            File(dir, "library.json").writeText(root.toString())
        } catch (e: Throwable) {
            Logg.log("Store save failed: ${e.message}")
        }
    }

    fun isFavorite(t: Track): Boolean =
        favorites.any { it.uniqueId.isNotEmpty() && it.uniqueId == t.uniqueId }

    /** Returns true if now favorite. */
    fun toggleFavorite(t: Track): Boolean {
        val existing = favorites.firstOrNull { it.uniqueId.isNotEmpty() && it.uniqueId == t.uniqueId }
        return if (existing != null) {
            favorites.remove(existing); save(); false
        } else {
            favorites.add(0, t); save(); true
        }
    }

    fun saveQueue(queue: List<Track>, index: Int, positionMs: Long) {
        try {
            val root = JSONObject()
                .put("index", index).put("positionMs", positionMs)
                .put("tracks", JSONArray().also { a -> queue.forEach { a.put(it.toJson()) } })
            File(dir, "queue.json").writeText(root.toString())
        } catch (_: Throwable) {
        }
    }

    fun loadQueue(): Triple<List<Track>, Int, Long>? {
        return try {
            val f = File(dir, "queue.json")
            if (!f.exists()) return null
            val root = JSONObject(f.readText())
            val arr = root.optJSONArray("tracks") ?: return null
            val tracks = (0 until arr.length()).map { Track.fromJson(arr.getJSONObject(it)) }
            if (tracks.isEmpty()) null
            else Triple(tracks, root.optInt("index", 0), root.optLong("positionMs", 0))
        } catch (_: Throwable) {
            null
        }
    }
}

enum class SourceKind { GROUP, ROOM, CHANNEL, BOT, PRIVATE, SAVED }

data class Source(
    val chatId: Long,
    val topicId: Int, // 0 = whole chat
    val title: String,
    val kind: SourceKind,
    val subtitle: String,
    val isForum: Boolean = false,
    val folderIds: Set<Int> = emptySet()
) {
    val key: String get() = "$chatId:$topicId"
}

data class PinnedSource(
    val chatId: Long,
    val topicId: Int,
    val title: String,
    val kind: SourceKind,
    val subtitle: String,
    val isForum: Boolean
) {
    val key: String get() = "$chatId:$topicId"
    fun toSource(): Source = Source(chatId, topicId, title, kind, subtitle, isForum)
    fun toJson(): JSONObject = JSONObject()
        .put("chatId", chatId).put("topicId", topicId).put("title", title)
        .put("kind", kind.name).put("subtitle", subtitle).put("isForum", isForum)

    companion object {
        fun from(s: Source): PinnedSource =
            PinnedSource(s.chatId, s.topicId, s.title, s.kind, s.subtitle, s.isForum)

        fun fromJson(o: JSONObject): PinnedSource = PinnedSource(
            o.optLong("chatId"), o.optInt("topicId"), o.optString("title"),
            runCatching { SourceKind.valueOf(o.optString("kind")) }.getOrDefault(SourceKind.GROUP),
            o.optString("subtitle"), o.optBoolean("isForum")
        )
    }
}

/** TDLib client singleton: auth, chats, files. All callbacks on the main thread. */
object Td : Client.ResultHandler {
    private val main = Handler(Looper.getMainLooper())
    private var client: Client? = null
    lateinit var appCtx: Context
        private set

    var authState: TdApi.AuthorizationState? = null
        private set
    val authListeners = CopyOnWriteArrayList<(TdApi.AuthorizationState) -> Unit>()
    val chatsListeners = CopyOnWriteArrayList<() -> Unit>()
    val fileListeners = CopyOnWriteArrayList<(TdApi.File) -> Unit>()

    val chats = LinkedHashMap<Long, TdApi.Chat>()
    val users = HashMap<Long, TdApi.User>()
    val supergroups = HashMap<Long, TdApi.Supergroup>()
    val topics = HashMap<Long, List<TdApi.ForumTopic>>()
    /** Telegram chat folders from UpdateChatFolders (id + name). */
    var folders: List<Pair<Int, String>> = emptyList()
        private set
    val files = HashMap<Int, TdApi.File>()
    var myId: Long = 0
        private set
    var ready: Boolean = false
        private set
    private var topicsRequested = HashSet<Long>()
    private val requestedUsers = HashSet<Long>()
    private val requestedSupergroups = HashSet<Long>()
    private val enrichQueue = ArrayDeque<Pair<Boolean, Long>>() // true=user, false=supergroup
    private var enrichRunning = false

    // Incremental chat loading state (v0.1.1): pages of 100, shown as they arrive.
    var chatsLoading: Boolean = false
        private set
    var chatsExhausted: Boolean = false
        private set
    var chatsPages: Int = 0
        private set
    private var chatsStartedAt: Long = 0
    private var firstPageLogged = false
    val loadedChatCount: Int get() = synchronized(chats) { chats.size }

    fun init(ctx: Context) {
        if (client != null) return
        appCtx = ctx.applicationContext
        try {
            System.loadLibrary("tdjni")
            Client.execute(TdApi.SetLogVerbosityLevel(1))
        } catch (e: Throwable) {
            Logg.log("TDLib load failed: ${e.message}")
        }
        client = Client.create(this, null, null)
        Logg.log("TDLib client created")
    }

    fun send(query: TdApi.Function<*>, handler: ((TdApi.Object) -> Unit)? = null) {
        val c = client
        if (c == null) {
            Logg.log("send before client: ${query.javaClass.simpleName}")
            return
        }
        c.send(query, Client.ResultHandler { result ->
            main.post { handler?.invoke(result) }
        })
    }

    override fun onResult(result: TdApi.Object) {
        when (result) {
            is TdApi.UpdateAuthorizationState -> main.post { onAuth(result.authorizationState) }
            is TdApi.UpdateNewChat -> {
                synchronized(chats) { chats[result.chat.id] = result.chat }
                notifyChats()
            }
            is TdApi.UpdateChatTitle -> {
                synchronized(chats) { chats[result.chatId]?.title = result.title }
                notifyChats()
            }
            is TdApi.UpdateChatPhoto -> {
                synchronized(chats) { chats[result.chatId]?.photo = result.photo }
            }
            is TdApi.UpdateUser -> {
                synchronized(users) { users[result.user.id] = result.user }
                notifyChats()
            }
            is TdApi.UpdateSupergroup -> {
                synchronized(supergroups) { supergroups[result.supergroup.id] = result.supergroup }
                notifyChats()
            }
            is TdApi.UpdateFile -> {
                synchronized(files) { files[result.file.id] = result.file }
                fileListeners.forEach { it(result.file) }
            }
            is TdApi.UpdateChatFolders -> {
                folders = result.chatFolders.map {
                    it.id to (it.name?.text?.text ?: ("Folder " + it.id))
                }
                Logg.log("Chat folders: " + folders.joinToString { f -> f.first.toString() + "=" + f.second })
                notifyChats()
            }
            is TdApi.UpdateForumTopic -> {
                topicsRequested.remove(result.chatId)
            }
            is TdApi.Error -> Logg.log("TDLib error ${result.code}: ${result.message}")
        }
    }

    private var notifyPending = false

    /** Coalesce the hundreds of sync updates into one UI refresh per 400 ms. */
    private fun notifyChats() {
        synchronized(this) {
            if (notifyPending) return
            notifyPending = true
        }
        main.postDelayed({
            synchronized(this) { notifyPending = false }
            chatsListeners.forEach { it() }
        }, 400)
    }

    private fun notifyChatsNow() {
        main.post { chatsListeners.forEach { it() } }
    }

    private fun onAuth(state: TdApi.AuthorizationState) {
        authState = state
        Logg.log("Auth state: ${state.javaClass.simpleName}")
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val dir = File(appCtx.filesDir, "tdlib").absolutePath
                val lang = if (Store.language.isNotEmpty()) Store.language
                else Locale.getDefault().language.ifEmpty { "en" }
                send(
                    TdApi.SetTdlibParameters(
                        false, dir, null, null,
                        true, true, true, false,
                        Secrets.API_ID, Secrets.API_HASH, lang,
                        Build.MODEL ?: "Android",
                        "Android " + (Build.VERSION.RELEASE ?: ""),
                        "0.4"
                    )
                ) { r -> if (r is TdApi.Error) Logg.log("SetTdlibParameters: ${r.message}") }
            }
            is TdApi.AuthorizationStateReady -> {
                ready = true
                send(TdApi.GetMe()) { r ->
                    if (r is TdApi.User) {
                        myId = r.id
                        synchronized(users) { users[r.id] = r }
                        notifyChats()
                    }
                }
                loadMoreChats()
            }
            is TdApi.AuthorizationStateClosed -> {
                ready = false
                client = null
                synchronized(chats) { chats.clear() }
                chatsLoading = false
                chatsExhausted = false
                chatsPages = 0
                firstPageLogged = false
                init(appCtx)
            }
            is TdApi.AuthorizationStateLoggingOut,
            is TdApi.AuthorizationStateClosing -> ready = false
        }
        authListeners.forEach { it(state) }
    }

    /**
     * Load chats one page of 100 at a time. Each finished page is shown
     * immediately; the next page follows in the background after a short
     * pause so the UI stays responsive with hundreds of chats. One run per
     * session until TDLib answers 404 (nothing more to load).
     */
    fun loadMoreChats() {
        if (chatsLoading || chatsExhausted || !ready) return
        chatsLoading = true
        if (chatsStartedAt == 0L) chatsStartedAt = System.currentTimeMillis()
        val pageStarted = System.currentTimeMillis()
        send(TdApi.LoadChats(null, 100)) { r ->
            val exhaustedNow = r is TdApi.Error && r.code == 404
            if (r is TdApi.Error && !exhaustedNow) {
                Logg.log("LoadChats page ${chatsPages + 1}: ${r.message}")
                chatsLoading = false
                notifyChatsNow()
                return@send
            }
            // Ids of everything loaded so far; fetch only the ones we lack,
            // insert them in one batch, notify once per page.
            send(TdApi.GetChats(null, 100000)) { g ->
                val missing = if (g is TdApi.Chats) {
                    synchronized(chats) { g.chatIds.filter { it !in chats } }
                } else emptyList()
                var pending = missing.size
                fun pageDone() {
                    chatsPages++
                    chatsLoading = false
                    if (exhaustedNow) chatsExhausted = true
                    val now = System.currentTimeMillis()
                    if (!firstPageLogged) {
                        firstPageLogged = true
                        Logg.log("Sources first page: ${loadedChatCount} chats in ${now - chatsStartedAt} ms")
                    }
                    Logg.log(
                        "Sources page $chatsPages: +${missing.size} chats, total $loadedChatCount, " +
                            "${now - pageStarted} ms" + if (chatsExhausted) ", all loaded in ${now - chatsStartedAt} ms" else ""
                    )
                    notifyChatsNow()
                    if (!chatsExhausted) main.postDelayed({ loadMoreChats() }, 200)
                }
                if (pending == 0) {
                    pageDone()
                } else {
                    missing.forEach { id ->
                        send(TdApi.GetChat(id)) { c ->
                            if (c is TdApi.Chat) synchronized(chats) { chats[c.id] = c }
                            if (--pending == 0) pageDone()
                        }
                    }
                }
            }
        }
    }

    /** Server-side chat search so sources are findable before full sync ends. */
    fun searchChats(query: String) {
        if (query.isBlank() || !ready) return
        send(TdApi.SearchChats(query, null, 50)) { r ->
            if (r !is TdApi.Chats) return@send
            val missing = synchronized(chats) { r.chatIds.filter { it !in chats } }
            if (missing.isEmpty()) {
                notifyChats()
                return@send
            }
            var pending = missing.size
            missing.forEach { id ->
                send(TdApi.GetChat(id)) { c ->
                    if (c is TdApi.Chat) synchronized(chats) { chats[c.id] = c }
                    if (--pending == 0) notifyChatsNow()
                }
            }
            Logg.log("SearchChats '$query': ${r.chatIds.size} hits, ${missing.size} new")
        }
    }

    /** Build the source list, expanding forum chats into room sources. */
    fun sources(): List<Source> {
        val result = mutableListOf<Source>()
        val chatList: List<TdApi.Chat>
        synchronized(chats) { chatList = chats.values.toList() }
        for (chat in chatList) {
            val title = chat.title?.takeIf { it.isNotBlank() } ?: continue
            val folderIds = chat.chatLists?.filterIsInstance<TdApi.ChatListFolder>()
                ?.map { it.chatFolderId }?.toSet() ?: emptySet()
            when (val type = chat.type) {
                is TdApi.ChatTypePrivate -> {
                    if (chat.id == myId) {
                        result.add(Source(chat.id, 0, title, SourceKind.SAVED, str(R.string.type_saved), folderIds = folderIds))
                    } else {
                        val user = synchronized(users) { users[type.userId] }
                        if (user == null) enqueueEnrich(true, type.userId)
                        val isBot = user?.type is TdApi.UserTypeBot
                        result.add(
                            Source(
                                chat.id, 0, title,
                                if (isBot) SourceKind.BOT else SourceKind.PRIVATE,
                                str(if (isBot) R.string.type_bot else R.string.type_private),
                                folderIds = folderIds
                            )
                        )
                    }
                }
                is TdApi.ChatTypeBasicGroup ->
                    result.add(Source(chat.id, 0, title, SourceKind.GROUP, str(R.string.type_group), folderIds = folderIds))
                is TdApi.ChatTypeSupergroup -> {
                    val sg = synchronized(supergroups) { supergroups[type.supergroupId] }
                    if (sg == null) enqueueEnrich(false, type.supergroupId)
                    when {
                        type.isChannel ->
                            result.add(Source(chat.id, 0, title, SourceKind.CHANNEL, str(R.string.type_channel), folderIds = folderIds))
                        sg?.isForum == true ->
                            // Rooms load only when the group is opened, not for
                            // every forum at startup (v0.1.1 fix).
                            result.add(
                                Source(
                                    chat.id, 0, title, SourceKind.GROUP,
                                    str(R.string.type_group) + " · " + str(R.string.type_rooms),
                                    isForum = true, folderIds = folderIds
                                )
                            )
                        else ->
                            result.add(Source(chat.id, 0, title, SourceKind.GROUP, str(R.string.type_group), folderIds = folderIds))
                    }
                }
                is TdApi.ChatTypeSecret -> { /* secret chats are not music sources */ }
            }
        }
        return result.sortedWith(
            compareByDescending<Source> { it.key in Store.pinnedKeys }
                .thenBy { it.title.lowercase() }
        )
    }

    /**
     * User/supergroup details (bot? forum?) are fetched lazily in small
     * batches, each id once per session, never as a flood from list rebuilds.
     */
    private fun enqueueEnrich(isUser: Boolean, id: Long) {
        val seen = if (isUser) requestedUsers else requestedSupergroups
        synchronized(seen) { if (!seen.add(id)) return }
        synchronized(enrichQueue) { enrichQueue.addLast(isUser to id) }
        if (!enrichRunning) {
            enrichRunning = true
            main.postDelayed({ enrichBatch() }, 300)
        }
    }

    private fun enrichBatch() {
        val batch = mutableListOf<Pair<Boolean, Long>>()
        synchronized(enrichQueue) {
            while (batch.size < 25 && enrichQueue.isNotEmpty()) batch.add(enrichQueue.removeFirst())
        }
        if (batch.isEmpty()) {
            enrichRunning = false
            return
        }
        batch.forEach { (isUser, id) ->
            if (isUser) {
                send(TdApi.GetUser(id)) { r ->
                    if (r is TdApi.User) {
                        synchronized(users) { users[r.id] = r }
                        notifyChats()
                    }
                }
            } else {
                send(TdApi.GetSupergroup(id)) { r ->
                    if (r is TdApi.Supergroup) {
                        synchronized(supergroups) { supergroups[r.id] = r }
                        notifyChats()
                    }
                }
            }
        }
        main.postDelayed({ enrichBatch() }, 300)
    }

    /** Rooms of one forum group, loaded on open. Callback on the main thread. */
    fun loadRooms(source: Source, cb: (List<Source>?, String?) -> Unit) {
        fun build(list: List<TdApi.ForumTopic>): List<Source> = list.map { t ->
            Source(
                source.chatId, t.info.forumTopicId, t.info.name, SourceKind.ROOM,
                source.title + " · " + str(R.string.type_room)
            )
        }
        topics[source.chatId]?.let {
            cb(build(it), null)
            return
        }
        if (!topicsRequested.add(source.chatId)) {
            main.postDelayed({ loadRooms(source, cb) }, 400)
            return
        }
        val started = System.currentTimeMillis()
        send(TdApi.GetForumTopics(source.chatId, "", 0, false, false, 0, 0, 0, 100)) { r ->
            when (r) {
                is TdApi.ForumTopics -> {
                    topics[source.chatId] = r.topics.toList()
                    Logg.log("Rooms for ${source.title}: ${r.topics.size} in ${System.currentTimeMillis() - started} ms")
                    cb(build(r.topics.toList()), null)
                }
                is TdApi.Error -> {
                    topicsRequested.remove(source.chatId)
                    Logg.log("GetForumTopics ${source.chatId}: ${r.message}")
                    cb(null, humanError(r))
                }
                else -> cb(null, str(R.string.err_generic))
            }
        }
    }

    fun download(fileId: Int, offset: Long, priority: Int = 32, limit: Long = 0) {
        send(TdApi.DownloadFile(fileId, priority, offset, limit, false)) { r ->
            if (r is TdApi.File) synchronized(files) { files[r.id] = r }
            else if (r is TdApi.Error) Logg.log("DownloadFile $fileId: ${r.message}")
        }
    }

    fun fileState(fileId: Int): TdApi.File? = synchronized(files) { files[fileId] }

    fun refreshFile(fileId: Int, cb: (TdApi.File?) -> Unit) {
        send(TdApi.GetFile(fileId)) { r ->
            if (r is TdApi.File) {
                synchronized(files) { files[r.id] = r }
                cb(r)
            } else cb(null)
        }
    }

    fun deleteFile(fileId: Int) {
        send(TdApi.DeleteFile(fileId)) { r ->
            if (r is TdApi.Error) Logg.log("DeleteFile $fileId: ${r.message}")
            else synchronized(files) { files.remove(fileId) }
        }
    }

    /**
     * Cache policy cleanup. Deletes known track files that must not be kept
     * under [mode]: favorites mode keeps only favorites, none keeps nothing,
     * smart keeps everything (LRU limit handles it). Currently playing and
     * prefetched-next files are protected by the caller via [protect].
     * Returns estimated freed bytes (downloaded prefix sizes).
     */
    fun cleanupCache(mode: String, protect: Set<Int>): Long {
        if (mode == "smart") return 0
        val favIds = Store.favoriteFileIds()
        var freed = 0L
        var count = 0
        val victims = Store.knownTracks.values.filter { t ->
            t.fileId !in protect && (mode == "none" || t.fileId !in favIds)
        }
        for (t in victims) {
            val local = fileState(t.fileId)?.local
            val downloaded = when {
                local == null -> 0L
                local.isDownloadingCompleted -> t.sizeBytes
                else -> local.downloadedPrefixSize
            }
            if (downloaded > 0 || local?.path?.isNotEmpty() == true) {
                freed += downloaded
                count++
                deleteFile(t.fileId)
            }
        }
        Logg.log("Cache cleanup mode=$mode: deleted $count files, ~$freed bytes")
        return freed
    }

    fun str(resId: Int): String = appCtx.getString(resId)

    /** Human-readable error, never a bare code. */
    fun humanError(e: TdApi.Error): String {
        val msg = e.message ?: ""
        return when {
            msg.contains("PHONE_NUMBER_INVALID") -> str(R.string.err_phone)
            msg.contains("PHONE_CODE_INVALID") || msg.contains("PHONE_CODE_EXPIRED") ->
                str(R.string.err_code)
            msg.contains("PASSWORD_HASH_INVALID") -> str(R.string.err_password)
            msg.contains("FLOOD_WAIT") -> str(R.string.err_flood)
            msg.contains("PHONE_NUMBER_UNOCCUPIED") -> str(R.string.err_not_registered)
            e.code == 0 || msg.contains("network", true) || msg.contains("connection", true) ->
                str(R.string.err_network)
            else -> str(R.string.err_generic) + " (" + msg + ")"
        }
    }
}

fun formatDuration(sec: Int): String {
    if (sec <= 0) return "--:--"
    val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun formatMs(ms: Long): String = formatDuration((ms / 1000).toInt().coerceAtLeast(0))

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var v = bytes.toDouble()
    var i = -1
    while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
    return String.format(Locale.US, "%.1f %s", v, units[i])
}
