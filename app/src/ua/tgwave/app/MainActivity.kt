package ua.tgwave.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.BaseAdapter
import android.widget.HorizontalScrollView
import android.widget.ListView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.widget.AbsListView
import android.view.WindowManager
import android.net.Uri
import org.drinkless.tdlib.TdApi
import java.util.Locale

/** Theme tokens, rewritten by [Themes.apply] when a skin is chosen.
 *  Defaults are Amber Night (themes/example-amber-night/theme.xml). */
object Th {
    var bg = Color.parseColor("#0B1424")
    var bgElevated = Color.parseColor("#12203A")
    var surface = Color.parseColor("#16263F")
    var surfaceVariant = Color.parseColor("#1E3355")
    var outline = Color.parseColor("#2A4066")
    var textPrimary = Color.parseColor("#EEF2FF")
    var textSecondary = Color.parseColor("#A9B7D4")
    var textDisabled = Color.parseColor("#5E6E8C")
    var accent = Color.parseColor("#F59E0B")
    var onAccent = Color.parseColor("#1A1205")
    var accentSoft = Color.parseColor("#3A2A10")
    var success = Color.parseColor("#34D399")
    var warning = Color.parseColor("#FBBF24")
    var error = Color.parseColor("#F87171")
    var seekPlayed = Color.parseColor("#F59E0B")
    var seekBuffered = Color.parseColor("#8FA3C4")
    var seekRemaining = Color.parseColor("#33455F")
    var waveform = Color.parseColor("#FBBF24")
    var scrim = Color.parseColor("#99040A16")
    var isLight = false
}

class MainActivity : Activity() {

    private enum class Screen { LANGUAGE, AUTH, SOURCES, ROOMS, TRACKS, PLAYLISTS, PLAYLIST_TRACKS, CACHE, SETTINGS, ADD_SOURCES, PLAYER, EFFECTS }

    private var screen = Screen.AUTH
    private var tab = Screen.SOURCES
    private lateinit var root: FrameLayout
    private lateinit var bgView: AnimatedBackgroundView
    private lateinit var content: FrameLayout
    private lateinit var miniPlayer: LinearLayout
    private lateinit var tabBar: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null

    private var sourceFilter: SourceKind? = null // null = all
    private var sourceQuery = ""
    private var currentSource: Source? = null
    private var currentPlaylist: Playlist? = null
    private var showingFavorites = false
    private val tracks = mutableListOf<Track>()
    private var tracksFromId = 0L
    private var tracksTotal = 0
    private var tracksLoading = false
    private var trackQuery = ""
    private var statusText: String? = null
    private var sourcesAdapter: SourceAdapter? = null
    private var pinnedSection: LinearLayout? = null
    private var continueSection: LinearLayout? = null
    private var sourcesStatus: TextView? = null
    // v0.6 track list state (virtualized; see TrackAdapter)
    private var trackAdapter: TrackAdapter? = null
    private var tracksListView: ListView? = null
    private var tracksStatus: TextView? = null
    private var positionLabel: TextView? = null
    private val knownMessageIds = mutableSetOf<Long>()
    private var tracksPages = 0
    private var cacheLoadedFor: String? = null
    private var loadAllActive = false
    private var homeAdapter: SourceAdapter? = null
    private var lastPinnedCheckAt = 0L
    private var playlistCategory: String? = null // favorites | most | recent
    private var effectsControlsVisible = true
    private var sleepChip: TextView? = null
    // scan state
    private var scanning = false
    private var scanCancelled = false
    private var scanStatus: TextView? = null
    private var scanCancelBtn: View? = null
    private var scanRowView: View? = null
    // bot state (v0.7: full inline keyboards under each message)
    private data class BotButton(
        val label: String, val kind: String, // callback|url|copy|disabled|unsupported
        val data: ByteArray? = null, val url: String? = null, val copyText: String? = null
    )
    private data class BotMsg(
        val messageId: Long, val text: String, val outgoing: Boolean,
        val buttons: List<List<BotButton>> = emptyList()
    )
    private val botMessages = mutableListOf<BotMsg>()
    private var botRepliesBox: LinearLayout? = null
    private var botRepliesScroll: ScrollView? = null
    private var botRiskText: TextView? = null
    private var botBusy: Boolean = false
    private var botDraft: String = ""
    // v0.7.4: bot screen has two full-height modes, Tracks | Bot chat.
    // Squeezing replies + input + track list into one column clipped
    // everything; the user asked to switch between the music list and
    // the bot chat window instead. Choice is remembered per bot for
    // the session; default is chat when the bot has inline keyboards
    // waiting, otherwise tracks.
    private val botModeBySource = mutableMapOf<String, String>() // tracks|chat
    private val botModeChosen = mutableSetOf<String>()
    private var botNewTracks = 0
    private var botNewReplies = 0
    private var botTracksSegment: Button? = null
    private var botChatSegment: Button? = null
    private var savedTracksPos = 0
    private var savedTracksTop = 0
    private var savedBotScrollY = -1

    private fun botMode(source: Source): String =
        botModeBySource[source.key] ?: "tracks"

    private fun setBotMode(source: Source, mode: String, chosen: Boolean = true) {
        // Preserve scroll positions and the draft across the switch.
        tracksListView?.let { lv ->
            savedTracksPos = lv.firstVisiblePosition
            savedTracksTop = lv.getChildAt(0)?.top ?: 0
        }
        botRepliesScroll?.let { savedBotScrollY = it.scrollY }
        botModeBySource[source.key] = mode
        if (chosen) botModeChosen.add(source.key)
        if (mode == "tracks") botNewTracks = 0 else botNewReplies = 0
        renderContent()
    }

    private fun updateBotSegments(source: Source) {
        val mode = botMode(source)
        botTracksSegment?.text = getString(R.string.bot_mode_tracks) +
            if (botNewTracks > 0 && mode != "tracks") "  +$botNewTracks" else ""
        botChatSegment?.text = getString(R.string.bot_mode_chat) +
            if (botNewReplies > 0 && mode != "chat") "  +$botNewReplies" else ""
    }
    private var effectsBottom: View? = null
    private var effectsPresetLabel: TextView? = null
    private var effectsTitleText: TextView? = null
    private var effectsArtistText: TextView? = null

    private fun updateEffectsTitles() {
        val t = Playback.current ?: return
        effectsTitleText?.text = t.title
        effectsArtistText?.text = t.performer.ifBlank { getString(R.string.unknown_artist) }
    }
    private var effectsHideRunnable: Runnable? = null
    private val fxChipViews = mutableMapOf<String, View>()
    // fullscreen shader effects state
    private var shaderView: ShaderFxView? = null
    private var shaderFailed: Boolean = false
    private var roomsGroup: Source? = null
    private var roomsList: List<Source> = emptyList()
    private var roomsLoading = false
    private var roomsError: String? = null

