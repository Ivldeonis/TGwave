package ua.tgwave.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.min

/**
 * Streaming DataSource over TDLib partial downloads.
 * Reads from the local file; at the edge of the downloaded prefix it waits
 * for more bytes instead of returning EOF. A far seek opens at a new
 * position, which starts a new DownloadFile from that offset.
 */
class TdDataSource : BaseDataSource(true) {
    private var uri: Uri? = null
    private var fileId: Int = 0
    private var position: Long = 0
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var raf: RandomAccessFile? = null
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        fileId = dataSpec.uri.lastPathSegment?.toIntOrNull()
            ?: throw IOException("Bad TGWave uri: ${dataSpec.uri}")
        position = dataSpec.position
        transferInitializing(dataSpec)

        val file = awaitFileState()
        val total = totalSize(file)
        if (total > 0 && position >= total) {
            bytesRemaining = 0
            opened = true
            transferStarted(dataSpec)
            return 0
        }
        // Ask TDLib for bytes starting exactly where the player wants them.
        if (!covers(file, position)) {
            Logg.log("Stream: download file $fileId from offset $position")
            Td.download(fileId, position, priority = 32)
        }
        val path = awaitPath()
        raf = RandomAccessFile(File(path), "r")
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            total > 0 -> total - position
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    private fun totalSize(file: org.drinkless.tdlib.TdApi.File?): Long {
        if (file == null) return Playback.trackSize(fileId)
        return when {
            file.size > 0 -> file.size
            file.expectedSize > 0 -> file.expectedSize
            else -> Playback.trackSize(fileId)
        }
    }

    private fun covers(file: org.drinkless.tdlib.TdApi.File?, pos: Long): Boolean {
        val local = file?.local ?: return false
        if (local.isDownloadingCompleted) return true
        return pos >= local.downloadOffset &&
            pos < local.downloadOffset + local.downloadedPrefixSize
    }

    private fun awaitFileState(): org.drinkless.tdlib.TdApi.File? {
        var file = Td.fileState(fileId)
        if (file != null) return file
        val latch = java.util.concurrent.CountDownLatch(1)
        Td.refreshFile(fileId) { latch.countDown() }
        latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
        file = Td.fileState(fileId)
        return file
    }

    private fun awaitPath(): String {
        val deadline = System.currentTimeMillis() + 45_000
        while (System.currentTimeMillis() < deadline) {
            val local = Td.fileState(fileId)?.local
            val path = local?.path
            if (!path.isNullOrEmpty() && File(path).exists()) return path
            if (local != null && !local.isDownloadingActive && !local.isDownloadingCompleted) {
                Td.download(fileId, position, priority = 32)
            }
            Thread.sleep(80)
        }
        throw IOException("TDLib did not start the download")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val available = awaitAvailable()
        if (available <= 0) return C.RESULT_END_OF_INPUT
        val toRead = min(
            length.toLong(),
            min(available, if (bytesRemaining == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else bytesRemaining)
        ).toInt()
        val r = raf ?: throw IOException("DataSource not open")
        synchronized(r) {
            r.seek(position)
            val n = r.read(buffer, offset, toRead)
            if (n > 0) {
                position += n
                if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= n
                bytesTransferred(n)
            }
            return n
        }
    }

    /** Bytes readable from [position] right now; blocks at the download edge. */
    private fun awaitAvailable(): Long {
        val deadline = System.currentTimeMillis() + 45_000
        var requested = false
        while (true) {
            val file = Td.fileState(fileId)
            val local = file?.local
            val total = totalSize(file)
            if (local != null) {
                if (local.isDownloadingCompleted) {
                    return if (total > 0) (total - position).coerceAtLeast(0) else Long.MAX_VALUE / 4
                }
                val prefixEnd = local.downloadOffset + local.downloadedPrefixSize
                if (position >= local.downloadOffset && position < prefixEnd) {
                    return prefixEnd - position
                }
                if (!local.isDownloadingActive && !requested) {
                    Logg.log("Stream: resume download file $fileId at $position")
                    Td.download(fileId, position, priority = 32)
                    requested = true
                }
            }
            if (System.currentTimeMillis() > deadline) {
                throw IOException("Timed out waiting for downloaded bytes")
            }
            Thread.sleep(80)
        }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (opened) transferEnded()
        opened = false
        try { raf?.close() } catch (_: Throwable) {}
        raf = null
        uri = null
    }
}

/** Live RMS level of our own playback pipeline (no microphone).
 *  Fed by TeeAudioProcessor inside ExoPlayer's audio sink: it taps the
 *  decoded PCM buffers we are already playing and only measures them. */
object AudioLevel {
    @Volatile var rms: Float = 0f
        private set
    @Volatile var peak: Float = 0f
        private set
    @Volatile var updatedAtMs: Long = 0
        private set