    override fun attachBaseContext(newBase: Context) {
        Store.init(newBase)
        val lang = Store.language
        if (lang.isEmpty()) {
            super.attachBaseContext(newBase)
            return
        }
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(Locale(lang))
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.applyStored()
        Logg.init(this)
        currentActivity = this

        root = FrameLayout(this)
        bgView = AnimatedBackgroundView(this)
        root.addView(bgView, FrameLayout.LayoutParams(-1, -1))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content = FrameLayout(this)
        column.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        miniPlayer = LinearLayout(this)
        column.addView(miniPlayer, LinearLayout.LayoutParams(-1, dp(64)))
        tabBar = LinearLayout(this)
        column.addView(tabBar, LinearLayout.LayoutParams(-1, dp(60)).apply {
            setMargins(dp(14), dp(6), dp(14), dp(12))
        })
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        // While the keyboard is open, mini-player + tab bar hide so the
        // bot input row (and login/search fields) stay visible above the
        // keyboard even on small screens (adjustResize shrinks content).
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom
                val kb = ime > dp(80)
                if (kb) {
                    miniPlayer.visibility = View.GONE
                    tabBar.visibility = View.GONE
                } else {
                    renderMiniPlayer()
                    renderTabs()
                }
                insets
            }
        }
        setContentView(root)
        applyWindowColors()

        if (!Store.languageChosen) {
            // First launch (or first launch after update for users who never
            // picked): ask the language BEFORE registration/login. TDLib is
            // not started yet, so an existing session on disk is untouched
            // and resumes right after the choice.
            screen = Screen.LANGUAGE
            render()
            startTicker()
            return
        }
        startApp()
        startTicker()
    }

    private fun startApp() {
        Td.init(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        registerListenersOnce()
        if (Td.ready) showTab(Screen.SOURCES) else render()
    }

    private fun registerListenersOnce() {
        if (listenersRegistered) return
        listenersRegistered = true
        Td.authListeners.add { state ->
            val act = currentActivity ?: return@add
            act.runOnUiThread {
                if (state is TdApi.AuthorizationStateReady) {
                    if (!Store.cacheCleanupV04Done) {
                        Store.cacheCleanupV04Done = true
                        Store.save()
                        val freed = Td.cleanupCache(Store.cacheMode, act.protectedFileIds())
                        if (Store.cacheMode == "favorites") act.downloadFavorites()
                        Logg.log("v0.4 first-launch cache cleanup freed ~$freed")
                    }
                    if (act.screen == Screen.AUTH) act.showTab(Screen.SOURCES)
                    // Restore mini-player if a queue was saved.
                    if (Store.loadQueue() != null) Playback.ensureService(act)
                    act.checkPinnedNew(force = true)
                } else if (act.screen != Screen.AUTH && act.screen != Screen.LANGUAGE && !Td.ready) {
                    act.screen = Screen.AUTH
                    act.render()
                } else if (act.screen == Screen.AUTH) {
                    act.render()
                }
            }
        }
        Td.chatsListeners.add {
            // Debounced in Td; update only the list, never rebuild the screen
            // (keeps search focus and scroll position during sync).
            val act = currentActivity ?: return@add
            act.runOnUiThread { if (act.screen == Screen.ADD_SOURCES) act.refreshSources() }
        }
        Playback.listeners.add {
            val act = currentActivity ?: return@add
            act.runOnUiThread {
                act.renderMiniPlayer()
                if (act.screen == Screen.PLAYER) act.renderContent()
                // EFFECTS: never rebuild around a live GLSurfaceView.
                if (act.screen == Screen.EFFECTS) act.updateEffectsTitles()
                if (act.screen == Screen.SOURCES) act.refreshContinue()
                if (act.screen == Screen.TRACKS || act.screen == Screen.PLAYLIST_TRACKS) {
                    act.trackAdapter?.notifyDataSetChanged()
                }
                Playback.noticeMessage?.let {
                    act.toast(it)
                    Playback.noticeMessage = null
                }
                Playback.errorMessage?.let {
                    act.toast(it)
                    Playback.errorMessage = null
                }
            }
        }
        Td.messageListeners.add { msg ->
            val act = currentActivity ?: return@add
            act.runOnUiThread { act.onTelegramMessage(msg) }
        }
    }

    private fun applyWindowColors() {
        window.statusBarColor = Th.bg
        window.navigationBarColor = Th.bg
        var flags = window.decorView.systemUiVisibility
        flags = if (Th.isLight) {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        } else {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        window.decorView.systemUiVisibility = flags
    }

    /** Ambient animation allowed: setting on, no battery saver, system animators on. */
    private fun ambientAllowed(): Boolean {
        if (Store.themeAnimation != "on") return false
        val pm = getSystemService(PowerManager::class.java)
        if (pm?.isPowerSaveMode == true) return false
        val scale = Settings.Global.getFloat(
            contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        )
        return scale != 0f
    }

    /** Reactive wave: stays in reduced mode, off only when fully off / battery saver. */
    private fun waveAllowed(): Boolean {
        if (Store.themeAnimation == "off") return false
        val pm = getSystemService(PowerManager::class.java)
        return pm?.isPowerSaveMode != true
    }

    override fun onPause() {
        // No theme animation while the app is in the background.
        if (::bgView.isInitialized) bgView.animating = false
        shaderView?.onPause()
        Playback.persist()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (screen == Screen.EFFECTS) shaderView?.onResume()
        if (::bgView.isInitialized) updateBackgroundMode()
    }

    /** Animation runs only on the full player / effects screen. */
    private fun updateBackgroundMode() {
        val playerScreen = screen == Screen.PLAYER || screen == Screen.EFFECTS
        // GLSurfaceView surface sits below the window; the opaque
        // theme background would cover the shader entirely.
        bgView.visibility = if (screen == Screen.EFFECTS) View.INVISIBLE else View.VISIBLE
        bgView.playerMode = playerScreen
        bgView.reducedMode = Store.themeAnimation == "reduced"
        bgView.animating = playerScreen && ambientAllowed()
        if (screen == Screen.EFFECTS) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            Screen.EFFECTS -> { screen = Screen.PLAYER; render() }
            Screen.PLAYER -> showTab(tab)
            Screen.TRACKS, Screen.ROOMS -> showTab(Screen.SOURCES)
            Screen.ADD_SOURCES -> showTab(Screen.SETTINGS)
            Screen.PLAYLIST_TRACKS -> showTab(Screen.PLAYLISTS)
            else -> super.onBackPressed()
        }
    }

    override fun onDestroy() {
        ticker?.let { handler.removeCallbacks(it) }
        if (currentActivity === this) currentActivity = null
        Playback.persist()
        super.onDestroy()
    }

    private fun startTicker() {
        ticker = object : Runnable {
            override fun run() {
                if (screen == Screen.PLAYER) updatePlayerProgress()
                updateBackgroundMode()
                sleepChip?.text = sleepLabel()
                renderMiniPlayer()
                handler.postDelayed(this, 1000)
            }
        }
        handler.postDelayed(ticker!!, 1000)
    }

    // ---------- helpers ----------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    /** Blend two colours; used to derive a readable outline in every theme. */
    private fun blend(a: Int, b: Int, frac: Float): Int {
        fun ch(shift: Int): Int {
            val ca = (a shr shift) and 0xFF
            val cb = (b shr shift) and 0xFF
            return (ca + (cb - ca) * frac).toInt().coerceIn(0, 255)
        }
        return Color.rgb(ch(16), ch(8), ch(0))
    }

    /** Outline that stays visible on light themes too (not colour-only). */
    private fun strongOutline(): Int = blend(Th.outline, Th.textPrimary, 0.45f)

    private fun rounded(
        color: Int, radius: Int, stroke: Int? = null, strokeWidthDp: Int = 1
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != null) {
                setStroke(
                    dp(strokeWidthDp),
                    if (stroke == Th.outline) strongOutline() else stroke
                )
            }
        }

    /** Unified type scale (v0.4): normal grotesque, no condensed look,
     *  sizes stepped down so large system font scale does not break layout. */
    private fun text(s: String, size: Float, color: Int = Th.textPrimary, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = when {
                size >= 36f -> 30f
                size >= 26f -> 22f
                size >= 24f -> 21f
                size >= 20f -> 18f
                size >= 18f -> 16f
                size >= 16f -> 15f
                size >= 15f -> 14f
                size >= 14f -> 13f
                size >= 13f -> 12.5f
                size >= 12f -> 11.5f
                else -> size
            }
            setTextColor(color)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            includeFontPadding = false
        }

    private fun pillButton(label: String, selected: Boolean, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            typeface = Typeface.DEFAULT
            textSize = 13f
            maxLines = 1
            setTextColor(if (selected) Th.onAccent else Th.textPrimary)
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = if (selected) {
                rounded(Th.accent, 999, blend(Th.accent, Th.textPrimary, 0.35f), 2)
            } else {
                rounded(Th.surface, 999, Th.outline)
            }
            minHeight = dp(36)
            minimumHeight = dp(36)
            setPadding(dp(13), dp(4), dp(13), dp(4))
            setOnClickListener { onClick() }
        }

    private fun primaryButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Th.onAccent)
            background = rounded(Th.accent, 999, blend(Th.accent, Th.textPrimary, 0.35f), 2)
            minHeight = dp(52)
            setOnClickListener { onClick() }
        }

    private fun input(hintRes: Int, type: Int): EditText = EditText(this).apply {
        hint = getString(hintRes)
        setHintTextColor(Th.textSecondary)
        setTextColor(Th.textPrimary)
        typeface = Typeface.DEFAULT
        textSize = 15f
        inputType = type
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                rounded(Th.surface, 999, Th.accent, 2)
            )
            addState(intArrayOf(), rounded(Th.surface, 999, Th.outline))
        }
        setPadding(dp(18), dp(10), dp(18), dp(10))
    }

    private fun scrollColumn(): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(col, ViewGroup.LayoutParams(-1, -2))
        }
        return scroll to col
    }

    private fun showTab(s: Screen) {
        tab = s
        screen = s
        render()
    }

    private fun render() {
        updateBackgroundMode()
        renderContent()
        renderMiniPlayer()
        renderTabs()
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        tabBar.orientation = LinearLayout.HORIZONTAL
        tabBar.background = rounded(Th.bgElevated, 999, Th.outline)
        tabBar.setPadding(dp(6), dp(6), dp(6), dp(6))
        tabBar.elevation = dp(8).toFloat()
        val inApp = Td.ready && screen != Screen.AUTH && screen != Screen.PLAYER && screen != Screen.EFFECTS && screen != Screen.LANGUAGE
        tabBar.visibility = if (inApp) View.VISIBLE else View.GONE
        if (!inApp) return
        val items = listOf(
            Triple(Screen.SOURCES, R.string.tab_sources, Icon.LAYERS),
            Triple(Screen.PLAYLISTS, R.string.tab_playlists, Icon.LIST),
            Triple(Screen.CACHE, R.string.tab_cache, Icon.CACHE),
            Triple(Screen.SETTINGS, R.string.tab_settings, Icon.SETTINGS)
        )
        for ((s, labelRes, icon) in items) {
            val selected = tab == s
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = if (selected) rounded(Th.accentSoft, 999, Th.accent, 2)
                else rounded(Color.TRANSPARENT, 999)
                isClickable = true
                setOnClickListener { showTab(s) }
            }
            val iconView = object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, icon, width / 2f, height / 2f, dp(19).toFloat(),
                        if (selected) Th.accent else Th.textSecondary)
                }
            }
            item.addView(iconView, LinearLayout.LayoutParams(dp(24), dp(22)))
            item.addView(text(
                getString(labelRes), 10.5f,
                if (selected) Th.accent else Th.textSecondary, selected
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            })
            tabBar.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply {
                leftMargin = dp(2); rightMargin = dp(2)
            })
        }
    }

    private fun renderMiniPlayer() {
        miniPlayer.removeAllViews()
        val t = Playback.current
        val show = t != null && Td.ready && screen != Screen.PLAYER && screen != Screen.EFFECTS && screen != Screen.AUTH && screen != Screen.LANGUAGE
        miniPlayer.visibility = if (show) View.VISIBLE else View.GONE
        if (!show || t == null) return
        miniPlayer.orientation = LinearLayout.HORIZONTAL
        miniPlayer.gravity = Gravity.CENTER_VERTICAL
        miniPlayer.background = rounded(Th.surface, 22, Th.outline)
        miniPlayer.elevation = dp(6).toFloat()
        val lp = LinearLayout.LayoutParams(-1, dp(68))
        lp.setMargins(dp(12), dp(4), dp(12), dp(2))
        miniPlayer.layoutParams = lp
        miniPlayer.setPadding(dp(10), dp(8), dp(4), dp(8))
        miniPlayer.addView(
            CoverView(this, t.title + t.performer, t.thumbFileId, t.miniThumb, 14),
            LinearLayout.LayoutParams(dp(52), dp(52))
        )
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        titles.addView(text(t.title, 15f, Th.textPrimary, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titles.addView(text(
            when {
                Playback.sleepEndsAtMs > 0 -> getString(
                    R.string.sleep_remaining, formatMs(Playback.sleepRemainingMs)
                )
                Playback.sleepAtTrackEnd -> getString(R.string.sleep_timer) + ": " +
                    getString(R.string.sleep_end_track)
                Playback.isBuffering -> getString(R.string.buffering)
                else -> listOf(t.performer, t.sourceTitle)
                    .filter { it.isNotBlank() }.joinToString(" · ")
            },
            12f, Th.textSecondary
        ).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        miniPlayer.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        miniPlayer.addView(IconBtn(this, Icon.PREV, Th.textPrimary, getString(R.string.prev_track), 22) {
            Playback.previous()
        })
        miniPlayer.addView(playButton(48) { Playback.toggle() })
        miniPlayer.addView(IconBtn(this, Icon.NEXT, Th.textPrimary, getString(R.string.next_track), 22) {
            Playback.next()
        })
        miniPlayer.setOnClickListener {
            screen = Screen.PLAYER
            render()
        }
    }

    private fun iconButton(
        icon: Icon, color: Int = Th.textPrimary, descRes: Int = R.string.more_actions,
        iconSizeDp: Int = 24, onClick: () -> Unit
    ): View = IconBtn(this, icon, color, getString(descRes), iconSizeDp, onClick)

    private fun playButton(sizeDp: Int, onClick: () -> Unit): View {
        val btn = object : View(this) {
            init {
                isClickable = true
                isFocusable = true
                contentDescription = getString(
                    if (Playback.isPlaying) R.string.pause_track else R.string.play_track
                )
                setOnClickListener { onClick() }
            }

            override fun onMeasure(w: Int, h: Int) {
                val size = dp(sizeDp)
                setMeasuredDimension(resolveSize(size, w), resolveSize(size, h))
            }

            override fun drawableStateChanged() {
                super.drawableStateChanged()
                invalidate()
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                val r = minOf(width, height) / 2f
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    shader = android.graphics.LinearGradient(
                        0f, 0f, width.toFloat(), height.toFloat(),
                        Th.waveform, Th.accent,
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    if (isPressed) alpha = 200
                }
                if (sizeDp > 56 && Playback.isPlaying &&
                    Store.themeAnimation == "on"
                ) {
                    val phase = (System.currentTimeMillis() % 1800) / 1800f
                    val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = dp(2).toFloat()
                        color = Th.accent
                        alpha = ((1f - phase) * 130).toInt()
                    }
                    canvas.drawCircle(width / 2f, height / 2f, r + dp(3) + phase * dp(9), ring)
                    postInvalidateDelayed(50)
                }
                canvas.drawCircle(width / 2f, height / 2f, r - dp(1), p)
                drawIcon(
                    canvas,
                    if (Playback.isPlaying) Icon.PAUSE else Icon.PLAY,
                    width / 2f + if (Playback.isPlaying) 0f else dp(2).toFloat(),
                    height / 2f,
                    dp(if (sizeDp > 56) 32 else 24).toFloat(),
                    Th.onAccent
                )
            }
        }
        btn.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return btn
    }

    private fun disposeShader() {
        val v = shaderView ?: return
        shaderView = null
        runCatching { v.onPause() }
            .onFailure { Logg.log("ShaderFx dispose failed: ${it.javaClass.simpleName}: ${it.message}") }
        (v.parent as? ViewGroup)?.removeView(v)
    }

    private fun renderContent() {
        if (screen != Screen.EFFECTS) disposeShader()
        content.removeAllViews()
        val view = when (screen) {
            Screen.LANGUAGE -> languageView()
            Screen.AUTH -> authView()
            Screen.SOURCES -> homeView()
            Screen.ADD_SOURCES -> addSourcesView()
            Screen.ROOMS -> roomsView()
            Screen.TRACKS -> tracksView()
            Screen.PLAYLISTS -> playlistsView()
            Screen.PLAYLIST_TRACKS -> playlistTracksView()
            Screen.CACHE -> cacheView()
            Screen.SETTINGS -> settingsView()
            Screen.PLAYER -> playerView()
            Screen.EFFECTS -> effectsView()
        }
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
        renderMiniPlayer()
        renderTabs()
    }

    // ---------- language (first launch, before registration) ----------
    private fun languageView(): View {
        val (scroll, col) = scrollColumn()
        col.setPadding(dp(22), dp(36), dp(22), dp(24))
        val logoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        logoRow.addView(LogoView(this, 56), LinearLayout.LayoutParams(dp(56), dp(56)))
        logoRow.addView(text(getString(R.string.app_name), 36f, Th.textPrimary, true).apply {
            setPadding(dp(14), 0, 0, 0)
        })
        col.addView(logoRow)
        col.addView(WaveStrip(this, 3), LinearLayout.LayoutParams(-1, dp(44)).apply {
            topMargin = dp(14); bottomMargin = dp(18)
        })
        col.addView(text(getString(R.string.choose_language), 24f, Th.textPrimary, true))
        col.addView(text(getString(R.string.choose_language_sub), 14f, Th.textSecondary).apply {
            setPadding(0, dp(6), 0, dp(20))
        })
        // Language names in their own language, English (main) first.
        val languages = listOf(
            "en" to "English",
            "uk" to "Українська",
            "ru" to "Русский",
            "pl" to "Polski"
        )
        for ((code, label) in languages) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(Th.surface, 20, Th.outline)
                setPadding(dp(18), dp(16), dp(14), dp(16))
                isClickable = true
                setOnClickListener { selectLanguage(code) }
            }
            row.addView(object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, Icon.GLOBE, width / 2f, height / 2f,
                        dp(22).toFloat(), Th.accent)
                }
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            row.addView(text(label, 18f, Th.textPrimary, true).apply {
                setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, Icon.CHEVRON_RIGHT, width / 2f, height / 2f,
                        dp(20).toFloat(), Th.textSecondary)
                }
            }, LinearLayout.LayoutParams(dp(26), dp(30)))
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        return scroll
    }

    private fun selectLanguage(code: String) {
        Store.language = code
        Store.languageChosen = true
        Store.save()
        Logg.log("Language chosen: $code")
        recreate() // attachBaseContext applies locale; then login or home
    }

    // ---------- auth ----------
    private fun authView(): View {
        val (scroll, col) = scrollColumn()
        val logoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        logoRow.addView(LogoView(this, 52), LinearLayout.LayoutParams(dp(52), dp(52)))
        logoRow.addView(text(getString(R.string.app_name), 34f, Th.textPrimary, true).apply {
            setPadding(dp(14), 0, 0, 0)
        })
        col.addView(logoRow)
        col.addView(text(getString(R.string.tagline), 15f, Th.textSecondary).apply {
            setPadding(0, dp(2), 0, dp(6))
        })
        col.addView(WaveStrip(this, 5), LinearLayout.LayoutParams(-1, dp(40)).apply {
            bottomMargin = dp(16)
        })
        when (val state = Td.authState) {
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                col.addView(text(getString(R.string.welcome_title), 20f, Th.textPrimary, true))
                col.addView(text(getString(R.string.welcome_body), 15f, Th.textSecondary).apply {
                    setPadding(0, dp(8), 0, dp(20))
                })
                val phone = input(R.string.phone_hint, InputType.TYPE_CLASS_PHONE)
                col.addView(phone, LinearLayout.LayoutParams(-1, -2))
                val btn = primaryButton(getString(R.string.send_code)) {
                    val number = phone.text.toString().trim()
                    if (number.length < 7) {
                        toast(getString(R.string.err_phone)); return@primaryButton
                    }
                    setStatus(getString(R.string.loading))
                    Td.send(TdApi.SetAuthenticationPhoneNumber(number, null)) { r ->
                        if (r is TdApi.Error) setStatus(Td.humanError(r)) else setStatus(null)
                    }
                }
                col.addView(btn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            }
            is TdApi.AuthorizationStateWaitCode -> {
                col.addView(text(getString(R.string.code_body), 15f, Th.textSecondary).apply {
                    setPadding(0, 0, 0, dp(16))
                })
                val code = input(R.string.code_hint, InputType.TYPE_CLASS_NUMBER)
                col.addView(code, LinearLayout.LayoutParams(-1, -2))
                col.addView(primaryButton(getString(R.string.confirm)) {
                    Td.send(TdApi.CheckAuthenticationCode(code.text.toString().trim())) { r ->
                        if (r is TdApi.Error) setStatus(Td.humanError(r))
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                col.addView(text(
                    getString(R.string.password_body, state.passwordHint ?: ""),
                    15f, Th.textSecondary
                ).apply { setPadding(0, 0, 0, dp(16)) })
                val pass = input(
                    R.string.password_hint,
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                )
                col.addView(pass, LinearLayout.LayoutParams(-1, -2))
                col.addView(primaryButton(getString(R.string.confirm)) {
                    Td.send(TdApi.CheckAuthenticationPassword(pass.text.toString())) { r ->
                        if (r is TdApi.Error) setStatus(Td.humanError(r))
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            }
            is TdApi.AuthorizationStateWaitRegistration ->
                col.addView(text(getString(R.string.err_not_registered), 16f, Th.textSecondary))
            else -> {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(ProgressBar(this).apply {
                    indeterminateTintList = android.content.res.ColorStateList.valueOf(Th.accent)
                })
                row.addView(text(getString(R.string.connecting), 16f, Th.textSecondary).apply {
                    setPadding(dp(12), 0, 0, 0)
                })
                col.addView(row)
            }
        }
        statusText?.let {
            col.addView(text(it, 15f, Th.error).apply {
                setPadding(0, dp(16), 0, 0)
            })
        }
        return scroll
    }

    private fun setStatus(msg: String?) {
        statusText = msg
        if (screen == Screen.AUTH) renderContent()
    }

    // ---------- sources ----------
    /** Virtualized source rows: ListView recycles ~a screenful of views. */
    private inner class SourceAdapter(var items: List<Source>) : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Source = items[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val source = items[position]
            val row = convertView as? LinearLayout ?: (sourceRow(source) as LinearLayout)
            bindSourceRow(row, source)
            return row
        }
    }

    private fun kindMatches(s: Source): Boolean = when (sourceFilter) {
        null -> true
        SourceKind.GROUP -> s.kind == SourceKind.GROUP || s.kind == SourceKind.ROOM
        else -> s.kind == sourceFilter
    }

    /** Pinned sources visible under the current filter/search, in pin order. */
    private fun pinnedVisible(
        query: String = sourceQuery, applyKindFilter: Boolean = true
    ): List<Source> = Store.pinned
        .filter { it.title.isNotBlank() }
        .map { it.toSource() }
        .filter {
            (!applyKindFilter || kindMatches(it)) &&
                (query.isEmpty() || it.title.contains(query, true))
        }

    private fun filteredSources(): List<Source> {
        val shownPinned = pinnedVisible().map { it.key }.toSet()
        return Td.sources().filter { s ->
            s.key !in shownPinned && kindMatches(s) &&
                Store.kindVisible(s.kind) &&
                (Store.selectedFolderIds.isEmpty() ||
                    s.folderIds.any { it in Store.selectedFolderIds }) &&
                (sourceQuery.isEmpty() || s.title.contains(sourceQuery, true))
        }
    }

    fun togglePinWithFeedback(source: Source) {
        val nowPinned = Store.togglePin(source)
        toast(getString(
            if (nowPinned) R.string.pin_done else R.string.unpin_done, source.title
        ))
    }

    /** Pinned quick-access section above the source list. */
    private fun refreshPinned() {
        val section = pinnedSection ?: return
        section.removeAllViews()
        val pinned = pinnedVisible()
        if (pinned.isEmpty()) {
            if (Store.pinned.isEmpty() && sourceQuery.isEmpty() && sourceFilter == null) {
                section.addView(text(getString(R.string.pin_hint), 13f, Th.textSecondary).apply {
                    setPadding(dp(2), dp(2), dp(2), dp(10))
                })
            }
            return
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), 0, dp(8))
        }
        header.addView(object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                drawIcon(canvas, Icon.PIN_FILLED, width / 2f, height / 2f, dp(16).toFloat(), Th.accent)
            }
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        header.addView(text(
            getString(R.string.pinned) + " · " + pinned.size, 14f, Th.textPrimary, true
        ).apply { setPadding(dp(6), 0, 0, 0) })
        section.addView(header)
        val cards = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (source in pinned) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(Th.accentSoft, 20, Th.accent)
                setPadding(dp(12), dp(10), dp(2), dp(10))
                isClickable = true
                setOnClickListener { openSource(source) }
                setOnLongClickListener {
                    togglePinWithFeedback(source)
                    refreshSources()
                    true
                }
            }
            card.addView(AvatarView(this, source.title, 42),
                LinearLayout.LayoutParams(dp(42), dp(42)))
            val titles = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }
            titles.addView(text(source.title, 14f, Th.textPrimary, true).apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            titles.addView(text(source.subtitle, 11f, Th.textSecondary).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            card.addView(titles, LinearLayout.LayoutParams(dp(104), -2))
            card.addView(IconBtn(
                this, Icon.PIN_FILLED, Th.accent, getString(R.string.unpin_source), 20
            ) {
                togglePinWithFeedback(source)
                refreshSources()
            })
            cards.addView(card, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        }
        section.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(cards)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    /** Refresh list + loading status in place; header/search stay untouched. */
    private fun refreshSources() {
        refreshContinue()
        val adapter = sourcesAdapter
        if (adapter == null) {
            renderContent()
            return
        }
        refreshPinned()
        val filtered = filteredSources()
        adapter.items = filtered
        adapter.notifyDataSetChanged()
        sourcesStatus?.text = when {
            filtered.isEmpty() && Td.chatsLoading ->
                getString(R.string.sources_loading, Td.loadedChatCount)
            filtered.isEmpty() -> getString(R.string.no_sources)
            !Td.chatsExhausted ->
                getString(R.string.sources_loading, Td.loadedChatCount)
            else -> ""
        }
        sourcesStatus?.visibility =
            if (sourcesStatus?.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    /** Home hero in the concept style: gradient card, wave, library stats. */
    private fun heroCard(): View {
        val card = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Th.surfaceVariant, Th.surface, Th.accentSoft)
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Th.outline)
            }
            elevation = dp(4).toFloat()
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(12))
        }
        inner.addView(text(getString(R.string.hero_title), 20f, Th.textPrimary, true))
        inner.addView(text(getString(R.string.hero_sub), 13f, Th.textSecondary).apply {
            setPadding(0, dp(4), 0, dp(2))
        })
        inner.addView(WaveStrip(this, 11), LinearLayout.LayoutParams(-1, dp(34)))
        val stats = listOf(
            getString(R.string.pinned) + ": " + Store.pinned.size,
            getString(R.string.favorites) + ": " + Store.favorites.size,
            getString(R.string.sources_loaded, Td.loadedChatCount)
        ).joinToString("  ·  ")
        inner.addView(text(stats, 12f, Th.accent, true))
        card.addView(inner, FrameLayout.LayoutParams(-1, -2))
        return card
    }

    /** "Continue listening" card when a queue exists (playing or saved). */
    fun refreshContinue() {
        val section = continueSection ?: return
        if (screen != Screen.SOURCES) return
        section.removeAllViews()
        val saved = if (Playback.current == null) Store.loadQueue() else null
        val track = Playback.current ?: saved?.first?.getOrNull(saved.second) ?: return
        val header = text(
            getString(R.string.continue_listening), 14f, Th.textPrimary, true
        ).apply { setPadding(dp(2), dp(12), 0, dp(8)) }
        section.addView(header)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Th.accentSoft, 22, Th.accent)
            elevation = dp(4).toFloat()
            setPadding(dp(12), dp(10), dp(6), dp(10))
            isClickable = true
            setOnClickListener { openPlayerFromContinue(saved) }
        }
        card.addView(
            CoverView(this, track.title + track.performer, track.thumbFileId, track.miniThumb, 16),
            LinearLayout.LayoutParams(dp(56), dp(56))
        )
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        titles.addView(text(track.title, 16f, Th.textPrimary, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titles.addView(text(
            listOf(track.performer, track.sourceTitle)
                .filter { it.isNotBlank() }.joinToString(" · "),
            12f, Th.textSecondary
        ).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        card.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(playButton(52) {
            if (Playback.current != null) {
                Playback.toggle()
                refreshContinue()
            } else if (saved != null) {
                Playback.playQueue(this, saved.first, saved.second)
            }
        })
        section.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
    }

    private fun openPlayerFromContinue(saved: Triple<List<Track>, Int, Long>?) {
        if (Playback.current != null) {
            screen = Screen.PLAYER
            render()
        } else if (saved != null) {
            // Restore the saved queue (paused at saved position), then open player.
            Playback.ensureService(this)
            handler.postDelayed({
                if (Playback.current != null) {
                    screen = Screen.PLAYER
                    render()
                }
            }, 600)
        }
    }


    private var homeQuery = ""

    /**
     * Home (v0.4.1): only pinned places where music comes from.
     * All chats/groups/bots live in Settings -> Add sources; home never
     * waits for the full chat list, pinned snapshots show instantly.
     */
    private fun homeView(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), 0)
            setBackgroundColor(Color.TRANSPARENT)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(LogoView(this, 40), LinearLayout.LayoutParams(dp(40), dp(40)))
        titleRow.addView(text(getString(R.string.app_name), 24f, Th.textPrimary, true).apply {
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(iconButton(Icon.PALETTE, Th.textSecondary, R.string.appearance) {
            showTab(Screen.SETTINGS)
        })
        col.addView(titleRow)

        val pinned = pinnedVisible(homeQuery, applyKindFilter = false)
        if (Store.pinned.isNotEmpty()) {
            val search = input(R.string.search_pinned, InputType.TYPE_CLASS_TEXT)
            search.setText(homeQuery)
            search.setSelection(homeQuery.length)
            search.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) {
                    val q = e?.toString() ?: ""
                    if (q != homeQuery) {
                        homeQuery = q
                        handler.postDelayed({
                            if (screen == Screen.SOURCES && homeQuery == q) renderContent()
                        }, 300)
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            col.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(12); bottomMargin = dp(10)
            })
            col.addView(text(
                getString(R.string.pinned) + " · " + pinned.size,
                14f, Th.textPrimary, true
            ).apply { setPadding(dp(2), 0, 0, dp(8)) })
        }

        if (pinned.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(18), dp(36), dp(18), dp(18))
            }
            empty.addView(text(
                getString(R.string.home_empty_title), 18f, Th.textPrimary, true
            ).apply { gravity = Gravity.CENTER })
            empty.addView(text(
                getString(R.string.home_empty_body), 13f, Th.textSecondary
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(18))
            })
            empty.addView(primaryButton(getString(R.string.add_sources)) {
                tab = Screen.SETTINGS
                screen = Screen.ADD_SOURCES
                render()
            }, LinearLayout.LayoutParams(-1, -2))
            col.addView(empty)
        } else {
            val adapter = SourceAdapter(pinned)
            homeAdapter = adapter
            handler.post { checkPinnedNew() }
            val list = ListView(this).apply {
                this.adapter = adapter
                divider = null
                dividerHeight = dp(8)
                setBackgroundColor(Color.TRANSPARENT)
                isVerticalScrollBarEnabled = true
                clipToPadding = false
                setPadding(0, 0, 0, dp(10))
            }
            col.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return col
    }

    private fun addSourcesView(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), 0)
            setBackgroundColor(Color.TRANSPARENT)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(iconButton(Icon.CHEVRON_RIGHT, Th.textPrimary, R.string.back, 26) {
            showTab(Screen.SETTINGS)
        }.apply { rotation = 180f })
        val headTitles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headTitles.addView(text(getString(R.string.add_sources), 22f, Th.textPrimary, true))
        headTitles.addView(text(getString(R.string.add_sources_body), 12f, Th.textSecondary))
        titleRow.addView(headTitles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(titleRow)
        continueSection = null
        val search = input(R.string.search_sources, InputType.TYPE_CLASS_TEXT)
        search.setText(sourceQuery)
        search.setSelection(sourceQuery.length)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString() ?: ""
                if (q != sourceQuery) {
                    sourceQuery = q
                    handler.postDelayed({
                        if (screen == Screen.ADD_SOURCES && sourceQuery == q) {
                            refreshSources()
                            if (q.length >= 2) Td.searchChats(q)
                        }
                    }, 350)
                }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        col.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10); bottomMargin = dp(8)
        })

        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val filters: List<Pair<SourceKind?, Int>> = listOf(
            null to R.string.filter_all,
            SourceKind.GROUP to R.string.filter_groups,
            SourceKind.CHANNEL to R.string.filter_channels,
            SourceKind.BOT to R.string.filter_bots,
            SourceKind.PRIVATE to R.string.filter_private,
            SourceKind.SAVED to R.string.filter_saved
        )
        for ((kind, labelRes) in filters) {
            val selected = sourceFilter == kind ||
                (kind == SourceKind.GROUP && sourceFilter == SourceKind.ROOM)
            val chip = pillButton(getString(labelRes), selected) {
                sourceFilter = kind
                renderContent()
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val pinned = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pinnedSection = pinned
        col.addView(pinned)
        val status = text("", 13f, Th.textSecondary).apply {
            setPadding(dp(2), 0, 0, dp(4))
        }
        sourcesStatus = status
        col.addView(status)

        val adapter = SourceAdapter(emptyList())
        sourcesAdapter = adapter
        val list = ListView(this).apply {
            this.adapter = adapter
            divider = null
            dividerHeight = dp(8)
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(10))
        }
        col.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        refreshSources()
        return col
    }

    private fun roomsView(): View {
        val group = roomsGroup
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), 0)
            setBackgroundColor(Color.TRANSPARENT)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(iconButton(Icon.CHEVRON_RIGHT, Th.textPrimary, R.string.back, 26) {
            showTab(Screen.SOURCES)
        }.apply { rotation = 180f })
        val groupTitles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        groupTitles.addView(text(group?.title ?: "", 20f, Th.textPrimary, true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        groupTitles.addView(text(getString(R.string.type_rooms), 12f, Th.textSecondary))
        header.addView(groupTitles, LinearLayout.LayoutParams(0, -2, 1f))
        if (group != null) {
            val pinnedNow = Store.isPinned(group)
            header.addView(iconButton(
                if (pinnedNow) Icon.PIN_FILLED else Icon.PIN,
                if (pinnedNow) Th.accent else Th.textSecondary,
                if (pinnedNow) R.string.unpin_source else R.string.pin_source
            ) {
                togglePinWithFeedback(group)
                renderContent()
            })
        }
        col.addView(header)
        col.addView(
            text(
                when {
                    roomsLoading -> getString(R.string.loading_rooms)
                    roomsError != null -> roomsError!!
                    roomsList.isEmpty() -> getString(R.string.no_rooms)
                    else -> getString(R.string.rooms_count, roomsList.size)
                },
                13f, Th.textSecondary
            ).apply { setPadding(dp(2), dp(8), 0, dp(8)) }
        )
        val list = ListView(this).apply {
            adapter = SourceAdapter(roomsList)
            divider = null
            dividerHeight = dp(8)
            setBackgroundColor(Color.TRANSPARENT)
            clipToPadding = false
            setPadding(0, 0, 0, dp(10))
        }
        col.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        return col
    }

    private fun sourceRow(source: Source): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Th.surface, 20, Th.outline)
            setPadding(dp(12), dp(10), dp(2), dp(10))
            isClickable = true
        }
        row.addView(AvatarView(this, source.title, 50),
            LinearLayout.LayoutParams(dp(50), dp(50)))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        titles.addView(text(source.title, 16f, Th.textPrimary, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titles.addView(text(source.subtitle, 13f, Th.textSecondary).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val badge = text("", 11f, Th.onAccent, true).apply {
            background = rounded(Th.accent, 999, blend(Th.accent, Th.textPrimary, 0.35f), 1)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            visibility = View.GONE
        }
        row.addView(badge)
        val pinBtn = IconBtn(this, Icon.PIN, Th.textSecondary, getString(R.string.pin_source), 22) {}
        row.addView(pinBtn)
        row.addView(object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                drawIcon(canvas, Icon.CHEVRON_RIGHT, width / 2f, height / 2f,
                    dp(20).toFloat(), Th.textSecondary)
            }
        }, LinearLayout.LayoutParams(dp(26), dp(48)))
        row.tag = arrayOf(
            titles.getChildAt(0) as TextView,
            titles.getChildAt(1) as TextView,
            pinBtn,
            badge
        )
        bindSourceRow(row, source)
        return row
    }

    @Suppress("UNCHECKED_CAST")
    private fun bindSourceRow(row: LinearLayout, source: Source) {
        Store.refreshPinSnapshot(source)
        val parts = row.tag as Array<Any>
        (parts[0] as TextView).text = source.title
        (parts[1] as TextView).text = source.subtitle
        val badge = parts[3] as TextView
        val newCount = Store.newBadge(source)
        badge.visibility = if (newCount > 0) View.VISIBLE else View.GONE
        if (newCount > 0) badge.text = getString(R.string.new_tracks_badge, newCount)
        // Avatar initials depend on the title: swap in a fresh one on recycle.
        row.removeViewAt(0)
        row.addView(AvatarView(this, source.title, 50), 0,
            LinearLayout.LayoutParams(dp(50), dp(50)))
        val pinBtn = parts[2] as IconBtn
        val pinnedNow = Store.isPinned(source)
        pinBtn.icon = if (pinnedNow) Icon.PIN_FILLED else Icon.PIN
        pinBtn.iconColor = if (pinnedNow) Th.accent else Th.textSecondary
        pinBtn.contentDescription = getString(
            if (pinnedNow) R.string.unpin_source else R.string.pin_source
        )
        pinBtn.setOnClickListener {
            togglePinWithFeedback(source)
            if (screen == Screen.ADD_SOURCES) refreshSources() else renderContent()
        }
        pinBtn.invalidate()
        row.setOnClickListener { openSource(source) }
        row.setOnLongClickListener {
            togglePinWithFeedback(source)
            if (screen == Screen.ADD_SOURCES) refreshSources() else renderContent()
            true
        }
    }

    /**
     * "+N new" badges for pinned sources: one lightweight count query per
     * pinned source (SearchChatMessages limit 1), throttled, no heavy scan
     * and no notifications. Baseline is the total when last opened.
     */
    fun checkPinnedNew(force: Boolean = false) {
        if (!Td.ready || Store.pinned.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastPinnedCheckAt < 3 * 60_000) return
        lastPinnedCheckAt = now
        val queue = Store.pinned.toList()
        fun next(i: Int) {
            if (i >= queue.size) return
            val pin = queue[i]
            val topic = if (pin.topicId != 0) TdApi.MessageTopicForum(pin.topicId) else null
            Td.send(
                TdApi.SearchChatMessages(
                    pin.chatId, topic, "", null, 0, 0, 1, TdApi.SearchMessagesFilterAudio()
                )
            ) { r ->
                if (r is TdApi.FoundChatMessages) {
                    val mark = Store.sourceMarks[pin.key]
                    val badge = Logic.badgeNew(
                        r.totalCount, mark?.totalAtOpen ?: -1,
                        mark != null && mark.totalAtOpen >= 0
                    )
                    val updated = (mark ?: SourceMark()).copy(
                        newCount = badge, lastCheckedAt = System.currentTimeMillis()
                    )
                    if (updated != mark) {
                        Store.sourceMarks[pin.key] = updated
                        Store.save()
                        if (screen == Screen.SOURCES) homeAdapter?.notifyDataSetChanged()
                    }
                    Logg.log("Pinned check ${pin.title}: total ${r.totalCount}, new $badge")
                }
                next(i + 1)
            }
        }
        next(0)
    }

    /** Live Telegram messages: bot replies/new audio, pinned badge bumps. */
    fun onTelegramMessage(msg: TdApi.Message) {
        val source = currentSource
        val isAudio = msg.content is TdApi.MessageAudio
        if (screen == Screen.TRACKS && source != null && msg.chatId == source.chatId) {
            if (isAudio && !msg.isOutgoing) {
                Track.fromMessage(msg, source)?.let { t ->
                    if (knownMessageIds.add(t.messageId)) {
                        tracks.add(0, t)
                        tracksTotal += 1
                        Store.registerKnown(listOf(t))
                        if (trackQuery.isEmpty()) TrackCache.save(source, tracks, tracksTotal)
                        trackAdapter?.notifyDataSetChanged()
                        updateTracksStatus()
                        Logg.log("New track arrived in ${source.title}: ${t.title}")
                        if (source.kind == SourceKind.BOT && botMode(source) != "tracks") {
                            botNewTracks++
                            updateBotSegments(source)
                            toast(getString(R.string.bot_new_track_hint))
                        }
                    }
                }
            }
            if (source.kind == SourceKind.BOT) {
                botMsgFrom(msg)?.let { bm ->
                    val isNew = botMessages.none { it.messageId == bm.messageId }
                    botMessages.removeAll { it.messageId == bm.messageId }
                    botMessages.add(bm)
                    while (botMessages.size > 40) botMessages.removeAt(0)
                    if (!bm.outgoing) botBusy = false
                    if (isNew && !bm.outgoing && botMode(source) != "chat") {
                        botNewReplies++
                        updateBotSegments(source)
                    }
                    renderBotReplies()
                }
            }
            return
        }
        if (isAudio && !msg.isOutgoing) {
            // Bump the badge of a pinned source we are not looking at.
            val pin = Store.pinned.firstOrNull { it.chatId == msg.chatId && it.topicId == 0 }
            if (pin != null) {
                val mark = Store.sourceMarks[pin.key]
                if (mark != null && mark.totalAtOpen >= 0) {
                    Store.sourceMarks[pin.key] = mark.copy(newCount = mark.newCount + 1)
                    Store.save()
                    if (screen == Screen.SOURCES) homeAdapter?.notifyDataSetChanged()
                }
            }
        }
    }

    private fun openSource(source: Source) {
        if (source.isForum) {
            roomsGroup = source
            roomsList = emptyList()
            roomsError = null
            roomsLoading = true
            screen = Screen.ROOMS
            render()
            Td.loadRooms(source) { rooms, error ->
                roomsLoading = false
                if (rooms != null) roomsList = rooms else roomsError = error
                if (screen == Screen.ROOMS) renderContent()
            }
            return
        }
        currentSource = source
        tracks.clear()
        knownMessageIds.clear()
        tracksFromId = 0
        tracksTotal = 0
        tracksPages = 0
        trackQuery = ""
        cacheLoadedFor = null
        loadAllActive = false
        scanning = false
        botMessages.clear()
        botBusy = false
        botNewTracks = 0
        botNewReplies = 0
        savedTracksPos = 0; savedTracksTop = 0; savedBotScrollY = -1
        // Opening clears the badge; the baseline total is set on first page.
        Store.markOpened(source, -1)
        screen = Screen.TRACKS
        render()
        // Instant list from the local metadata cache, then refresh page 1.
        TrackCache.load(source) { cached ->
            if (currentSource?.key != source.key || screen != Screen.TRACKS) return@load
            if (cached != null && cached.tracks.isNotEmpty() && trackQuery.isEmpty()) {
                val fresh = cached.tracks.filter { knownMessageIds.add(it.messageId) }
                // Cache is older-or-equal: it goes after anything page 1
                // already delivered, deduped by message id.
                tracks.addAll(fresh)
                if (tracksTotal == 0) tracksTotal = cached.total
                cacheLoadedFor = source.key
                trackAdapter?.notifyDataSetChanged()
                updateTracksStatus(fromCache = true)
                Logg.log(
                    "Tracks ${source.title}: ${cached.tracks.size} from cache, " +
                        "total ${cached.total}"
                )
            }
        }
        loadTracks(firstPage = true)
        if (source.kind == SourceKind.BOT) loadBotHistory(source)
    }

    // ---------- tracks (virtualized, v0.6) ----------
    /**
     * One page of tracks. Pages append/prepend into the adapter list and
     * only notifyDataSetChanged() runs — the screen is never rebuilt, so a
     * ~3500-track room scrolls with a screenful of recycled rows instead
     * of 3500 live views (the v0.5 freeze/eject root cause).
     */
    private fun loadTracks(firstPage: Boolean = false) {
        val source = currentSource ?: return
        if (tracksLoading) return
        if (!firstPage && tracksFromId == 0L && tracksPages > 0) return
        tracksLoading = true
        updateTracksStatus()
        val topic = if (source.topicId != 0) TdApi.MessageTopicForum(source.topicId) else null
        Td.send(
            TdApi.SearchChatMessages(
                source.chatId, topic, trackQuery, null,
                if (firstPage) 0 else tracksFromId, 0, 50, TdApi.SearchMessagesFilterAudio()
            )
        ) { r ->
            tracksLoading = false
            if (currentSource?.key != source.key) return@send
            when (r) {
                is TdApi.FoundChatMessages -> {
                    tracksTotal = r.totalCount
                    tracksFromId = r.nextFromMessageId
                    tracksPages++
                    val page = r.messages.mapNotNull { m ->
                        Track.fromMessage(m, source)?.also { t ->
                            val content = m.content as TdApi.MessageAudio
                            synchronized(Td.files) { Td.files[t.fileId] = content.audio.audio }
                        }
                    }
                    val fresh = page.filter { knownMessageIds.add(it.messageId) }
                    if (firstPage && cacheLoadedFor == source.key) {
                        // Newest tracks that appeared since the cache was
                        // written belong at the head, in page order.
                        tracks.addAll(0, fresh)
                        if (tracks.size >= tracksTotal) tracksFromId = 0
                    } else {
                        tracks.addAll(fresh)
                    }
                    Store.registerKnown(page)
                    if (trackQuery.isEmpty()) {
                        if (firstPage) Store.markOpened(source, tracksTotal)
                        if (tracksPages % 5 == 0 || tracksFromId == 0L || firstPage) {
                            TrackCache.save(source, tracks, tracksTotal)
                        }
                    }
                    Logg.log(
                        "Tracks ${source.title}: page $tracksPages +${fresh.size} new, " +
                            "loaded ${tracks.size}/$tracksTotal"
                    )
                }
                is TdApi.Error -> {
                    loadAllActive = false
                    toast(getString(R.string.err_load_tracks, Td.humanError(r)))
                }
            }
            if (screen == Screen.TRACKS) {
                trackAdapter?.notifyDataSetChanged()
                updateTracksStatus()
                updatePositionLabel()
            }
            if (loadAllActive) {
                if (tracksFromId != 0L) {
                    loadTracks()
                } else {
                    loadAllActive = false
                    tracksListView?.setSelection(maxOf(0, tracks.size - 1))
                    updatePositionLabel()
                }
            }
        }
    }

    private fun updateTracksStatus(fromCache: Boolean = false) {
        val status = tracksStatus ?: return
        status.text = when {
            loadAllActive -> getString(R.string.loading_pages, tracks.size, tracksTotal)
            tracksLoading && tracks.isEmpty() -> getString(R.string.loading)
            fromCache -> getString(R.string.from_cache) + " " +
                getString(R.string.tracks_loaded_of, tracks.size, tracksTotal)
            tracks.isEmpty() -> getString(R.string.no_tracks)
            tracksTotal > 0 -> getString(R.string.tracks_loaded_of, tracks.size, tracksTotal)
            else -> ""
        }
        status.visibility = if (status.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun updatePositionLabel() {
        val label = positionLabel ?: return
        val list = tracksListView
        val total = if (tracksTotal > 0) tracksTotal else tracks.size
        val pos = if (list != null && tracks.isNotEmpty()) {
            (list.firstVisiblePosition + 1).coerceIn(1, maxOf(1, tracks.size))
        } else 0
        label.text = Logic.positionLabel(pos, total)
        label.visibility = if (tracks.size > 30) View.VISIBLE else View.GONE
    }

    /** Recycled track rows: ~a screenful of views for any list length. */
    private inner class TrackAdapter(
        var items: List<Track>,
        var playsByKey: Map<String, Int> = emptyMap(),
        var onLongPress: ((Track) -> Unit)? = null
    ) : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Track = items[position]
        override fun getItemId(position: Int): Long = items[position].messageId
        override fun hasStableIds(): Boolean = true
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: trackRowView()
            bindTrackRow(row, items[position], position, this)
            return row
        }
    }

    private fun trackRowView(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Th.surface, 18, Th.outline)
            setPadding(dp(10), dp(9), dp(2), dp(9))
            isClickable = true
        }
        val accentBar = View(this).apply {
            background = rounded(Th.accent, 999, blend(Th.accent, Th.textPrimary, 0.35f))
            visibility = View.GONE
        }
        row.addView(accentBar, LinearLayout.LayoutParams(dp(4), dp(54)).apply {
            rightMargin = dp(8)
        })
        val cover = CoverView(this, "", 0, "", 14)
        row.addView(cover, LinearLayout.LayoutParams(dp(54), dp(54)))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        val title = text("", 15f, Th.textPrimary, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val subtitle = text("", 12f, Th.textSecondary).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val chip = text("", 10f, Th.textSecondary, true).apply {
            background = rounded(Th.bgElevated, 999, Th.outline)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) }
        }
        titles.addView(title)
        titles.addView(subtitle)
        titles.addView(chip)
        row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val favBtn = IconBtn(this, Icon.HEART, Th.textSecondary, getString(R.string.favorites), 22) {}
        val plusBtn = IconBtn(this, Icon.PLUS, Th.textSecondary, getString(R.string.add_to_playlist), 22) {}
        row.addView(favBtn)
        row.addView(plusBtn)
        row.tag = arrayOf(accentBar, cover, title, subtitle, chip, favBtn, plusBtn)
        return row
    }

    @Suppress("UNCHECKED_CAST")
    private fun bindTrackRow(row: LinearLayout, track: Track, index: Int, adapter: TrackAdapter) {
        val parts = row.tag as Array<Any>
        val isCurrent = Playback.current?.key == track.key
        val unavailable = Playback.isUnavailable(track) || track.unavailable
        row.background = rounded(
            if (isCurrent) Th.accentSoft else Th.surface, 18,
            if (isCurrent) Th.accent else Th.outline,
            if (isCurrent) 2 else 1
        )
        (parts[0] as View).visibility = if (isCurrent) View.VISIBLE else View.GONE
        (parts[1] as CoverView).bind(track.title + track.performer, track.thumbFileId, track.miniThumb)
        (parts[2] as TextView).apply {
            text = track.title
            setTextColor(when {
                unavailable -> Th.textDisabled
                isCurrent -> Th.accent
                else -> Th.textPrimary
            })
        }
        val performer = track.performer.ifBlank { getString(R.string.unknown_artist) }
        val plays = adapter.playsByKey[track.key]
        (parts[3] as TextView).text = "$performer · ${formatDuration(track.durationSec)}" +
            if (plays != null) " · " + getString(R.string.plays_count, plays) else ""
        val file = Td.fileState(track.fileId)
        val (stateLabel, stateColor) = when {
            unavailable -> getString(R.string.unavailable_label) to Th.error
            file?.local?.isDownloadingCompleted == true ->
                getString(R.string.downloaded) to Th.success
            (file?.local?.downloadedPrefixSize ?: 0) > 0 ->
                getString(R.string.partial) to Th.accent
            else -> getString(R.string.online_only) to Th.textSecondary
        }
        (parts[4] as TextView).apply {
            text = stateLabel
            setTextColor(stateColor)
        }
        val fav = Store.isFavorite(track)
        val favBtn = parts[5] as IconBtn
        favBtn.icon = if (fav) Icon.HEART_FILLED else Icon.HEART
        favBtn.iconColor = if (fav) Th.accent else Th.textSecondary
        favBtn.setOnClickListener {
            val nowFav = Store.toggleFavorite(track)
            onFavoriteToggled(track, nowFav)
            adapter.notifyDataSetChanged()
            renderMiniPlayer()
        }
        favBtn.invalidate()
        (parts[6] as IconBtn).setOnClickListener { addToPlaylistDialog(track) }
        row.setOnClickListener {
            Playback.playQueue(this, adapter.items.toList(), index)
        }
        val longPress = adapter.onLongPress
        if (longPress != null) {
            row.setOnLongClickListener { longPress(track); true }
        } else {
            row.setOnLongClickListener(null)
            row.isLongClickable = false
        }
    }

    /** 2x2 cover collage for the tracks header, avatar when no covers yet. */
    private fun tracksCollage(source: Source): View {
        val covers = tracks.filter { it.thumbFileId != 0 || it.miniThumb.isNotEmpty() }
            .distinctBy { it.thumbFileId }.take(4)
        if (covers.size < 2) return AvatarView(this, source.title, 58)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (r in 0..1) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0..1) {
                val track = covers.getOrNull(r * 2 + c)
                val cell: View = if (track != null) {
                    CoverView(this, track.title + track.performer, track.thumbFileId, track.miniThumb, 8)
                } else {
                    CoverView(this, source.title + r + c, 0, "", 8)
                }
                row.addView(cell, LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    if (c == 0) rightMargin = dp(2)
                })
            }
            grid.addView(row, LinearLayout.LayoutParams(-2, -2).apply {
                if (r == 0) bottomMargin = dp(2)
            })
        }
        return grid
    }

    private fun tracksView(): View {
        val source = currentSource ?: return homeView()
        val isBotSource = source.kind == SourceKind.BOT
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), if (isBotSource) dp(8) else dp(16), dp(16), 0)
            setBackgroundColor(Color.TRANSPARENT)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(iconButton(Icon.CHEVRON_RIGHT, Th.textPrimary, R.string.back, 26) {
            showTab(Screen.SOURCES)
        }.apply { rotation = 180f })
        val collageDp = if (isBotSource) 44 else 58
        header.addView(tracksCollage(source),
            LinearLayout.LayoutParams(dp(collageDp), dp(collageDp)).apply { rightMargin = dp(12) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text(source.title, 19f, Th.textPrimary, true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titles.addView(text(
            source.subtitle + if (tracksTotal > 0) {
                " · " + getString(R.string.tracks_count, tracksTotal)
            } else "",
            13f, Th.textSecondary
        ))
        header.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val sourcePinned = Store.isPinned(source)
        header.addView(iconButton(
            if (sourcePinned) Icon.PIN_FILLED else Icon.PIN,
            if (sourcePinned) Th.accent else Th.textSecondary,
            if (sourcePinned) R.string.unpin_source else R.string.pin_source
        ) {
            togglePinWithFeedback(source)
            renderContent()
        })
        col.addView(header)

        // v0.7.4: bot sources switch between full-height Tracks and
        // full-height Bot chat instead of squeezing both into one
        // clipped column. Non-bots keep the plain track list.
        val botChatMode = isBotSource && botMode(source) == "chat"
        if (isBotSource) {
            val segment = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, dp(4))
            }
            val tracksBtn = pillButton(
                getString(R.string.bot_mode_tracks) +
                    if (botNewTracks > 0 && botChatMode) "  +$botNewTracks" else "",
                !botChatMode
            ) { if (botChatMode) setBotMode(source, "tracks") }
            val chatBtn = pillButton(
                getString(R.string.bot_mode_chat) +
                    if (botNewReplies > 0 && !botChatMode) "  +$botNewReplies" else "",
                botChatMode
            ) { if (!botChatMode) setBotMode(source, "chat") }
            botTracksSegment = tracksBtn
            botChatSegment = chatBtn
            segment.addView(tracksBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                rightMargin = dp(8)
            })
            segment.addView(chatBtn, LinearLayout.LayoutParams(0, dp(44), 1f))
            col.addView(segment)
        }
        if (botChatMode) {
            col.addView(botSection(source), LinearLayout.LayoutParams(-1, 0, 1f).apply {
                topMargin = dp(6); bottomMargin = dp(8)
            })
            col.addView(botInputRow(source), LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            })
            // Restore chat scroll if the user had scrolled up; a fresh
            // entry (savedBotScrollY < 0) lands on the latest reply.
            if (savedBotScrollY >= 0) {
                val y = savedBotScrollY
                botRepliesScroll?.post { botRepliesScroll?.scrollTo(0, y) }
            }
            return col
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, if (isBotSource) dp(6) else dp(12), 0, if (isBotSource) dp(6) else dp(10))
        }
        actions.addView(primaryButton(getString(R.string.play_all)) {
            if (tracks.isNotEmpty()) Playback.playQueue(this, tracks.toList(), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        actions.addView(pillButton(getString(R.string.shuffle_play), false) {
            if (tracks.isNotEmpty()) {
                Playback.playQueue(this, tracks.toList(), tracks.indices.random(), shuffle = true)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        actions.addView(pillButton(getString(R.string.scan_tracks), false) {
            scanSource(source)
        }, LinearLayout.LayoutParams(-2, -2))
        if (isBotSource) {
            for (i in 0 until actions.childCount) {
                (actions.getChildAt(i) as? Button)?.apply {
                    minHeight = dp(40); minimumHeight = dp(40)
                }
            }
        }
        col.addView(actions)

        val scanRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val scanText = text("", 13f, Th.accent, true)
        scanStatus = scanText
        scanRow.addView(scanText, LinearLayout.LayoutParams(0, -2, 1f))
        val cancelBtn = pillButton(getString(R.string.scan_cancel), false) {
            scanCancelled = true
        }
        cancelBtn.visibility = View.GONE
        scanCancelBtn = cancelBtn
        scanRow.addView(cancelBtn)
        scanRow.visibility = View.GONE
        scanRowView = scanRow
        col.addView(scanRow)

        val search = input(R.string.search_tracks, InputType.TYPE_CLASS_TEXT)
        search.setText(trackQuery)
        search.setSelection(trackQuery.length)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString() ?: ""
                if (q != trackQuery) {
                    trackQuery = q
                    handler.postDelayed({
                        if (screen == Screen.TRACKS && trackQuery == q) {
                            tracks.clear()
                            knownMessageIds.clear()
                            tracksFromId = 0
                            tracksPages = 0
                            cacheLoadedFor = null
                            loadAllActive = false
                            trackAdapter?.notifyDataSetChanged()
                            if (q.isEmpty()) {
                                // Back to the full list: cache + first page.
                                openSource(source)
                            } else {
                                loadTracks(firstPage = true)
                            }
                        }
                    }, 500)
                }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        col.addView(search, LinearLayout.LayoutParams(-1, if (isBotSource) dp(44) else -2).apply { bottomMargin = dp(6) })

        val status = text("", 13f, Th.textSecondary).apply {
            setPadding(dp(2), 0, 0, dp(8))
        }
        tracksStatus = status
        col.addView(status)

        val isBot = source.kind == SourceKind.BOT
        val adapter = TrackAdapter(tracks)
        trackAdapter = adapter
        val list = ListView(this).apply {
            this.adapter = adapter
            divider = null
            dividerHeight = dp(8)
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = true
            isFastScrollEnabled = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(10))
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView?, state: Int) {}
                override fun onScroll(
                    view: AbsListView?, first: Int, visible: Int, total: Int
                ) {
                    updatePositionLabel()
                    // Page in well before the end; never rebuild the screen.
                    if (total > 0 && first + visible >= total - 8 &&
                        tracksFromId != 0L && !tracksLoading && !loadAllActive
                    ) {
                        loadTracks()
                    }
                }
            })
        }
        tracksListView = list

        val frame = FrameLayout(this)
        frame.addView(list, FrameLayout.LayoutParams(-1, -1))
        val pos = text("", 12f, Th.textPrimary, true).apply {
            background = rounded(Th.bgElevated, 999, Th.outline)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }
        positionLabel = pos
        frame.addView(pos, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(14), dp(14))
        })
        val jumps = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        jumps.addView(iconButton(Icon.CHEVRON_UP, Th.textPrimary, R.string.jump_top, 22) {
            loadAllActive = false
            list.setSelection(0)
            updatePositionLabel()
        })
        jumps.addView(iconButton(Icon.CHEVRON_DOWN, Th.textPrimary, R.string.jump_bottom, 22) {
            if (tracksFromId == 0L) {
                list.setSelection(maxOf(0, tracks.size - 1))
                updatePositionLabel()
            } else if (!loadAllActive) {
                // Walk the remaining pages in the background, then jump.
                loadAllActive = true
                updateTracksStatus()
                loadTracks()
            }
        })
        jumps.background = rounded(Th.bgElevated, 999, Th.outline)
        frame.addView(jumps, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END).apply {
            setMargins(0, 0, dp(4), 0)
        })
        col.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        if (isBot && savedTracksPos > 0) {
            list.post { list.setSelectionFromTop(savedTracksPos, savedTracksTop) }
        }
        updateTracksStatus()
        updatePositionLabel()
        return col
    }

    // ---------- playlists ----------
    private fun playlistsView(): View {
        val (scroll, col) = scrollColumn()
        col.addView(text(getString(R.string.tab_playlists), 26f, Th.textPrimary, true)
            .apply { setPadding(0, 0, 0, dp(14)) })

        val favRow = playlistCard(
            getString(R.string.favorites),
            getString(R.string.tracks_count, Store.favorites.size)
        ) {
            showingFavorites = true
            playlistCategory = "favorites"
            currentPlaylist = null
            screen = Screen.PLAYLIST_TRACKS
            render()
        }
        col.addView(favRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // Local listening statistics (v0.6), stored only on this phone.
        val most = Store.mostPlayed()
        val recent = Store.recentlyPlayed()
        val mostRow = playlistCard(
            getString(R.string.most_played),
            getString(R.string.tracks_count, most.size),
            Icon.CHART
        ) {
            playlistCategory = "most"
            showingFavorites = false
            currentPlaylist = null
            screen = Screen.PLAYLIST_TRACKS
            render()
        }
        col.addView(mostRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val recentRow = playlistCard(
            getString(R.string.recently_played),
            getString(R.string.tracks_count, recent.size),
            Icon.WAVE
        ) {
            playlistCategory = "recent"
            showingFavorites = false
            currentPlaylist = null
            screen = Screen.PLAYLIST_TRACKS
            render()
        }
        col.addView(recentRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        col.addView(text(getString(R.string.history_local_note), 12f, Th.textSecondary)
            .apply { setPadding(dp(2), dp(2), 0, dp(10)) })

        for (playlist in Store.playlists) {
            val row = playlistCard(
                playlist.name,
                getString(R.string.tracks_count, playlist.tracks.size)
            ) {
                showingFavorites = false
                playlistCategory = null
                currentPlaylist = playlist
                screen = Screen.PLAYLIST_TRACKS
                render()
            }
            row.setOnLongClickListener {
                AlertDialog.Builder(this)
                    .setMessage(getString(R.string.delete_playlist, playlist.name))
                    .setPositiveButton(R.string.delete) { _, _ ->
                        Store.playlists.remove(playlist)
                        Store.save()
                        renderContent()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
                true
            }
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        val offlineCount = Store.favorites.count {
            Td.fileState(it.fileId)?.local?.isDownloadingCompleted == true
        }
        if (offlineCount > 0) {
            val offlineRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(Th.surface, 20, Th.outline)
                setPadding(dp(16), dp(14), dp(12), dp(14))
                isClickable = true
                setOnClickListener {
                    showingFavorites = true
                    currentPlaylist = null
                    screen = Screen.PLAYLIST_TRACKS
                    render()
                }
            }
            offlineRow.addView(object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, Icon.DOWNLOAD, width / 2f, height / 2f,
                        dp(22).toFloat(), Th.success)
                }
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            val offTitles = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
            }
            offTitles.addView(text(getString(R.string.offline_available), 15f, Th.textPrimary, true))
            offTitles.addView(text(
                getString(R.string.favorites) + " · " +
                    getString(R.string.tracks_count, offlineCount),
                12f, Th.textSecondary
            ))
            offlineRow.addView(offTitles, LinearLayout.LayoutParams(0, -2, 1f))
            col.addView(offlineRow, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(14)
            })
        }

        col.addView(primaryButton(getString(R.string.new_playlist)) {
            val nameInput = input(R.string.playlist_name, InputType.TYPE_CLASS_TEXT)
            AlertDialog.Builder(this)
                .setTitle(R.string.new_playlist)
                .setView(nameInput)
                .setPositiveButton(R.string.create) { _, _ ->
                    val name = nameInput.text.toString().trim()
                    if (name.isNotEmpty()) {
                        Store.playlists.add(Playlist(name, mutableListOf()))
                        Store.save()
                        renderContent()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        return scroll
    }

    private fun playlistCard(title: String, subtitle: String, icon: Icon? = null, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Th.surface, 20, Th.outline)
            setPadding(dp(12), dp(12), dp(6), dp(12))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val isFav = title == getString(R.string.favorites)
        if (icon != null) {
            val tile = FrameLayout(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Th.surfaceVariant, Th.accentSoft)
                ).apply {
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), strongOutline())
                }
            }
            tile.addView(object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, icon, width / 2f, height / 2f, dp(28).toFloat(), Th.accent)
                }
            }, FrameLayout.LayoutParams(-1, -1))
            row.addView(tile, LinearLayout.LayoutParams(dp(58), dp(58)))
        } else if (isFav) {
            val tile = FrameLayout(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Th.waveform, Th.accent, Th.error)
                ).apply {
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), strongOutline())
                }
            }
            tile.addView(object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, Icon.HEART_FILLED, width / 2f, height / 2f,
                        dp(28).toFloat(), Th.onAccent)
                }
            }, FrameLayout.LayoutParams(-1, -1))
            row.addView(tile, LinearLayout.LayoutParams(dp(58), dp(58)))
        } else {
            row.addView(
                CoverView(this, "playlist:$title", 0, "", 16),
                LinearLayout.LayoutParams(dp(58), dp(58))
            )
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        titles.addView(text(title, 17f, Th.textPrimary, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        titles.addView(text(subtitle, 13f, Th.textSecondary))
        row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        if (isFav) {
            row.addView(object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, Icon.HEART_FILLED, width / 2f, height / 2f,
                        dp(20).toFloat(), Th.accent)
                }
            }, LinearLayout.LayoutParams(dp(30), dp(48)))
        }
        row.addView(object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                drawIcon(canvas, Icon.CHEVRON_RIGHT, width / 2f, height / 2f,
                    dp(20).toFloat(), Th.textSecondary)
            }
        }, LinearLayout.LayoutParams(dp(26), dp(48)))
        return row
    }

    private fun playlistTracksView(): View {
        val most = if (playlistCategory == "most") Store.mostPlayed() else emptyList()
        val list: List<Track> = when (playlistCategory) {
            "most" -> most.map { it.first }
            "recent" -> Store.recentlyPlayed()
            "favorites" -> Store.favorites
            else -> if (showingFavorites) Store.favorites
            else currentPlaylist?.tracks ?: emptyList()
        }
        val title = when (playlistCategory) {
            "most" -> getString(R.string.most_played)
            "recent" -> getString(R.string.recently_played)
            "favorites" -> getString(R.string.favorites)
            else -> if (showingFavorites) getString(R.string.favorites)
            else currentPlaylist?.name ?: ""
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), 0)
            setBackgroundColor(Color.TRANSPARENT)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(iconButton(Icon.CHEVRON_RIGHT, Th.textPrimary, R.string.back, 26) {
            showTab(Screen.PLAYLISTS)
        }.apply { rotation = 180f })
        val headTitles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headTitles.addView(text(title, 20f, Th.textPrimary, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        headTitles.addView(text(
            getString(R.string.tracks_count, list.size), 13f, Th.textSecondary
        ))
        header.addView(headTitles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(header)
        if (list.isNotEmpty()) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, dp(10))
            }
            actions.addView(primaryButton(getString(R.string.play_all)) {
                Playback.playQueue(this, list.toList(), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            actions.addView(pillButton(getString(R.string.shuffle_play), false) {
                Playback.playQueue(this, list.toList(), list.indices.random(), shuffle = true)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            actions.addView(pillButton(getString(R.string.scan_tracks), false) {
                scanPlaylist(list)
            }, LinearLayout.LayoutParams(-2, -2))
            col.addView(actions)
            val scanRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val scanText = text("", 13f, Th.accent, true)
            scanStatus = scanText
            scanRow.addView(scanText, LinearLayout.LayoutParams(0, -2, 1f))
            val cancelBtn = pillButton(getString(R.string.scan_cancel), false) {
                scanCancelled = true
            }
            cancelBtn.visibility = View.GONE
            scanCancelBtn = cancelBtn
            scanRow.addView(cancelBtn)
            col.addView(scanRow)
        } else {
            col.addView(text(getString(R.string.empty_playlist), 15f, Th.textSecondary)
                .apply { setPadding(0, dp(16), 0, 0) })
        }
        val adapter = TrackAdapter(list)
        adapter.playsByKey = most.associate { it.first.key to it.second }
        if (playlistCategory == null && !showingFavorites) {
            adapter.onLongPress = { track ->
                AlertDialog.Builder(this)
                    .setMessage(getString(R.string.remove_track) + ": " + track.title)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        currentPlaylist?.tracks?.remove(track)
                        Store.save()
                        renderContent()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
        trackAdapter = adapter
        val listView = ListView(this).apply {
            this.adapter = adapter
            divider = null
            dividerHeight = dp(8)
            setBackgroundColor(Color.TRANSPARENT)
            clipToPadding = false
            setPadding(0, 0, 0, dp(10))
        }
        tracksListView = listView
        col.addView(listView, LinearLayout.LayoutParams(-1, 0, 1f))
        return col
    }

    private fun addToPlaylistDialog(track: Track) {
        val names = Store.playlists.map { it.name }.toTypedArray()
        if (names.isEmpty()) {
            toast(getString(R.string.new_playlist))
            showTab(Screen.PLAYLISTS)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_to_playlist)
            .setItems(names) { _, which ->
                val playlist = Store.playlists[which]
                if (playlist.tracks.any { it.uniqueId.isNotEmpty() && it.uniqueId == track.uniqueId }) {
                    toast(getString(R.string.already_there))
                } else {
                    playlist.tracks.add(track)
                    Store.save()
                    toast(getString(R.string.added) + ": " + playlist.name)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Favorite added: keep offline unless cache mode is "none".
     *  Favorite removed in favorites-only mode: delete its file. */
    private fun onFavoriteToggled(track: Track, nowFav: Boolean) {
        Store.registerKnown(listOf(track))
        when {
            nowFav && Store.cacheMode != "none" ->
                Td.download(track.fileId, 0, priority = 16)
            !nowFav && Store.cacheMode == "favorites" &&
                Playback.current?.fileId != track.fileId ->
                Td.deleteFile(track.fileId)
        }
    }

    private fun protectedFileIds(): Set<Int> {
        val ids = mutableSetOf<Int>()
        Playback.current?.let { ids.add(it.fileId) }
        val exo = Playback.player
        if (exo != null && exo.nextMediaItemIndex >= 0) {
            Playback.queue.getOrNull(exo.nextMediaItemIndex)?.let { ids.add(it.fileId) }
        }
        return ids
    }

    /** Apply a cache mode: clean what the mode does not keep, report freed. */
    private fun applyCacheMode(mode: String) {
        Store.cacheMode = mode
        if (mode == "none") Store.pinFavorites = false
        Store.save()
        val freed = Td.cleanupCache(mode, protectedFileIds())
        if (mode == "favorites") downloadFavorites()
        if (freed > 0) toast(getString(R.string.cache_freed, formatBytes(freed)))
        Logg.log("Cache mode=$mode applied, freed ~$freed")
        renderContent()
    }

    // ---------- cache / settings ----------
    private var cacheStatsText: TextView? = null
    private var cacheProgress: ProgressBar? = null

    private fun cacheView(): View {
        val (scroll, col) = scrollColumn()
        col.addView(text(getString(R.string.cache_title), 26f, Th.textPrimary, true)
            .apply { setPadding(0, 0, 0, dp(14)) })

        val statsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Th.surface, 22, Th.outline)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val stats = text(getString(R.string.loading), 16f, Th.textPrimary, true)
        cacheStatsText = stats
        statsCard.addView(stats)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressDrawable = LayerDrawable(arrayOf(
                GradientDrawable().apply {
                    setColor(Th.seekRemaining); cornerRadius = dp(5).toFloat()
                },
                ClipDrawable(
                    GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(Th.waveform, Th.accent)
                    ).apply { cornerRadius = dp(5).toFloat() },
                    Gravity.START, ClipDrawable.HORIZONTAL
                )
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
                setLayerHeight(0, dp(9)); setLayerHeight(1, dp(9))
            }
        }
        cacheProgress = progress
        statsCard.addView(progress, LinearLayout.LayoutParams(-1, dp(14)).apply {
            topMargin = dp(12)
        })
        col.addView(statsCard, LinearLayout.LayoutParams(-1, -2))
        refreshCacheStats()
        cacheModeSection(col)

        col.addView(text(getString(R.string.cache_limit), 15f, Th.textPrimary, true)
            .apply { setPadding(0, dp(18), 0, dp(8)) })
        val limits = listOf(
            500L * 1024 * 1024 to "500 MB",
            1024L * 1024 * 1024 to "1 GB",
            2L * 1024 * 1024 * 1024 to "2 GB",
            5L * 1024 * 1024 * 1024 to "5 GB",
            -1L to getString(R.string.no_limit)
        )
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((bytes, label) in limits) {
            val chip = pillButton(label, Store.cacheLimitBytes == bytes) {
                Store.cacheLimitBytes = bytes
                Store.save()
                if (bytes > 0) optimizeStorage(bytes)
                renderContent()
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        })

        col.addView(pillButton(getString(R.string.clear_cache), false) {
            optimizeStorage(0) {
                toast(getString(R.string.cache_cleared))
                if (Store.cacheMode == "favorites" || Store.pinFavorites) downloadFavorites()
                refreshCacheStats()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })

        val pinRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(20), 0, 0)
        }
        val pinTitles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pinTitles.addView(text(getString(R.string.pin_favorites), 16f, Th.textPrimary, true))
        pinTitles.addView(text(getString(R.string.pin_favorites_body), 13f, Th.textSecondary))
        pinRow.addView(pinTitles, LinearLayout.LayoutParams(0, -2, 1f))
        pinRow.addView(Switch(this).apply {
            isChecked = Store.pinFavorites
            setOnCheckedChangeListener { _, checked ->
                Store.pinFavorites = checked
                Store.save()
                if (checked) downloadFavorites()
            }
        })
        col.addView(pinRow)

        return scroll
    }



    /** Settings tab (v0.4.1): everything that is not cache itself. */
    private fun settingsView(): View {
        val (scroll, col) = scrollColumn()
        col.addView(text(getString(R.string.settings_title), 26f, Th.textPrimary, true)
            .apply { setPadding(0, 0, 0, dp(6)) })
        col.addView(text(getString(R.string.add_sources_body), 13f, Th.textSecondary)
            .apply { setPadding(0, 0, 0, dp(10)) })
        col.addView(primaryButton(getString(R.string.add_sources)) {
            tab = Screen.SETTINGS
            screen = Screen.ADD_SOURCES
            render()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        col.addView(text(getString(R.string.language), 16f, Th.textPrimary, true)
            .apply { setPadding(0, dp(24), 0, dp(8)) })
        val langRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((code, label) in listOf(
            "en" to "English", "uk" to "Українська", "ru" to "Русский", "pl" to "Polski"
        )) {
            val chip = pillButton(label, Store.language == code) {
                Store.language = code
                Store.languageChosen = true
                Store.save()
                recreate()
            }
            langRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(langRow)
        })

        playerSettingsSection(col)
        appearanceSection(col)
        backupSection(col)
        visibilitySection(col)
        col.addView(text(getString(R.string.battery_title), 16f, Th.textPrimary, true)
            .apply { setPadding(0, dp(24), 0, dp(6)) })
        col.addView(text(getString(R.string.battery_body), 14f, Th.textSecondary))

        col.addView(text(getString(R.string.support_title), 16f, Th.textPrimary, true)
            .apply { setPadding(0, dp(24), 0, dp(6)) })
        col.addView(text(getString(R.string.support_body), 14f, Th.textSecondary))
        col.addView(text(DONATION_ADDRESS, 12f, Th.accent).apply {
            setPadding(0, dp(8), 0, dp(8))
            setTextIsSelectable(true)
        })
        col.addView(pillButton(getString(R.string.copy_address), false) {
            copyToClipboard(DONATION_ADDRESS)
            toast(getString(R.string.address_copied))
        }, LinearLayout.LayoutParams(-2, -2))

        col.addView(text(getString(R.string.diagnostics), 16f, Th.textPrimary, true)
            .apply { setPadding(0, dp(24), 0, dp(8)) })
        col.addView(pillButton(getString(R.string.copy_log), false) {
            copyToClipboard(Logg.dump())
            toast(getString(R.string.log_copied))
        }, LinearLayout.LayoutParams(-2, -2))

        col.addView(text(
            getString(R.string.version, "0.6", "1.8.73"),
            13f, Th.textSecondary
        ).apply { setPadding(0, dp(24), 0, dp(10)) })

        col.addView(pillButton(getString(R.string.logout), false) {
            AlertDialog.Builder(this)
                .setMessage(R.string.logout_confirm)
                .setPositiveButton(R.string.logout) { _, _ ->
                    Td.send(TdApi.LogOut())
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }, LinearLayout.LayoutParams(-2, -2))
        return scroll
    }

    /** Cache policy choice (v0.4): favorites only / smart LRU / none. */
    private fun cacheModeSection(col: LinearLayout) {
        col.addView(text(getString(R.string.cache_mode), 16f, Th.textPrimary, true)
            .apply { setPadding(0, dp(20), 0, dp(8)) })
        val modes = listOf(
            "favorites" to R.string.cache_mode_favorites,
            "smart" to R.string.cache_mode_smart,
            "none" to R.string.cache_mode_none
        )
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((mode, labelRes) in modes) {
            row.addView(pillButton(getString(labelRes), Store.cacheMode == mode) {
                if (Store.cacheMode != mode) applyCacheMode(mode)
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
        col.addView(text(
            getString(when (Store.cacheMode) {
                "smart" -> R.string.cache_mode_smart_body
                "none" -> R.string.cache_mode_none_body
                else -> R.string.cache_mode_favorites_body
            }), 13f, Th.textSecondary
        ).apply { setPadding(0, dp(8), 0, 0) })
    }

    /** Which source types/folders Home shows. Pinned always shown. */
    private fun visibilitySection(col: LinearLayout) {
        col.addView(text(getString(R.string.sources_visibility), 16f, Th.textPrimary, true)
            .apply { setPadding(0, dp(22), 0, dp(4)) })
        col.addView(text(getString(R.string.sources_visibility_body), 13f, Th.textSecondary)
            .apply { setPadding(0, 0, 0, dp(6)) })
        fun toggleRow(labelRes: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(text(getString(labelRes), 14f, Th.textPrimary),
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, v -> onChange(v); Store.save() }
            })
            col.addView(row)
        }
        toggleRow(R.string.filter_groups, Store.showGroups) { Store.showGroups = it }
        toggleRow(R.string.filter_channels, Store.showChannels) { Store.showChannels = it }
        toggleRow(R.string.filter_bots, Store.showBots) { Store.showBots = it }
        toggleRow(R.string.filter_private, Store.showPrivate) { Store.showPrivate = it }
        toggleRow(R.string.filter_saved, Store.showSaved) { Store.showSaved = it }
        col.addView(text(getString(R.string.sources_folders), 14f, Th.textPrimary, true)
            .apply { setPadding(0, dp(12), 0, dp(6)) })
        if (Td.folders.isEmpty()) {
            col.addView(text(getString(R.string.sources_folders_none), 13f, Th.textSecondary))
        } else {
            col.addView(text(getString(R.string.sources_folders_body), 13f, Th.textSecondary)
                .apply { setPadding(0, 0, 0, dp(6)) })
            for ((folderId, folderName) in Td.folders) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                row.addView(text(folderName, 14f, Th.textPrimary),
                    LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(Switch(this).apply {
                    isChecked = folderId in Store.selectedFolderIds
                    setOnCheckedChangeListener { _, v ->
                        if (v) Store.selectedFolderIds.add(folderId)
                        else Store.selectedFolderIds.remove(folderId)
                        Store.save()
                    }
                })
                col.addView(row)
            }
        }
    }


    // ---------- player settings (one place, v0.6) ----------
    private fun chipRow(
        col: LinearLayout, labelRes: Int,
        options: List<Pair<String, String>>, selected: String,
        descRes: Int = 0,
        onPick: (String) -> Unit
    ) {
        col.addView(text(getString(labelRes), 15f, Th.textPrimary, true)
            .apply { setPadding(0, dp(16), 0, if (descRes != 0) dp(2) else dp(8)) })
        if (descRes != 0) {
            col.addView(text(getString(descRes), 12f, Th.textSecondary)
                .apply { setPadding(0, 0, 0, dp(8)) })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((value, label) in options) {
            row.addView(pillButton(label, selected == value) { onPick(value) },
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
    }

    private fun playerSettingsSection(col: LinearLayout) {
        col.addView(text(getString(R.string.player_settings), 18f, Th.textPrimary, true)
            .apply { setPadding(0, dp(24), 0, dp(2)) })
        chipRow(
            col, R.string.visualizer,
            listOf(
                "bars" to getString(R.string.viz_bars),
                "line" to getString(R.string.viz_line),
                "ring" to getString(R.string.viz_ring),
                "off" to getString(R.string.viz_off)
            ),
            Store.visualizerType
        ) { v ->
            Store.visualizerType = v
            if (v != "off") Store.showWave = true
            Store.save()
            renderContent()
        }
        chipRow(
            col, R.string.effects_preset,
            listOf(
                "tunnel" to getString(R.string.fx_tunnel),
                "plasma" to getString(R.string.fx_plasma),
                "ring" to getString(R.string.fx_ring),
                "particles" to getString(R.string.fx_particles)
            ),
            Store.effectsPreset,
            descRes = R.string.effects_desc
        ) { v ->
            Store.effectsPreset = v
            Store.save()
            renderContent()
        }
        chipRow(
            col, R.string.theme_animation,
            listOf(
                "on" to getString(R.string.anim_on),
                "reduced" to getString(R.string.anim_reduced),
                "off" to getString(R.string.anim_off)
            ),
            Store.themeAnimation
        ) { v ->
            Store.themeAnimation = v
            Store.save()
            render()
        }
        // Sleep timer with visible current state.
        val sleepState = when {
            Playback.sleepEndsAtMs > 0 -> getString(
                R.string.sleep_remaining, formatMs(Playback.sleepRemainingMs)
            )
            Playback.sleepAtTrackEnd -> getString(R.string.sleep_end_track)
            else -> getString(R.string.sleep_off)
        }
        chipRow(
            col, R.string.sleep_timer,
            listOf(
                "-1" to getString(R.string.sleep_off),
                "15" to getString(R.string.sleep_minutes, 15),
                "30" to getString(R.string.sleep_minutes, 30),
                "45" to getString(R.string.sleep_minutes, 45),
                "60" to getString(R.string.sleep_minutes, 60),
                "0" to getString(R.string.sleep_end_track)
            ),
            when {
                Playback.sleepAtTrackEnd -> "0"
                Playback.sleepEndsAtMs > 0 -> "15"
                else -> "-1"
            }
        ) { v ->
            Playback.setSleepTimer(v.toInt())
            renderContent()
        }
        col.addView(text(
            getString(R.string.sleep_timer) + ": " + sleepState,
            13f, Th.textSecondary
        ).apply { setPadding(0, dp(6), 0, 0) })
        chipRow(
            col, R.string.playback_speed,
            listOf("0.5", "0.75", "1", "1.25", "1.5", "2").map { it to (it + "x") },
            Store.playbackSpeed.toString().removeSuffix(".0")
        ) { v ->
            Playback.setSpeed(v.toFloat())
            renderContent()
        }
        chipRow(
            col, R.string.repeat_default,
            listOf(
                "0" to getString(R.string.repeat_off),
                "1" to getString(R.string.repeat_all),
                "2" to getString(R.string.repeat_one)
            ),
            Store.defaultRepeat.toString()
        ) { v ->
            Store.defaultRepeat = v.toInt()
            Store.save()
            Playback.player?.repeatMode = Store.defaultRepeat
            renderContent()
        }
        fun toggleRow(labelRes: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(text(getString(labelRes), 14f, Th.textPrimary),
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, v -> onChange(v) }
            })
            col.addView(row)
        }
        toggleRow(R.string.shuffle_default, Store.defaultShuffle) { v ->
            Store.defaultShuffle = v
            Store.save()
            Playback.player?.shuffleModeEnabled = v
        }
        toggleRow(R.string.show_wave, Store.showWave) { v ->
            Store.showWave = v
            Store.save()
        }
        toggleRow(R.string.show_source_chip, Store.showSourceChip) { v ->
            Store.showSourceChip = v
            Store.save()
        }
        col.addView(pillButton(getString(R.string.clear_history), false) {
            AlertDialog.Builder(this)
                .setMessage(R.string.clear_history)
                .setPositiveButton(R.string.delete) { _, _ ->
                    Store.clearHistory()
                    toast(getString(R.string.history_cleared))
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
        col.addView(text(getString(R.string.history_local_note), 12f, Th.textSecondary)
            .apply { setPadding(0, dp(6), 0, 0) })
    }

    // ---------- library backup (v0.6) ----------
    private fun backupSection(col: LinearLayout) {
        col.addView(text(getString(R.string.backup_title), 18f, Th.textPrimary, true)
            .apply { setPadding(0, dp(24), 0, dp(6)) })
        col.addView(text(getString(R.string.backup_body), 13f, Th.textSecondary))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        row.addView(primaryButton(getString(R.string.backup_export)) {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "tgwave-backup.json")
            }
            startActivityForResult(intent, REQ_EXPORT_BACKUP)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        row.addView(pillButton(getString(R.string.backup_import), false) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf("application/json", "text/plain", "application/octet-stream")
                )
            }
            startActivityForResult(intent, REQ_IMPORT_BACKUP)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(row)
    }

    /** Sleep timer label for the player chip; empty when off. */
    private fun sleepLabel(): String = when {
        Playback.sleepEndsAtMs > 0 -> getString(
            R.string.sleep_remaining, formatMs(Playback.sleepRemainingMs)
        )
        Playback.sleepAtTrackEnd ->
            getString(R.string.sleep_timer) + ": " + getString(R.string.sleep_end_track)
        else -> ""
    }

    private fun sleepDialog() {
        val options = listOf(
            -1 to getString(R.string.sleep_off),
            15 to getString(R.string.sleep_minutes, 15),
            30 to getString(R.string.sleep_minutes, 30),
            45 to getString(R.string.sleep_minutes, 45),
            60 to getString(R.string.sleep_minutes, 60),
            0 to getString(R.string.sleep_end_track)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.sleep_timer)
            .setItems(options.map { it.second }.toTypedArray()) { _, which ->
                Playback.setSleepTimer(options[which].first)
                renderContent()
                renderMiniPlayer()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------- appearance / skins ----------
    private fun appearanceSection(col: LinearLayout) {
        col.addView(text(getString(R.string.appearance), 18f, Th.textPrimary, true)
            .apply { setPadding(0, dp(24), 0, dp(10)) })
        val cardsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (def in Themes.all()) {
            cardsRow.addView(themePreviewCard(def),
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(cardsRow)
        })
        col.addView(primaryButton(getString(R.string.import_theme)) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf("application/zip", "application/octet-stream")
                )
            }
            startActivityForResult(intent, REQ_IMPORT_THEME)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        col.addView(text(getString(R.string.import_theme_body), 13f, Th.textSecondary).apply {
            setPadding(0, dp(8), 0, 0)
        })
        catalogSection(col)
    }


    private var catalogEntries: List<ThemeCatalog.Entry>? = null
    private var catalogError: String? = null
    private var catalogLoading = false

    /** Downloadable themes from the GitHub catalog (v0.4). */
    private fun catalogSection(col: LinearLayout) {
        col.addView(text(getString(R.string.theme_catalog), 15f, Th.textPrimary, true)
            .apply { setPadding(0, dp(20), 0, dp(4)) })
        col.addView(text(getString(R.string.theme_catalog_body), 13f, Th.textSecondary)
            .apply { setPadding(0, 0, 0, dp(10)) })
        val entries = catalogEntries
        when {
            catalogLoading -> col.addView(
                text(getString(R.string.loading), 13f, Th.textSecondary))
            entries == null -> {
                if (catalogError != null) {
                    col.addView(text(
                        getString(R.string.theme_catalog_error), 13f, Th.error
                    ).apply { setPadding(0, 0, 0, dp(8)) })
                }
                col.addView(pillButton(getString(R.string.theme_catalog_load), false) {
                    catalogLoading = true
                    catalogError = null
                    renderContent()
                    Thread {
                        val result = ThemeCatalog.fetchIndex()
                        runOnUiThread {
                            catalogLoading = false
                            when (result) {
                                is ThemeCatalog.Result.Ok -> catalogEntries = result.entries
                                is ThemeCatalog.Result.Err -> catalogError = result.message
                            }
                            if (screen == Screen.SETTINGS) renderContent()
                        }
                    }.start()
                }, LinearLayout.LayoutParams(-2, -2))
            }
            else -> {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (entry in entries) row.addView(catalogCard(entry),
                    LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
                col.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(row)
                })
            }
        }
    }

    private fun catalogCard(entry: ThemeCatalog.Entry): View {
        val installed = Themes.all().any {
            it.id == "imported." + entry.id || it.id == entry.id
        }
        val bg = entry.colors["background"] ?: Th.bg
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(
                bg, 20,
                blend(entry.colors["outline"] ?: Th.outline,
                    entry.colors["textPrimary"] ?: Th.textPrimary, 0.45f)
            )
            setPadding(dp(12), dp(12), dp(12), dp(10))
        }
        val mockDef = ThemeDef(
            entry.id, entry.name,
            if (entry.colors.size >= Themes.requiredTokens.size) entry.colors
            else Themes.builtins[0].colors,
            entry.animated, if (entry.animated) "aurora" else "none"
        )
        // Reuse the preview painter by temporarily building a preview card
        // is complex; draw a compact mock here from catalog tokens.
        val mock = object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                val surf = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = mockDef.color("surface")
                }
                canvas.drawRoundRect(android.graphics.RectF(0f, h * 0.08f, w, h * 0.62f),
                    dp(12).toFloat(), dp(12).toFloat(), surf)
                val barPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = mockDef.color("waveform")
                    strokeCap = android.graphics.Paint.Cap.ROUND
                    strokeWidth = dp(3).toFloat()
                }
                val heights = floatArrayOf(0.16f, 0.30f, 0.42f, 0.26f, 0.36f, 0.20f)
                heights.forEachIndexed { i, frac ->
                    val x = w * (0.14f + i * 0.11f)
                    val midY = h * 0.35f
                    canvas.drawLine(x, midY - h * frac / 2, x, midY + h * frac / 2, barPaint)
                }
                val play = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = mockDef.color("accent")
                }
                canvas.drawCircle(w * 0.82f, h * 0.35f, dp(13).toFloat(), play)
                drawIcon(canvas, Icon.PLAY, w * 0.82f + dp(1), h * 0.35f,
                    dp(14).toFloat(), mockDef.color("onAccent"))
            }
        }
        card.addView(mock, LinearLayout.LayoutParams(dp(118), dp(78)))
        card.addView(text(entry.name, 13f, mockDef.color("textPrimary"), true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, 0)
        }, LinearLayout.LayoutParams(dp(118), -2))
        val meta = listOf(
            entry.author, entry.version,
            if (entry.sizeBytes > 0) formatBytes(entry.sizeBytes) else "",
            if (entry.animated) getString(R.string.theme_animated) else "",
            entry.particleType
        ).filter { it.isNotBlank() }.joinToString(" · ")
        card.addView(text(meta, 10f, mockDef.color("textSecondary")).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(dp(118), -2))
        card.addView(pillButton(
            getString(if (installed) R.string.theme_installed else R.string.theme_install),
            installed
        ) {
            if (installed) {
                Themes.all().firstOrNull {
                    it.id == "imported." + entry.id || it.id == entry.id
                }?.let { applyTheme(it) }
            } else {
                toast(getString(R.string.loading))
                Thread {
                    val result = runCatching { ThemeCatalog.install(entry) }
                    runOnUiThread {
                        result.onSuccess { def ->
                            Store.importedThemes.removeAll { it.id == def.id }
                            Store.importedThemes.add(def)
                            Store.save()
                            applyTheme(def)
                            toast(getString(R.string.theme_imported, def.name))
                        }.onFailure { e ->
                            val msg = if (e is ThemeParseException) themeErrorText(e)
                            else getString(R.string.theme_catalog_error)
                            Logg.log("Catalog install rejected: ${e.message}")
                            toast(msg)
                        }
                    }
                }.start()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        return card
    }

    /** Mini preview mock painted from the theme's own tokens. */
    private fun themePreviewCard(def: ThemeDef): View {
        val selected = Themes.current.id == def.id
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(
                def.color("background"), 20,
                if (selected) def.color("accent")
                else blend(def.color("outline"), def.color("textPrimary"), 0.45f),
                if (selected) 2 else 1
            )
            setPadding(dp(12), dp(12), dp(12), dp(10))
            isClickable = true
            setOnClickListener { applyTheme(def) }
            if (def.imported) {
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage(getString(R.string.delete_theme, def.name))
                        .setPositiveButton(R.string.delete) { _, _ ->
                            Store.importedThemes.removeAll { it.id == def.id }
                            Store.deleteThemeBackground(def.id)
                            if (Store.themeId == def.id) {
                                Store.themeId = Themes.builtins[0].id
                                Themes.apply(Themes.builtins[0])
                                applyWindowColors()
                            }
                            Store.save()
                            toast(getString(R.string.theme_deleted, def.name))
                            render()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                    true
                }
            }
        }
        // Mock: surface card, wave bars, accent play circle.
        val mock = object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                val surf = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = def.color("surface")
                }
                canvas.drawRoundRect(
                    android.graphics.RectF(0f, h * 0.08f, w, h * 0.62f),
                    dp(12).toFloat(), dp(12).toFloat(), surf
                )
                val barPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = def.color("waveform")
                    strokeCap = android.graphics.Paint.Cap.ROUND
                    strokeWidth = dp(3).toFloat()
                }
                val heights = floatArrayOf(0.16f, 0.30f, 0.42f, 0.26f, 0.36f, 0.20f)
                heights.forEachIndexed { i, frac ->
                    val x = w * (0.14f + i * 0.11f)
                    val midY = h * 0.35f
                    canvas.drawLine(x, midY - h * frac / 2, x, midY + h * frac / 2, barPaint)
                }
                val play = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = def.color("accent")
                }
                canvas.drawCircle(w * 0.82f, h * 0.35f, dp(13).toFloat(), play)
                drawIcon(canvas, Icon.PLAY, w * 0.82f + dp(1), h * 0.35f,
                    dp(14).toFloat(), def.color("onAccent"))
                val chipPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = def.color("accentSoft")
                }
                canvas.drawRoundRect(
                    android.graphics.RectF(0f, h * 0.74f, w * 0.55f, h * 0.94f),
                    dp(9).toFloat(), dp(9).toFloat(), chipPaint
                )
                val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = def.color("textSecondary")
                }
                canvas.drawRoundRect(
                    android.graphics.RectF(w * 0.62f, h * 0.74f, w, h * 0.94f),
                    dp(9).toFloat(), dp(9).toFloat(), textPaint
                )
            }
        }
        card.addView(mock, LinearLayout.LayoutParams(dp(118), dp(78)))
        val nameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        nameRow.addView(text(def.name, 13f, def.color("textPrimary"), true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected) {
            nameRow.addView(object : View(this) {
                override fun onDraw(canvas: android.graphics.Canvas) {
                    drawIcon(canvas, Icon.CHECK, width / 2f, height / 2f,
                        dp(16).toFloat(), def.color("accent"))
                }
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
        }
        card.addView(nameRow, LinearLayout.LayoutParams(dp(118), -2))
        if (def.animated) {
            card.addView(text(getString(R.string.theme_animated), 10f, def.color("accent"), true)
                .apply {
                    background = rounded(def.color("accentSoft"), 999, def.color("accent"))
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(5) }
                })
        }
        return card
    }

    private fun applyTheme(def: ThemeDef) {
        Store.themeId = def.id
        Store.save()
        Themes.apply(def)
        applyWindowColors()
        bgView.invalidate()
        Logg.log("Theme applied: ${def.id}")
        render()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_EXPORT_BACKUP) {
            val uri = data?.data ?: return
            Thread {
                val ok = runCatching {
                    val text = Backup.exportString()
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("no stream")
                }.isSuccess
                runOnUiThread {
                    toast(getString(if (ok) R.string.backup_exported else R.string.backup_failed))
                }
            }.start()
            return
        }
        if (requestCode == REQ_IMPORT_BACKUP) {
            val uri = data?.data ?: return
            Thread {
                val result = runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use { input ->
                        val buffer = ByteArray(20 * 1024 * 1024 + 1)
                        var total = 0
                        while (true) {
                            val n = input.read(buffer, total, buffer.size - total)
                            if (n < 0) break
                            total += n
                            if (total >= buffer.size) break
                        }
                        if (total > 20 * 1024 * 1024) throw IllegalArgumentException("json")
                        buffer.copyOf(total)
                    } ?: throw IllegalArgumentException("json")
                    Backup.importString(String(bytes, Charsets.UTF_8))
                }
                runOnUiThread {
                    result.onSuccess { report ->
                        Themes.applyStored()
                        applyWindowColors()
                        toast(getString(
                            R.string.backup_imported,
                            report.favoritesAdded, report.playlistsAdded,
                            report.playlistTracksAdded, report.pinnedAdded,
                            report.historyAdded
                        ))
                        render()
                    }.onFailure { e ->
                        toast(getString(when (e.message) {
                            "format" -> R.string.backup_bad_format
                            "version" -> R.string.backup_bad_version
                            else -> R.string.backup_bad_json
                        }))
                        Logg.log("Backup import rejected: ${e.message}")
                    }
                }
            }.start()
            return
        }
        if (requestCode != REQ_IMPORT_THEME) return
        val uri = data?.data ?: return
        Thread {
            val result = runCatching {
                val bytes = contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(8 * 1024 * 1024 + 1)
                    var total = 0
                    while (true) {
                        val n = input.read(buffer, total, buffer.size - total)
                        if (n < 0) break
                        total += n
                        if (total >= buffer.size) break
                    }
                    buffer.copyOf(total)
                } ?: throw ThemeParseException(ThemeError.NOT_ZIP)
                Themes.parseZip(bytes)
            }
            runOnUiThread {
                result.onSuccess { def ->
                    Store.importedThemes.removeAll { it.id == def.id }
                    Store.importedThemes.add(def)
                    Store.save()
                    applyTheme(def)
                    toast(getString(R.string.theme_imported, def.name))
                }.onFailure { e ->
                    val msg = if (e is ThemeParseException) themeErrorText(e)
                    else getString(R.string.err_theme_bad)
                    Logg.log("Theme import rejected: ${e.message}")
                    toast(msg)
                }
            }
        }.start()
    }

    private fun themeErrorText(e: ThemeParseException): String = when (e.error) {
        ThemeError.TOO_BIG -> getString(R.string.err_theme_too_big)
        ThemeError.NOT_ZIP -> getString(R.string.err_theme_not_zip)
        ThemeError.NO_THEME_XML -> getString(R.string.err_theme_no_xml)
        ThemeError.XML_TOO_BIG -> getString(R.string.err_theme_xml_big)
        ThemeError.DOCTYPE -> getString(R.string.err_theme_doctype)
        ThemeError.BAD_XML -> getString(R.string.err_theme_bad)
        ThemeError.MISSING_TOKEN -> getString(R.string.err_theme_missing, e.detail)
        ThemeError.BAD_COLOR -> getString(R.string.err_theme_bad_color, e.detail)
        ThemeError.CONTRAST -> getString(R.string.err_theme_contrast, e.detail)
        ThemeError.SEEK_ZONES -> getString(R.string.err_theme_seek)
        ThemeError.UNSAFE_ENTRY -> getString(R.string.err_theme_unsafe, e.detail)
        ThemeError.BAD_META -> getString(R.string.err_theme_meta, e.detail)
    }

    private fun refreshCacheStats() {
        Td.send(TdApi.GetStorageStatistics(0)) { r ->
            if (r is TdApi.StorageStatistics) {
                val limit = Store.cacheLimitBytes
                val percent = if (limit > 0) {
                    " · " + (r.size * 100 / limit).coerceIn(0, 100) + "%"
                } else ""
                var favBytes = 0L
                for (f in Store.favorites) {
                    val local = Td.fileState(f.fileId)?.local
                    favBytes += when {
                        local == null -> 0L
                        local.isDownloadingCompleted -> f.sizeBytes
                        else -> local.downloadedPrefixSize
                    }
                }
                val tempBytes = (r.size - favBytes).coerceAtLeast(0)
                cacheStatsText?.text = getString(R.string.cache_size, formatBytes(r.size)) +
                    " · " + getString(R.string.cache_files, r.count) + percent + "\n" +
                    getString(R.string.cache_favorites_size, formatBytes(favBytes)) +
                    " · " + getString(R.string.cache_temp_size, formatBytes(tempBytes))
                cacheProgress?.progress = if (limit > 0) {
                    (r.size * 1000 / limit).toInt().coerceIn(0, 1000)
                } else 0
            }
        }
    }

    private fun optimizeStorage(limitBytes: Long, done: (() -> Unit)? = null) {
        Td.send(TdApi.OptimizeStorage(limitBytes, -1, -1, 0, null, null, null, false, 0)) { r ->
            if (r is TdApi.Error) Logg.log("OptimizeStorage: ${r.message}")
            else Logg.log("OptimizeStorage to $limitBytes done")
            done?.invoke()
        }
    }

    private fun downloadFavorites() {
        if (Store.cacheMode == "none") return
        Store.favorites.forEach { Td.download(it.fileId, 0, priority = 16) }
        Logg.log("Pin favorites: downloading ${Store.favorites.size} tracks")
    }

    private fun copyToClipboard(s: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("TGWave", s))
    }

    // ---------- player ----------
    private var seekBar: SeekBar? = null
    private var timeLabel: TextView? = null
    private var bufferedLabel: TextView? = null
    private var userSeeking = false

    private fun playerView(): View {
        val t = Playback.current ?: return homeView()
        // One screen, no scroll (v0.4): header always visible, cover adapts
        // to display height, bottom bar/mini-player are hidden here.
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(14))
        }
        val scroll = col

        // Header: collapse, now-playing + full source name, pin this source.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(iconButton(Icon.CHEVRON_DOWN, Th.textPrimary, R.string.back, 26) {
            showTab(tab)
        })
        val headTitles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        headTitles.addView(text(
            getString(R.string.now_playing).uppercase(), 11f, Th.textSecondary, true
        ).apply { gravity = Gravity.CENTER; letterSpacing = 0.18f })
        headTitles.addView(text(t.sourceTitle, 15f, Th.textPrimary, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        header.addView(headTitles, LinearLayout.LayoutParams(0, -2, 1f))
        val source = sourceOfTrack(t)
        val sourcePinned = Store.isPinned(source)
        header.addView(iconButton(
            if (sourcePinned) Icon.PIN_FILLED else Icon.PIN,
            if (sourcePinned) Th.accent else Th.textSecondary,
            if (sourcePinned) R.string.unpin_source else R.string.pin_source
        ) {
            togglePinWithFeedback(source)
            renderContent()
        })
        col.addView(header)

        // Cover card with soft amber glow behind it.
        // v0.4.1 fix: the glow used MATCH_PARENT height inside a
        // wrap_content FrameLayout, so the wrap measured as tall as the
        // whole remaining screen and pushed title/controls/wave off-screen
        // (user screenshot 2027-01-01). The wrap now has an exact height
        // derived from a height budget: everything below the cover is
        // reserved first, the cover takes what is left. Glow is only a
        // background layer inside that fixed box.
        val dm = resources.displayMetrics
        val widthDp = (dm.widthPixels / dm.density).toInt()
        val heightDp = (dm.heightPixels / dm.density).toInt()
        // Reserve for header, title (2 lines), performer, source chip,
        // seek + times, controls, secondary row, wave, paddings/margins.
        // Grow the reserve with the system font scale so large text
        // shrinks the cover, never the controls.
        val fontExtra = ((resources.configuration.fontScale - 1f).coerceAtLeast(0f) * 160).toInt()
        // On short screens the wave strip shrinks first, then the cover;
        // controls are never compressed or pushed off-screen.
        val waveVisible = Store.showWave && Store.visualizerType != "off"
        val waveDp = if (!waveVisible) 0 else if (heightDp < 720) 22 else 46
        val reservedDp = 492 - (46 - waveDp) + fontExtra +
            (if (Playback.isBuffering) 38 else 0) +
            (if (Store.showSourceChip) 0 else -42) +
            (if (Playback.sleepActive) 30 else 0)
        val coverDp = minOf(widthDp - 64, heightDp - reservedDp)
            .coerceIn(72, 330)
        val coverWrap = FrameLayout(this)
        val glow = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(70, Color.red(Th.accent), Color.green(Th.accent), Color.blue(Th.accent)), Color.TRANSPARENT)
            ).apply { cornerRadius = dp(36).toFloat() }
        }
        coverWrap.addView(glow, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(10), dp(16), dp(10), 0)
        })
        coverWrap.addView(
            CoverView(this, t.title + t.performer, t.thumbFileId, t.miniThumb, 28, big = true),
            FrameLayout.LayoutParams(dp(coverDp), dp(coverDp), Gravity.CENTER).apply {
                setMargins(dp(4), dp(6), dp(4), dp(6))
            }
        )
        col.addView(coverWrap, LinearLayout.LayoutParams(-1, dp(coverDp + 12)).apply {
            topMargin = dp(6); bottomMargin = dp(12)
        })

        col.addView(text(t.title, 24f, Th.textPrimary, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        col.addView(text(
            t.performer.ifBlank { getString(R.string.unknown_artist) },
            15f, Th.accent, true
        ).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, dp(8))
        })
        // Source chip: tap pins/unpins where this music comes from.
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(
                if (sourcePinned) Th.accentSoft else Th.surface, 999,
                if (sourcePinned) Th.accent else Th.outline
            )
            setPadding(dp(14), dp(7), dp(14), dp(7))
            isClickable = true
            setOnClickListener {
                togglePinWithFeedback(source)
                renderContent()
            }
        }
        chip.addView(object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                drawIcon(
                    canvas,
                    if (sourcePinned) Icon.PIN_FILLED else Icon.PIN,
                    width / 2f, height / 2f, dp(15).toFloat(),
                    if (sourcePinned) Th.accent else Th.textSecondary
                )
            }
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        chip.addView(text(
            getString(R.string.now_playing_from, t.sourceTitle), 13f,
            if (sourcePinned) Th.accent else Th.textSecondary, sourcePinned
        ).apply {
            setPadding(dp(7), 0, 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        chipRow.addView(chip)
        if (Store.showSourceChip) {
            col.addView(chipRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        if (Playback.sleepActive) {
            val sc = text(sleepLabel(), 13f, Th.accent, true).apply {
                gravity = Gravity.CENTER
                background = rounded(Th.accentSoft, 999, Th.accent)
                setPadding(dp(12), dp(5), dp(12), dp(5))
            }
            sleepChip = sc
            val sleepRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            sleepRow.addView(sc)
            col.addView(sleepRow, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            })
        } else {
            sleepChip = null
        }

        // Thick 3-zone seek bar: played amber / buffered grey-blue / rest dark.
        fun zone(color: Int): ClipDrawable {
            val shape = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(4).toFloat()
            }
            return ClipDrawable(shape, Gravity.START, ClipDrawable.HORIZONTAL)
        }
        val bufferedColor = android.graphics.Color.argb(
            110,
            android.graphics.Color.red(Th.seekBuffered),
            android.graphics.Color.green(Th.seekBuffered),
            android.graphics.Color.blue(Th.seekBuffered)
        )
        val trackBg = GradientDrawable().apply {
            setColor(Th.seekRemaining)
            cornerRadius = dp(4).toFloat()
        }
        val bar = SeekBar(this).apply {
            max = 1000
            progressDrawable = LayerDrawable(arrayOf(
                trackBg, zone(bufferedColor), zone(Th.seekPlayed)
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.secondaryProgress)
                setId(2, android.R.id.progress)
                setLayerHeight(0, dp(7))
                setLayerHeight(1, dp(7))
                setLayerHeight(2, dp(7))
            }
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Th.textPrimary)
                setStroke(dp(3), Th.accent)
                setSize(dp(18), dp(18))
            }
            thumbOffset = dp(9)
            minimumHeight = dp(32)
            setPadding(dp(9), 0, dp(9), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {}
                override fun onStartTrackingTouch(sb: SeekBar?) { userSeeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    userSeeking = false
                    val dur = Playback.player?.duration ?: 0
                    if (dur > 0 && sb != null) {
                        Playback.seekTo(dur * sb.progress / 1000)
                    }
                }
            })
        }
        seekBar = bar
        col.addView(bar, LinearLayout.LayoutParams(-1, -2))

        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tl = text("0:00 / " + formatDuration(t.durationSec), 12f, Th.textSecondary)
        timeLabel = tl
        times.addView(tl, LinearLayout.LayoutParams(0, -2, 1f))
        val bl = text("", 12f, Th.textSecondary)
        bufferedLabel = bl
        times.addView(bl)
        col.addView(times)

        // Main controls, symmetric: shuffle prev play next repeat.
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        }
        val shuffleOn = Playback.player?.shuffleModeEnabled == true
        controls.addView(iconButton(
            Icon.SHUFFLE, if (shuffleOn) Th.accent else Th.textSecondary,
            R.string.shuffle_play, 24
        ) {
            Playback.toggleShuffle()
            renderContent()
        })
        controls.addView(iconButton(Icon.PREV, Th.textPrimary, R.string.prev_track, 30) {
            Playback.previous()
        })
        controls.addView(playButton(68) { Playback.toggle() },
            LinearLayout.LayoutParams(dp(68), dp(68)).apply {
                leftMargin = dp(10); rightMargin = dp(10)
            })
        controls.addView(iconButton(Icon.NEXT, Th.textPrimary, R.string.next_track, 30) {
            Playback.next()
        })
        val repeatMode = Playback.player?.repeatMode ?: 0
        controls.addView(iconButton(
            if (repeatMode == 2) Icon.REPEAT_ONE else Icon.REPEAT,
            if (repeatMode != 0) Th.accent else Th.textSecondary,
            R.string.repeat_mode, 24
        ) {
            Playback.cycleRepeat()
            renderContent()
        })
        col.addView(controls)

        // Secondary row: favorite, add to playlist, queue.
        val secondary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        val fav = Store.isFavorite(t)
        secondary.addView(iconButton(
            if (fav) Icon.HEART_FILLED else Icon.HEART,
            if (fav) Th.accent else Th.textSecondary,
            R.string.favorites, 24
        ) {
            val nowFav = Store.toggleFavorite(t)
            onFavoriteToggled(t, nowFav)
            renderContent()
            renderMiniPlayer()
        })
        secondary.addView(iconButton(Icon.PLUS, Th.textSecondary, R.string.add_to_playlist, 24) {
            addToPlaylistDialog(t)
        }, LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = dp(28); rightMargin = dp(28)
        })
        secondary.addView(iconButton(Icon.QUEUE, Th.textSecondary, R.string.queue, 24) {
            queueDialog()
        })
        secondary.addView(iconButton(
            Icon.MOON, if (Playback.sleepActive) Th.accent else Th.textSecondary,
            R.string.sleep_timer, 24
        ) {
            sleepDialog()
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(28) })
        secondary.addView(iconButton(
            Icon.EXPAND, Th.textSecondary, R.string.effects_fullscreen, 24
        ) {
            effectsControlsVisible = true
            screen = Screen.EFFECTS
            render()
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(28) })
        col.addView(secondary)

        // v0.7.2: effects must be findable — a labeled button naming the
        // active preset, not only a bare expand icon.
        val fxLabel = when (Store.effectsPreset) {
            "plasma" -> R.string.fx_plasma
            "ring" -> R.string.fx_ring
            "particles" -> R.string.fx_particles
            else -> R.string.fx_tunnel
        }
        val fxBtn = pillButton(
            getString(R.string.effects_open, getString(fxLabel)), true
        ) {
            effectsControlsVisible = true
            screen = Screen.EFFECTS
            render()
        }
        val fxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        }
        fxRow.addView(fxBtn)
        col.addView(fxRow)

        if (waveVisible) {
            val wave = ReactiveWaveView(this).apply {
                waveEnabled = waveAllowed()
                mode = Store.visualizerType
            }
            col.addView(wave, LinearLayout.LayoutParams(-1, dp(waveDp)).apply {
                topMargin = dp(10)
            })
        }

        if (Playback.isBuffering) {
            col.addView(text(getString(R.string.buffering), 14f, Th.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, 0)
            })
        }
        Td.refreshFile(t.fileId) { if (screen == Screen.PLAYER) updatePlayerProgress() }
        updatePlayerProgress()
        return scroll
    }

    // ---------- fullscreen effects (v0.6) ----------
    /**
     * Theme background + particles (animated only here and on the full
     * player) with a big visualizer driven by the real playback RMS.
     * Minimal controls; tap toggles them, Back exits. Battery saver and
     * the animation setting still win: the scene goes static.
     */
    private fun fxPresetNameRes(value: String): Int = when (value) {
        "plasma" -> R.string.fx_plasma
        "ring" -> R.string.fx_ring
        "particles" -> R.string.fx_particles
        else -> R.string.fx_tunnel
    }

    /** Controls show on entry/tap, then fade out; never gone for good. */
    private fun scheduleEffectsHide() {
        effectsHideRunnable?.let { handler.removeCallbacks(it) }
        if (!effectsControlsVisible) return
        val r = Runnable {
            if (screen == Screen.EFFECTS && effectsControlsVisible) {
                effectsControlsVisible = false
                effectsBottom?.visibility = View.GONE
            }
        }
        effectsHideRunnable = r
        handler.postDelayed(r, 5000)
    }

    private fun effectsView(): View {
        val t = Playback.current ?: return homeView()
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener {
                // Toggle in place: rebuilding the screen here detached and
                // re-attached the GLSurfaceView, which can kill the app on
                // Mali drivers. The GL view must stay attached.
                effectsControlsVisible = !effectsControlsVisible
                effectsBottom?.visibility =
                    if (effectsControlsVisible) View.VISIBLE else View.GONE
                scheduleEffectsHide()
            }
        }
        // v0.7: own GLSL shader presets (OpenGL ES 2.0, Android 12-safe),
        // driven by bass/mid/high from our own PCM pipeline. Reduced/off
        // or battery saver -> static frame; GL failure -> Canvas wave.
        var useShader = !shaderFailed && Store.themeAnimation != "off"
        if (useShader) {
            val gl = try {
                shaderView ?: ShaderFxView(this).also { v ->
                    v.onFailure = {
                        shaderFailed = true
                        disposeShader()
                        toast(getString(R.string.fx_fallback))
                        if (screen == Screen.EFFECTS) renderContent()
                    }
                    shaderView = v
                }
            } catch (t: Throwable) {
                Logg.log("ShaderFx create failed preset=${Store.effectsPreset}: " +
                    "${t.javaClass.simpleName}: ${t.message}")
                shaderFailed = true
                useShader = false
                toast(getString(R.string.fx_fallback))
                null
            }
            var glView = gl
            if (glView != null && glView.parent != null && glView.parent !== frame) {
                // Never move a live GLSurfaceView between parents:
                // dispose and create fresh instead of silent fallback.
                Logg.log("ShaderFx view had stale parent, recreating fresh")
                disposeShader()
                glView = try {
                    ShaderFxView(this).also { v ->
                        v.onFailure = {
                            shaderFailed = true
                            disposeShader()
                            toast(getString(R.string.fx_fallback))
                            if (screen == Screen.EFFECTS) renderContent()
                        }
                        shaderView = v
                    }
                } catch (t: Throwable) {
                    Logg.log("ShaderFx recreate failed: ${t.javaClass.simpleName}: ${t.message}")
                    shaderFailed = true
                    useShader = false
                    toast(getString(R.string.fx_fallback))
                    null
                }
            }
            if (glView != null) {
                run {
                    val gl = glView
                    gl.preset = Store.effectsPreset
                    gl.animating = ambientAllowed()
                    if (gl.parent == null) {
                        frame.addView(gl, FrameLayout.LayoutParams(-1, -1))
                    }
                }
            }
        }
        if (!useShader) {
            frame.setBackgroundColor(Th.bg)
            if (shaderFailed) {
                frame.addView(text(getString(R.string.fx_fallback), 13f, Th.textSecondary).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(24), dp(120), dp(24), 0)
                }, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            }
            val wave = ReactiveWaveView(this).apply {
                waveEnabled = waveAllowed()
                mode = if (Store.visualizerType == "off") "bars" else Store.visualizerType
            }
            frame.addView(wave, FrameLayout.LayoutParams(-1, -1).apply {
                setMargins(dp(16), dp(90), dp(16), dp(150))
            })
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(36), dp(24), 0)
        }
        val fxTitle = text(t.title, 24f, Th.textPrimary, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        effectsTitleText = fxTitle
        titles.addView(fxTitle)
        val fxArtist = text(
            t.performer.ifBlank { getString(R.string.unknown_artist) },
            15f, Th.accent, true
        ).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) }
        effectsArtistText = fxArtist
        titles.addView(fxArtist)
                val presetLabel = text(
            getString(R.string.effects_current, getString(fxPresetNameRes(Store.effectsPreset))),
            14f, Th.textPrimary, true
        ).apply {
            gravity = Gravity.CENTER
            background = rounded(Th.bgElevated, 999, Th.outline)
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        effectsPresetLabel = presetLabel
        titles.addView(presetLabel, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(10)
            gravity = Gravity.CENTER_HORIZONTAL
        })
        if (Playback.sleepActive) {
            val sc = text(sleepLabel(), 13f, Th.accent, true)
            sleepChip = sc
            titles.addView(sc.apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
        }
        frame.addView(titles, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        run {
            val bottom = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(20), 0, dp(20), dp(28))
            }
            // Preset switcher: all four named chips in a 2x2 grid, tap
            // changes the shader live. Shown even when animation is off
            // so the effects are discoverable, with an enable button.
            run {
                val presets = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, dp(12))
                }
                val options = listOf(
                    "tunnel" to R.string.fx_tunnel,
                    "plasma" to R.string.fx_plasma,
                    "ring" to R.string.fx_ring,
                    "particles" to R.string.fx_particles
                )
                var chipRowView: LinearLayout? = null
                for ((index, pair) in options.withIndex()) {
                    val (value, labelRes) = pair
                    if (index % 2 == 0) {
                        chipRowView = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER
                        }
                        presets.addView(chipRowView, LinearLayout.LayoutParams(-2, -2).apply {
                            bottomMargin = dp(8)
                        })
                    }
                    chipRowView?.addView(
                        pillButton(getString(labelRes), Store.effectsPreset == value) {
                            Store.effectsPreset = value
                            Store.save()
                            shaderView?.preset = value
                            effectsPresetLabel?.text = getString(
                                R.string.effects_current, getString(labelRes))
                            effectsControlsVisible = true
                            effectsBottom?.visibility = View.VISIBLE
                            scheduleEffectsHide()
                            // Update chip states in place; do not rebuild
                            // the screen around a live GLSurfaceView.
                            for ((v2, chip) in fxChipViews) {
                                chip.background = if (v2 == value)
                                    rounded(Th.accent, 999, Th.accent, 2)
                                else rounded(Th.surface, 999, Th.outline)
                                (chip as? TextView)?.setTextColor(
                                    if (v2 == value) Th.onAccent else Th.textPrimary)
                            }
                        }.also { fxChipViews[value] = it },
                        LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
                    )
                }
                bottom.addView(presets)
                if (Store.themeAnimation == "off") {
                    bottom.addView(text(getString(R.string.effects_off_hint),
                        12f, Th.textSecondary).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, 0, 0, dp(8))
                    })
                    bottom.addView(pillButton(getString(R.string.effects_enable), true) {
                        Store.themeAnimation = "on"
                        Store.save()
                        effectsControlsVisible = true
                        renderContent()
                    }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
                }
            }
            val controls = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = rounded(Th.bgElevated, 999, Th.outline)
                setPadding(dp(14), dp(8), dp(14), dp(8))
            }
            controls.addView(iconButton(Icon.PREV, Th.textPrimary, R.string.prev_track, 28) {
                Playback.previous()
            })
            controls.addView(playButton(60) { Playback.toggle() },
                LinearLayout.LayoutParams(dp(60), dp(60)).apply {
                    leftMargin = dp(12); rightMargin = dp(12)
                })
            controls.addView(iconButton(Icon.NEXT, Th.textPrimary, R.string.next_track, 28) {
                Playback.next()
            })
            controls.addView(iconButton(Icon.CHEVRON_DOWN, Th.textPrimary, R.string.back, 26) {
                screen = Screen.PLAYER
                render()
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
            bottom.addView(controls)
            bottom.addView(text(getString(R.string.effects_hint), 12f, Th.textSecondary)
                .apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
            bottom.visibility = if (effectsControlsVisible) View.VISIBLE else View.GONE
            effectsBottom = bottom
            scheduleEffectsHide()
            frame.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        return frame
    }

    // ---------- track scan / check (v0.6) ----------
    private fun setScanUi(running: Boolean, label: String = "") {
        scanStatus?.text = label
        scanCancelBtn?.visibility = if (running) View.VISIBLE else View.GONE
        scanRowView?.visibility = if (running || label.isNotBlank()) View.VISIBLE else View.GONE
    }

    private fun scanResultDialog(total: Int, available: Int, unavailable: List<Track>, fresh: Int) {
        var msg = getString(R.string.scan_result, total, available, unavailable.size, fresh)
        if (unavailable.isNotEmpty()) {
            msg += "\n\n" + getString(R.string.scan_unavailable_title) + ":\n" +
                unavailable.take(30).joinToString("\n") {
                    "- " + it.title +
                        if (it.performer.isNotBlank()) " - " + it.performer else ""
                }
            if (unavailable.size > 30) msg += "\n..."
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.scan_tracks)
            .setMessage(msg)
            .setPositiveButton(R.string.confirm, null)
            .show()
    }

    /**
     * Background metadata scan of a whole source: pages of 100, progress +
     * cancel, exact addresses (chat/topic/message/unique id) compared with
     * what we had; unavailable tracks are marked. Audio files are never
     * downloaded — this is SearchChatMessages metadata only.
     */
    private fun scanSource(source: Source) {
        if (scanning) return
        scanning = true
        scanCancelled = false
        val baseline = tracks.toList()
        val baselineComplete = tracksTotal > 0 && baseline.size >= tracksTotal
        val found = mutableListOf<Track>()
        val foundIds = mutableSetOf<Long>()
        var fromId = 0L
        var total = tracksTotal
        setScanUi(true, getString(R.string.scan_running, 0, maxOf(total, 0)))
        fun finish(cancelled: Boolean) {
            scanning = false
            setScanUi(false)
            if (cancelled) {
                toast(getString(R.string.scan_cancelled))
                Logg.log("Scan ${source.title} cancelled at ${found.size}/$total")
                return
            }
            val diff = Logic.scanDiff(
                if (baselineComplete) baseline.map { it.key }.toSet() else emptySet(),
                found.map { it.key }.toSet()
            )
            val unavailableTracks = baseline.filter { it.key in diff.unavailableKeys }
            Store.unavailableKeys.removeAll(found.map { it.key }.toSet())
            Store.unavailableKeys.addAll(diff.unavailableKeys)
            Store.save()
            // Fresh metadata becomes the list + cache, in server order.
            if (currentSource?.key == source.key && trackQuery.isEmpty()) {
                tracks.clear()
                tracks.addAll(found)
                knownMessageIds.clear()
                knownMessageIds.addAll(foundIds)
                tracksTotal = total
                tracksFromId = 0
                TrackCache.save(source, tracks, tracksTotal)
                Store.markOpened(source, tracksTotal)
                trackAdapter?.notifyDataSetChanged()
                updateTracksStatus()
                updatePositionLabel()
            }
            Logg.log(
                "Scan ${source.title}: ${found.size} found, " +
                    "${diff.unavailableKeys.size} unavailable, ${diff.newKeys.size} new"
            )
            scanResultDialog(
                found.size, found.size - 0, unavailableTracks,
                if (baselineComplete) diff.newKeys.size else 0
            )
        }
        fun page() {
            if (scanCancelled) { finish(true); return }
            val topic = if (source.topicId != 0) TdApi.MessageTopicForum(source.topicId) else null
            Td.send(
                TdApi.SearchChatMessages(
                    source.chatId, topic, "", null, fromId, 0, 100,
                    TdApi.SearchMessagesFilterAudio()
                )
            ) { r ->
                when (r) {
                    is TdApi.FoundChatMessages -> {
                        total = r.totalCount
                        fromId = r.nextFromMessageId
                        for (m in r.messages) {
                            Track.fromMessage(m, source)?.let { t ->
                                if (foundIds.add(t.messageId)) found.add(t)
                            }
                        }
                        setScanUi(true, getString(R.string.scan_running, found.size, total))
                        if (fromId != 0L) page() else finish(false)
                    }
                    is TdApi.Error -> {
                        scanning = false
                        setScanUi(false)
                        toast(getString(R.string.err_load_tracks, Td.humanError(r)))
                    }
                    else -> finish(false)
                }
            }
        }
        page()
    }

    /** Playlist/favorites check: GetMessage per track, metadata only. */
    private fun scanPlaylist(list: List<Track>) {
        if (scanning || list.isEmpty()) return
        scanning = true
        scanCancelled = false
        val unavailable = mutableListOf<Track>()
        var checked = 0
        setScanUi(true, getString(R.string.scan_running, 0, list.size))
        fun step(i: Int) {
            if (scanCancelled) {
                scanning = false
                setScanUi(false)
                toast(getString(R.string.scan_cancelled))
                return
            }
            if (i >= list.size) {
                scanning = false
                setScanUi(false)
                Store.unavailableKeys.removeAll(
                    list.filter { it !in unavailable }.map { it.key }.toSet()
                )
                Store.unavailableKeys.addAll(unavailable.map { it.key })
                Store.save()
                trackAdapter?.notifyDataSetChanged()
                Logg.log("Playlist scan: ${list.size - unavailable.size}/${list.size} available")
                scanResultDialog(list.size, list.size - unavailable.size, unavailable, 0)
                return
            }
            val track = list[i]
            Td.refreshTrack(track) { fresh ->
                checked++
                if (fresh == null) unavailable.add(track)
                setScanUi(true, getString(R.string.scan_running, checked, list.size))
                step(i + 1)
            }
        }
        step(0)
    }

    // ---------- writing to bots (v0.6) + inline keyboards (v0.7) ----------
    /**
     * Some bots only give music through interaction: you send a query,
     * the bot answers with an inline keyboard of tracks, a tap on a
     * button makes it send the audio. v0.6 showed reply text but the
     * keyboard was effectively invisible (only the latest message, pill
     * rows in a horizontal scroll, edited markups ignored). v0.7 renders
     * every message's keyboard full-width under that message, like
     * Telegram, and handles edited markups via UpdateMessageEdited.
     * Nothing is ever pressed or sent automatically.
     */
    private fun botMsgFrom(msg: TdApi.Message): BotMsg? {
        val markup = msg.replyMarkup as? TdApi.ReplyMarkupInlineKeyboard
        val buttons = markup?.rows?.map { row ->
            row.map { btn ->
                val type = btn.type
                BotButton(
                    label = btn.text ?: "",
                    kind = Logic.botButtonKind(type.javaClass.simpleName),
                    data = (type as? TdApi.InlineKeyboardButtonTypeCallback)?.data,
                    url = (type as? TdApi.InlineKeyboardButtonTypeUrl)?.url,
                    copyText = (type as? TdApi.InlineKeyboardButtonTypeCopyText)?.text
                )
            }
        }?.let { rows ->
            val labels = Logic.botButtonRows(rows.map { r -> r.map { it.label } })
            // Rebuild keeping button objects, dropping blank labels/rows.
            rows.map { r -> r.filter { it.label.isNotBlank() } }
                .filter { it.isNotEmpty() }
                .also { check(it.size == labels.size || labels.isEmpty()) }
        } ?: emptyList()
        val text = when (val c = msg.content) {
            is TdApi.MessageText -> c.text?.text ?: ""
            is TdApi.MessageAudio -> "♪ " + listOfNotNull(
                c.audio.title?.takeIf { it.isNotBlank() },
                c.audio.performer?.takeIf { it.isNotBlank() }
            ).joinToString(" — ").ifBlank { c.audio.fileName ?: "Audio" }
            is TdApi.MessagePhoto -> c.caption?.text ?: ""
            is TdApi.MessageDocument -> c.caption?.text
                ?: c.document.fileName ?: ""
            is TdApi.MessageVideo -> c.caption?.text ?: ""
            is TdApi.MessageAnimation -> c.caption?.text ?: ""
            is TdApi.MessageVoiceNote -> c.caption?.text ?: ""
            is TdApi.MessageSticker -> c.sticker.emoji ?: ""
            else -> ""
        }
        if (text.isBlank() && buttons.isEmpty()) return null
        return BotMsg(
            msg.id,
            text.ifBlank { getString(R.string.bot_choose) },
            msg.isOutgoing,
            buttons
        )
    }

    private fun loadBotHistory(source: Source) {
        Td.send(TdApi.GetChatHistory(source.chatId, 0, 0, 50, false)) { r ->
            if (r !is TdApi.Messages) return@send
            if (currentSource?.key != source.key) return@send
            val msgs = r.messages.toList().reversed().mapNotNull { botMsgFrom(it) }
            botMessages.clear()
            botMessages.addAll(msgs.takeLast(40))
            botBusy = false
            // Default mode: chat when inline keyboards are waiting and
            // the user has not chosen a mode for this bot this session.
            if (source.key !in botModeChosen &&
                msgs.any { !it.outgoing && it.buttons.isNotEmpty() } &&
                botMode(source) != "chat" && screen == Screen.TRACKS
            ) {
                botModeBySource[source.key] = "chat"
                renderContent()
                return@send
            }
            renderBotReplies()
        }
        Td.fetchBotRisk(source.chatId) { risk ->
            if (currentSource?.key != source.key) return@fetchBotRisk
            val label = botRiskText ?: return@fetchBotRisk
            when (risk) {
                "scam" -> {
                    label.text = getString(R.string.bot_scam_warning)
                    label.visibility = View.VISIBLE
                }
                "fake" -> {
                    label.text = getString(R.string.bot_fake_warning)
                    label.visibility = View.VISIBLE
                }
                else -> label.visibility = View.GONE
            }
        }
    }

    private fun botSection(source: Source): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Th.surface, 20, Th.outline)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(text(getString(R.string.bot_replies), 15f, Th.textPrimary, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(pillButton(getString(R.string.bot_latest), false) {
            botRepliesScroll?.post { botRepliesScroll?.fullScroll(View.FOCUS_DOWN) }
        })
        box.addView(titleRow)
        box.addView(text(getString(R.string.bot_warning), 11f, Th.textSecondary).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, dp(6))
        })
        // Telegram's own SCAM/FAKE mark, when TDLib reports it.
        val risk = text("", 12f, Th.error, true).apply {
            background = rounded(Th.bgElevated, 14, Th.error)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            visibility = View.GONE
        }
        botRiskText = risk
        box.addView(risk, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        // Replies scroll inside a bounded box so the input row and the
        // track list stay reachable (v0.6 let the box eat the screen).
        val replies = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        botRepliesBox = replies
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            minimumHeight = dp(110)
            addView(replies, ViewGroup.LayoutParams(-1, -2))
        }
        botRepliesScroll = scroll
        box.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        renderBotReplies()
        return box
    }


    /** Pinned bot input row: always visible above mini-player/tab bar. */
    private fun botInputRow(source: Source): View {
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Th.surface, 20, Th.outline)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val input = input(R.string.bot_write_hint, InputType.TYPE_CLASS_TEXT)
        input.setText(botDraft)
        input.setSelection(botDraft.length)
        input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                botDraft = s?.toString() ?: ""
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        inputRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply {
            rightMargin = dp(8)
        })
        inputRow.addView(primaryButton(getString(R.string.bot_send)) {
            val text = input.text.toString().trim()
            if (text.isEmpty() || botBusy) return@primaryButton
            input.setText("")
            botDraft = ""
            botBusy = true
            renderBotReplies()
            Td.sendBotText(source.chatId, text) { error ->
                if (error != null) {
                    botBusy = false
                    toast(error)
                    renderBotReplies()
                } else {
                    // Replies arrive via updates; fallback refreshes in
                    // case an update was missed while syncing.
                    for (delay in listOf(1200L, 3000L)) {
                        handler.postDelayed({
                            if (currentSource?.key == source.key && screen == Screen.TRACKS) {
                                loadBotHistory(source)
                            }
                        }, delay)
                    }
                }
            }
        }, LinearLayout.LayoutParams(-2, -2))
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                (inputRow.getChildAt(1) as? View)?.performClick()
                true
            } else false
        }
        return inputRow
    }

    private fun openUrlConfirm(url: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.bot_open_link_title)
            .setMessage(url)
            .setPositiveButton(R.string.bot_open_link) { _, _ ->
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.onFailure { toast(getString(R.string.bot_button_unsupported)) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pressBotInline(source: Source, msg: BotMsg, btn: BotButton) {
        if (botBusy) return
        when (btn.kind) {
            "callback" -> {
                val data = btn.data ?: return
                botBusy = true
                renderBotReplies()
                Td.pressBotButton(source.chatId, msg.messageId, data) { answer, url, error ->
                    botBusy = false
                    when {
                        error != null -> toast(error)
                        !url.isNullOrBlank() -> openUrlConfirm(url)
                        !answer.isNullOrBlank() -> toast(answer)
                    }
                    renderBotReplies()
                    // The bot now edits the keyboard or sends audio;
                    // updates handle it live, these are fallbacks.
                    for (delay in listOf(900L, 2500L)) {
                        handler.postDelayed({
                            if (currentSource?.key == source.key && screen == Screen.TRACKS) {
                                loadBotHistory(source)
                            }
                        }, delay)
                    }
                }
            }
            "url" -> btn.url?.let { openUrlConfirm(it) }
                ?: toast(getString(R.string.bot_button_unsupported))
            "copy" -> {
                btn.copyText?.let { copyToClipboard(it) }
                toast(getString(R.string.bot_copied))
            }
            "disabled" -> Unit
            else -> toast(getString(R.string.bot_button_unsupported))
        }
    }

    private fun renderBotReplies() {
        val box = botRepliesBox ?: return
        val source = currentSource ?: return
        box.removeAllViews()
        val visible = botMessages.takeLast(14)
        if (visible.isEmpty() && !botBusy) {
            box.addView(text(getString(R.string.bot_no_replies), 13f, Th.textSecondary))
            return
        }
        for (msg in visible) {
            val bubble = text(msg.text.take(900), 13f,
                if (msg.outgoing) Th.accent else Th.textPrimary)
            bubble.background = rounded(
                if (msg.outgoing) Th.accentSoft else Th.bgElevated, 16,
                if (msg.outgoing) Th.accent else Th.outline
            )
            bubble.setPadding(dp(12), dp(8), dp(12), dp(8))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (msg.outgoing) Gravity.END else Gravity.START
            }
            row.addView(bubble, LinearLayout.LayoutParams(-2, -2))
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = if (msg.buttons.isEmpty()) dp(6) else dp(4)
            })
            // Inline keyboard of THIS message, full-width rows like
            // Telegram: track lists are one long button per row and
            // must be readable and tappable, not pills in a side scroll.
            for (buttonRow in msg.buttons) {
                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                for (btn in buttonRow) {
                    val b = Button(this).apply {
                        text = btn.label
                        isAllCaps = false
                        textSize = 13f
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setTextColor(
                            if (btn.kind == "disabled") Th.textDisabled else Th.accent
                        )
                        background = rounded(Th.surfaceVariant, 12, Th.outline)
                        minHeight = dp(44)
                        minimumHeight = dp(44)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        isEnabled = btn.kind != "disabled" && !botBusy
                        alpha = if (botBusy) 0.55f else 1f
                        setOnClickListener { pressBotInline(source, msg, btn) }
                    }
                    btnRow.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        rightMargin = dp(6)
                    })
                }
                box.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(6)
                })
            }
        }
        if (botBusy) {
            val waiting = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), 0, dp(4))
            }
            waiting.addView(ProgressBar(this).apply {
                isIndeterminate = true
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(10) })
            waiting.addView(text(getString(R.string.bot_waiting), 13f, Th.textSecondary))
            box.addView(waiting)
        }
        // Keep the newest reply/keyboard in view.
        botRepliesScroll?.post {
            botRepliesScroll?.fullScroll(View.FOCUS_DOWN)
        }
        botRepliesScroll?.postDelayed({
            botRepliesScroll?.fullScroll(View.FOCUS_DOWN)
        }, 120)
    }

    /** The source a track came from, for pinning from the player. */
    private fun sourceOfTrack(t: Track): Source {
        val chatId = if (t.sourceChatId != 0L) t.sourceChatId else t.chatId
        val kind = runCatching { SourceKind.valueOf(t.sourceKind) }
            .getOrDefault(SourceKind.PRIVATE)
        return Source(
            chatId, t.sourceTopicId, t.sourceTitle, kind,
            getString(
                when (kind) {
                    SourceKind.GROUP -> R.string.type_group
                    SourceKind.ROOM -> R.string.type_room
                    SourceKind.CHANNEL -> R.string.type_channel
                    SourceKind.BOT -> R.string.type_bot
                    SourceKind.SAVED -> R.string.type_saved
                    SourceKind.PRIVATE -> R.string.type_private
                }
            )
        )
    }

    private fun queueDialog() {
        val queue = Playback.queue
        if (queue.isEmpty()) return
        val names = queue.mapIndexed { i, tr ->
            (if (i == Playback.index) "▶ " else "") + tr.title +
                if (tr.performer.isNotBlank()) " — " + tr.performer else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.queue)
            .setItems(names) { _, which -> Playback.playQueue(this, queue, which) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updatePlayerProgress() {
        val bar = seekBar ?: return
        val exo = Playback.player ?: return
        val dur = exo.duration
        if (dur > 0 && !userSeeking) {
            bar.progress = (exo.currentPosition * 1000 / dur).toInt()
        }
        val frac = Playback.bufferedFraction()
        if (frac >= 0) {
            bar.secondaryProgress = (frac * 1000).toInt()
            val t = Playback.current
            if (t != null && t.durationSec > 0) {
                bufferedLabel?.text = getString(
                    R.string.buffered_to,
                    formatDuration((frac * t.durationSec).toInt())
                )
            }
        }
        timeLabel?.text = formatMs(exo.currentPosition) + " / " +
            formatMs(if (dur > 0) dur else (Playback.current?.durationSec ?: 0) * 1000L)
    }

    companion object {
        private var currentActivity: MainActivity? = null
        private var listenersRegistered = false
        private const val REQ_IMPORT_THEME = 42
        private const val REQ_EXPORT_BACKUP = 43
        private const val REQ_IMPORT_BACKUP = 44
        private const val DONATION_ADDRESS = "UQDR507Uz6prXUDW2owNlorL4w9xvs-WUqEUKCn6nAXiWKL5"
    }
}