    val sink = object : TeeAudioProcessor.AudioBufferSink {
        private var encoding: Int = android.media.AudioFormat.ENCODING_PCM_16BIT
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            this.encoding = encoding
        }
        override fun handleBuffer(buffer: ByteBuffer) {
            try {
                val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                var sum = 0.0
                var count = 0
                var max = 0f
                when (encoding) {
                    android.media.AudioFormat.ENCODING_PCM_FLOAT -> {
                        while (dup.remaining() >= 4) {
                            val v = dup.float
                            sum += (v * v).toDouble(); count++
                            val a = kotlin.math.abs(v); if (a > max) max = a
                        }
                    }
                    android.media.AudioFormat.ENCODING_PCM_8BIT -> {
                        while (dup.hasRemaining()) {
                            val v = (dup.get().toInt() and 0xFF) / 128f - 1f
                            sum += (v * v).toDouble(); count++
                            val a = kotlin.math.abs(v); if (a > max) max = a
                        }
                    }
                    else -> { // PCM 16-bit, the normal case
                        while (dup.remaining() >= 2) {
                            val v = dup.short / 32768f
                            sum += (v * v).toDouble(); count++
                            val a = kotlin.math.abs(v); if (a > max) max = a
                        }
                    }
                }
                if (count > 0) {
                    val level = sqrt(sum / count).toFloat().coerceIn(0f, 1f)
                    // Fast attack, slower release so the wave dances, not flickers.
                    rms = if (level > rms) level else rms * 0.72f + level * 0.28f
                    peak = if (max > peak) max else peak * 0.85f
                    updatedAtMs = System.currentTimeMillis()
                }
            } catch (_: Throwable) {
            }
        }
    }
}

object Playback {
    var player: ExoPlayer? = null
        private set
    var queue: List<Track> = emptyList()
        private set
    var index: Int = -1
        private set
    var errorMessage: String? = null
    val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var pendingQueue: Pair<List<Track>, Int>? = null
    private var pendingShuffle = false
    private var service: PlayerService? = null

    val current: Track? get() = queue.getOrNull(index)
    val isPlaying: Boolean get() = player?.isPlaying == true
    val isBuffering: Boolean get() = player?.playbackState == Player.STATE_BUFFERING

    fun trackSize(fileId: Int): Long =
        queue.firstOrNull { it.fileId == fileId }?.sizeBytes
            ?: Store.favorites.firstOrNull { it.fileId == fileId }?.sizeBytes
            ?: 0

    /** Fraction of the current file already downloaded ahead (0..1), -1 unknown. */
    fun bufferedFraction(): Float {
        val t = current ?: return -1f
        val file = Td.fileState(t.fileId) ?: return -1f
        val total = if (file.size > 0) file.size else t.sizeBytes
        if (total <= 0) return -1f
        if (file.local.isDownloadingCompleted) return 1f
        val end = file.local.downloadOffset + file.local.downloadedPrefixSize
        return (end.toFloat() / total).coerceIn(0f, 1f)
    }

    fun notifyChanged() = listeners.forEach { it() }

    fun playQueue(ctx: Context, tracks: List<Track>, startIndex: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        pendingQueue = tracks to startIndex
        pendingShuffle = shuffle
        ensureService(ctx)
        applyPending()
    }

    fun ensureService(ctx: Context) {
        val intent = Intent(ctx, PlayerService::class.java)
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent)
        else ctx.startService(intent)
    }

    internal fun attach(svc: PlayerService, exo: ExoPlayer) {
        service = svc
        player = exo
        if (pendingQueue != null) applyPending()
        else restoreSavedQueue()
        notifyChanged()
    }

    internal fun detach() {
        persist()
        player = null
        service = null
        notifyChanged()
    }

    private fun mediaItem(t: Track): MediaItem =
        MediaItem.Builder()
            .setUri(Uri.parse("tgwave://file/${t.fileId}"))
            .setMediaId(t.uniqueId.ifEmpty { "${t.chatId}:${t.messageId}" })
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(t.title)
                    .setArtist(t.performer)
                    .setAlbumTitle(t.sourceTitle)
                    .build()
            )
            .build()

    private fun applyPending() {
        val exo = player ?: return
        val (tracks, start) = pendingQueue ?: return
        pendingQueue = null
        queue = tracks
        Store.registerKnown(tracks)
        index = start.coerceIn(0, tracks.size - 1)
        errorMessage = null
        exo.shuffleModeEnabled = pendingShuffle
        exo.setMediaItems(tracks.map { mediaItem(it) }, index, 0)
        exo.prepare()
        exo.play()
        Logg.log("Play queue of ${tracks.size}, start $index, shuffle=$pendingShuffle")
        prefetchNext()
        persist()
        service?.updateNotification()
        notifyChanged()
    }

    private fun restoreSavedQueue() {
        val exo = player ?: return
        if (queue.isNotEmpty()) return
        val saved = Store.loadQueue() ?: return
        queue = saved.first
        index = saved.second.coerceIn(0, queue.size - 1)
        exo.setMediaItems(queue.map { mediaItem(it) }, index, saved.third)
        exo.prepare()
        exo.pause()
        Logg.log("Restored saved queue of ${queue.size} at $index")
        service?.updateNotification()
    }

    fun toggle() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause()
        else {
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
            exo.play()
        }
        persist()
        service?.updateNotification()
        notifyChanged()
    }

    fun next() { player?.seekToNextMediaItem(); }
    fun previous() { player?.seekToPreviousMediaItem(); }
    fun seekTo(ms: Long) { player?.seekTo(ms) }

    fun toggleShuffle(): Boolean {
        val exo = player ?: return false
        exo.shuffleModeEnabled = !exo.shuffleModeEnabled
        notifyChanged()
        return exo.shuffleModeEnabled
    }

    /** 0 = off, 1 = all, 2 = one. Returns new mode. */
    fun cycleRepeat(): Int {
        val exo = player ?: return 0
        exo.repeatMode = when (exo.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        notifyChanged()
        return exo.repeatMode
    }

    internal fun onTransition(newIndex: Int) {
        val previous = current
        index = newIndex
        // Cache policy: a non-favorite track is temporary. Once we move on,
        // delete its file (favorites/none modes); smart mode keeps LRU cache.
        if (previous != null && previous.fileId != current?.fileId &&
            Store.cacheMode != "smart" &&
            previous.fileId !in Store.favoriteFileIds()
        ) {
            val nextId = queue.getOrNull(player?.nextMediaItemIndex ?: -1)?.fileId
            if (previous.fileId != nextId) {
                Logg.log("Cache policy: deleting temporary file ${previous.fileId} (${previous.title})")
                Td.deleteFile(previous.fileId)
            }
        }
        errorMessage = null
        Logg.log("Now playing: ${current?.title} (${index + 1}/${queue.size})")
        prefetchNext()
        persist()
        service?.updateNotification()
        notifyChanged()
    }

    private fun prefetchNext() {
        val exo = player ?: return
        val nextIndex = exo.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) return
        val t = queue.getOrNull(nextIndex) ?: return
        val local = Td.fileState(t.fileId)?.local
        if (local?.isDownloadingCompleted == true) return
        // First chunk of the next track, low priority.
        Td.download(t.fileId, 0, priority = 8, limit = 1024 * 1024)
    }

    internal fun onError(e: PlaybackException) {
        errorMessage = e.message ?: e.errorCodeName
        Logg.log("Playback error: ${e.errorCodeName} ${e.message}")
        service?.updateNotification()
        notifyChanged()
    }

    fun persist() {
        val exo = player ?: return
        if (queue.isNotEmpty()) Store.saveQueue(queue, index.coerceAtLeast(0), exo.currentPosition)
    }
}

class PlayerService : Service() {
    private lateinit var exo: ExoPlayer
    private lateinit var session: MediaSession
    private lateinit var nm: NotificationManager

    companion object {
        const val ACTION_PLAY_PAUSE = "ua.tgwave.app.PLAY_PAUSE"
        const val ACTION_NEXT = "ua.tgwave.app.NEXT"
        const val ACTION_PREV = "ua.tgwave.app.PREV"
        private const val CHANNEL = "playback"
        private const val NOTIF_ID = 1
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Themes.applyStored()
        Logg.init(this)
        Td.init(this)
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 10_000, 15_000)
            .build()
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(TeeAudioProcessor(AudioLevel.sink)))
                .build()
        }
        exo = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory { TdDataSource() })
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.setWakeMode(C.WAKE_MODE_NETWORK)

        session = MediaSession(this, "TGWave")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = Playback.toggle().let { if (!Playback.isPlaying) Playback.toggle() }
            override fun onPause() { if (Playback.isPlaying) Playback.toggle() }
            override fun onSkipToNext() = Playback.next()
            override fun onSkipToPrevious() = Playback.previous()
            override fun onSeekTo(pos: Long) = Playback.seekTo(pos)
            override fun onStop() { if (Playback.isPlaying) Playback.toggle() }
        })
        session.setMediaButtonReceiver(
            PendingIntent.getService(
                this, 0,
                Intent(this, PlayerService::class.java).setAction(Intent.ACTION_MEDIA_BUTTON),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        session.isActive = true

        exo.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                Playback.onTransition(exo.currentMediaItemIndex)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateNotification()
                Playback.notifyChanged()
                if (!isPlaying) Playback.persist()
            }
            override fun onPlaybackStateChanged(state: Int) {
                updateNotification()
                Playback.notifyChanged()
            }
            override fun onPlayerError(error: PlaybackException) = Playback.onError(error)
        })

        Playback.attach(this, exo)
        startForegroundCompat(buildNotification())
        Logg.log("PlayerService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> Playback.toggle()
            ACTION_NEXT -> Playback.next()
            ACTION_PREV -> Playback.previous()
            Intent.ACTION_MEDIA_BUTTON -> {
                @Suppress("DEPRECATION")
                val event = intent.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT)
                if (event?.action == android.view.KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        android.view.KeyEvent.KEYCODE_HEADSETHOOK -> Playback.toggle()
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> Playback.next()
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Playback.previous()
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> if (!Playback.isPlaying) Playback.toggle()
                        android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> if (Playback.isPlaying) Playback.toggle()
                    }
                }
            }
        }
        startForegroundCompat(buildNotification())
        return START_STICKY
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun actionIntent(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code,
            Intent(this, PlayerService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun coverBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Th.bgElevated)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Th.accent
        canvas.drawCircle(128f, 104f, 44f, paint)
        paint.color = Th.waveform
        val heights = floatArrayOf(30f, 52f, 72f, 52f, 34f)
        heights.forEachIndexed { i, h ->
            val x = 52f + i * 34f
            canvas.drawRoundRect(x, 216f - h, x + 16f, 216f, 8f, 8f, paint)
        }
        return bmp
    }

    fun buildNotification(): Notification {
        val t = Playback.current
        val playing = Playback.isPlaying
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setLargeIcon(coverBitmap())
            .setContentTitle(t?.title ?: getString(R.string.app_name))
            .setContentText(
                when {
                    Playback.isBuffering -> getString(R.string.buffering)
                    t != null -> listOf(t.performer, t.sourceTitle)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    else -> getString(R.string.tagline)
                }
            )
            .setContentIntent(contentIntent)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(Th.accent)
            .setOngoing(playing)
            .addAction(android.R.drawable.ic_media_previous, getString(R.string.prev_track), actionIntent(ACTION_PREV, 1))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                getString(if (playing) R.string.pause_track else R.string.play_track),
                actionIntent(ACTION_PLAY_PAUSE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, getString(R.string.next_track), actionIntent(ACTION_NEXT, 3))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        return builder.build()
    }

    fun updateNotification() {
        updateSessionState()
        try {
            nm.notify(NOTIF_ID, buildNotification())
        } catch (e: Throwable) {
            Logg.log("Notification failed: ${e.message}")
        }
    }

    private fun updateSessionState() {
        val t = Playback.current
        val state = when {
            Playback.isBuffering -> PlaybackState.STATE_BUFFERING
            Playback.isPlaying -> PlaybackState.STATE_PLAYING
            t != null -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_NONE
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
                )
                .setState(state, exo.currentPosition, if (Playback.isPlaying) 1f else 0f)
                .build()
        )
        if (t != null) {
            session.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, t.performer)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, t.sourceTitle)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, t.durationSec * 1000L)
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverBitmap())
                    .build()
            )
        }
    }

    override fun onDestroy() {
        Playback.detach()
        session.release()
        exo.release()
        super.onDestroy()
    }
}
