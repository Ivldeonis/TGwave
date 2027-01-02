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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
    /** Spectrum summary of our own PCM (v0.7): bass/mid/high, 0..1. */
    @Volatile var bass: Float = 0f
        private set
    @Volatile var mid: Float = 0f
        private set
    @Volatile var high: Float = 0f
        private set
    @Volatile var bands: FloatArray = FloatArray(24)
        private set
    @Volatile var updatedAtMs: Long = 0
        private set

    /**
     * Immutable snapshot for background render threads (v0.7.4).
     * The GL thread must never touch ExoPlayer/Media3: the user's log
     * showed IllegalStateException "Player is accessed on the wrong
     * thread" from drawFrame reading Playback.isPlaying. Spectrum,
     * level and playing state are published here atomically from the
     * audio/main threads; renderers read only this snapshot.
     */
    data class Snapshot(
        val rms: Float = 0f, val bass: Float = 0f, val mid: Float = 0f,
        val high: Float = 0f, val playing: Boolean = false,
        val updatedAtMs: Long = 0
    )
    @Volatile var snapshot: Snapshot = Snapshot()
        private set
    @Volatile private var playingSnapshot: Boolean = false

    /** Main thread only (player listener): publish playing state. */
    fun publishPlaying(playing: Boolean) {
        playingSnapshot = playing
        snapshot = snapshot.copy(playing = playing)
    }

    private fun publishSnapshot() {
        snapshot = Snapshot(rms, bass, mid, high, playingSnapshot, updatedAtMs)
    }

    val sink = object : TeeAudioProcessor.AudioBufferSink {
        private var encoding: Int = android.media.AudioFormat.ENCODING_PCM_16BIT
        private var sampleRate: Int = 44100
        private var channels: Int = 2
        // Mono accumulation for the FFT; 1024 samples ~23 ms at 44.1 kHz.
        private val mono = FloatArray(1024)
        private var monoPos = 0
        private var frameSum = 0f
        private var frameCount = 0

        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            this.encoding = encoding
            if (sampleRateHz > 0) sampleRate = sampleRateHz
            if (channelCount > 0) channels = channelCount
            monoPos = 0; frameSum = 0f; frameCount = 0
        }

        private fun feed(v: Float) {
            frameSum += v
            if (++frameCount >= channels) {
                mono[monoPos++] = frameSum / channels
                frameSum = 0f; frameCount = 0
                if (monoPos >= mono.size) {
                    monoPos = 0
                    val fresh = Logic.bandLevels(mono, sampleRate, 24)
                    val old = bands
                    val merged = FloatArray(fresh.size) { i ->
                        val o = old.getOrElse(i) { 0f }
                        if (fresh[i] > o) fresh[i] else o * 0.72f + fresh[i] * 0.28f
                    }
                    bands = merged
                    val (b, m, h) = Logic.bassMidHigh(merged)
                    bass = b; mid = m; high = h
                }
            }
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            try {
                val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                var sum = 0.0
                var count = 0
                var max = 0f
                fun accept(v: Float) {
                    sum += (v * v).toDouble(); count++
                    val a = kotlin.math.abs(v); if (a > max) max = a
                    feed(v)
                }
                when (encoding) {
                    android.media.AudioFormat.ENCODING_PCM_FLOAT -> {
                        while (dup.remaining() >= 4) accept(dup.float)
                    }
                    android.media.AudioFormat.ENCODING_PCM_8BIT -> {
                        while (dup.hasRemaining()) {
                            accept((dup.get().toInt() and 0xFF) / 128f - 1f)
                        }
                    }
                    else -> { // PCM 16-bit, the normal case
                        while (dup.remaining() >= 2) accept(dup.short / 32768f)
                    }
                }
                if (count > 0) {
                    val level = sqrt(sum / count).toFloat().coerceIn(0f, 1f)
                    // Fast attack, slower release so the wave dances, not flickers.
                    rms = if (level > rms) level else rms * 0.72f + level * 0.28f
                    peak = if (max > peak) max else peak * 0.85f
                    updatedAtMs = System.currentTimeMillis()
                    publishSnapshot()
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
    /** Human "track unavailable, skipped" notice for the UI toast. */
    var noticeMessage: String? = null
    private var pendingPlay = false
    private var recoveringKey: String? = null
    private val errorRecoveredKeys = mutableSetOf<String>()
    private var recordedKey: String? = null
    private var appCtx: Context? = null

    // Sleep timer (v0.6): lives here + in the foreground service process,
    // so it survives the activity being minimized or closed.
    var sleepEndsAtMs: Long = 0
        private set
    var sleepAtTrackEnd: Boolean = false
        private set
    private val sleepHandler = Handler(Looper.getMainLooper())
    private var sleepTick: Runnable? = null
    val sleepActive: Boolean get() = sleepEndsAtMs > 0 || sleepAtTrackEnd
    val sleepRemainingMs: Long
        get() = if (sleepEndsAtMs > 0) (sleepEndsAtMs - System.currentTimeMillis()).coerceAtLeast(0) else 0

    /** minutes > 0: timed; minutes == 0: end of track; minutes < 0: off. */
    fun setSleepTimer(minutes: Int) {
        cancelSleepTicks()
        player?.volume = 1f
        when {
            minutes > 0 -> {
                sleepEndsAtMs = System.currentTimeMillis() + minutes * 60_000L
                sleepAtTrackEnd = false
                scheduleSleepTick()
                Logg.log("Sleep timer: $minutes min")
            }
            minutes == 0 -> {
                sleepEndsAtMs = 0
                sleepAtTrackEnd = true
                Logg.log("Sleep timer: end of track")
            }
            else -> {
                sleepEndsAtMs = 0
                sleepAtTrackEnd = false
                Logg.log("Sleep timer: off")
            }
        }
        service?.updateNotification()
        notifyChanged()
    }

    private fun cancelSleepTicks() {
        sleepTick?.let { sleepHandler.removeCallbacks(it) }
        sleepTick = null
    }

    private fun scheduleSleepTick() {
        cancelSleepTicks()
        val tick = object : Runnable {
            override fun run() {
                val remaining = sleepRemainingMs
                if (sleepEndsAtMs == 0L) return
                if (remaining <= 0L) {
                    sleepEndsAtMs = 0
                    player?.pause()
                    player?.volume = 1f
                    Logg.log("Sleep timer fired: paused")
                    persist()
                    service?.updateNotification()
                    notifyChanged()
                    return
                }
                // Smooth fade over the last 10 seconds.
                player?.volume = Logic.sleepFadeVolume(remaining)
                sleepHandler.postDelayed(this, if (remaining < 12_000) 250 else 1000)
            }
        }
        sleepTick = tick
        sleepHandler.postDelayed(tick, 500)
    }

    fun setSpeed(speed: Float) {
        Store.playbackSpeed = Logic.clampSpeed(speed)
        Store.save()
        player?.setPlaybackSpeed(Store.playbackSpeed)
        Logg.log("Playback speed: ${Store.playbackSpeed}x")
        notifyChanged()
    }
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
        appCtx = ctx.applicationContext
        pendingPlay = true
        pendingQueue = tracks to startIndex
        pendingShuffle = shuffle
        ensureService(ctx)
        applyPending()
    }

    fun ensureService(ctx: Context) {
        appCtx = ctx.applicationContext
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
        recoveringKey = null
        errorRecoveredKeys.clear()
        recordedKey = null
        exo.shuffleModeEnabled = pendingShuffle || Store.defaultShuffle
        exo.repeatMode = Store.defaultRepeat
        exo.setPlaybackSpeed(Store.playbackSpeed)
        exo.volume = 1f
        exo.setMediaItems(tracks.map { mediaItem(it) }, index, 0)
        exo.prepare()
        if (pendingPlay) exo.play() else exo.pause()
        pendingPlay = false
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
        exo.repeatMode = Store.defaultRepeat
        exo.shuffleModeEnabled = Store.defaultShuffle
        exo.setPlaybackSpeed(Store.playbackSpeed)
        exo.setMediaItems(queue.map { mediaItem(it) }, index, saved.third)
        // Do not prepare yet: after a restart the saved file id may be dead
        // and preparing it produced the "dead song" (error, Play did
        // nothing). Refresh the current track's message first; Play then
        // prepares with a live file id.
        Logg.log("Restored saved queue of ${queue.size} at $index (not prepared)")
        service?.updateNotification()
        current?.let { t ->
            Td.refreshTrack(t) { fresh ->
                if (fresh != null && fresh.fileId != t.fileId) {
                    replaceQueueTrack(index, fresh)
                    Logg.log("Restored track file id refreshed: ${t.fileId} -> ${fresh.fileId}")
                } else if (fresh == null) {
                    markUnavailable(t)
                }
                notifyChanged()
            }
        }
    }

    private fun replaceQueueTrack(at: Int, fresh: Track) {
        if (at !in queue.indices) return
        val copy = queue.toMutableList()
        copy[at] = fresh
        queue = copy
        player?.replaceMediaItem(at, mediaItem(fresh))
        Store.registerKnown(listOf(fresh))
    }

    private fun markUnavailable(t: Track) {
        if (Store.unavailableKeys.add(t.key)) Store.save()
        Logg.log("Track unavailable: ${t.title} (${t.chatId}/${t.messageId})")
    }

    fun isUnavailable(t: Track): Boolean = t.key in Store.unavailableKeys

    /**
     * Play/pause that actually starts playback after a restart or an error:
     * refreshes the current track from its Telegram message (fresh file id),
     * rebuilds the item if needed, prepares and plays. If the track is
     * gone, says so in human words and moves to the next playable track
     * instead of leaving a dead button.
     */
    fun toggle() {
        val exo = player
        if (exo == null) {
            // Service not up yet (fresh process): start it and play once
            // the saved queue is restored.
            pendingPlay = true
            appCtx?.let { ensureService(it) }
            return
        }
        if (exo.isPlaying) {
            exo.pause()
            persist()
            service?.updateNotification()
            notifyChanged()
            return
        }
        val t = current
        val needsRecovery = exo.playbackState == Player.STATE_IDLE ||
            exo.playbackState == Player.STATE_ENDED || errorMessage != null
        if (t != null && needsRecovery) {
            recoverAndPlay(t)
        } else {
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
            exo.play()
        }
        persist()
        service?.updateNotification()
        notifyChanged()
    }

    private fun recoverAndPlay(t: Track) {
        val exo = player ?: return
        if (recoveringKey == t.key) return
        recoveringKey = t.key
        errorMessage = null
        val at = index
        val pos = exo.currentPosition.coerceAtLeast(0)
        Logg.log("Recovering track before play: ${t.title}")
        Td.refreshTrack(t) { fresh ->
            recoveringKey = null
            val playerNow = player ?: return@refreshTrack
            if (fresh == null) {
                markUnavailable(t)
                skipUnavailable(t)
                return@refreshTrack
            }
            if (Store.unavailableKeys.remove(fresh.key)) Store.save()
            if (fresh.fileId != t.fileId) replaceQueueTrack(at, fresh)
            playerNow.seekTo(at, pos)
            playerNow.prepare()
            playerNow.play()
            service?.updateNotification()
            notifyChanged()
        }
    }

    /** Current track is gone: human notice + jump to the next track. */
    private fun skipUnavailable(t: Track) {
        noticeMessage = Td.str(R.string.err_track_unavailable_next, t.title)
        val exo = player
        val nextIndex = exo?.nextMediaItemIndex ?: C.INDEX_UNSET
        if (exo != null && nextIndex != C.INDEX_UNSET && queue.getOrNull(nextIndex) != null) {
            index = nextIndex
            exo.seekTo(nextIndex, 0)
            queue.getOrNull(nextIndex)?.let { recoverAndPlay(it) }
        } else {
            errorMessage = Td.str(R.string.err_track_unavailable, t.title)
        }
        service?.updateNotification()
        notifyChanged()
    }

    /** Heart from the notification / lock screen / media controls. */
    fun toggleFavoriteCurrent() {
        val t = current ?: return
        val nowFav = Store.toggleFavorite(t)
        if (nowFav && Store.cacheMode != "none") Td.download(t.fileId, 0, priority = 16)
        Logg.log("Favorite via media controls: ${t.title} -> $nowFav")
        service?.updateNotification()
        notifyChanged()
    }

    /** Called by the service when playback really starts: local history. */
    internal fun onPlayingChanged(playing: Boolean) {
        AudioLevel.publishPlaying(playing)
        if (!playing) return
        val t = current ?: return
        val stamp = t.key + "@" + index
        if (recordedKey == stamp) return
        recordedKey = stamp
        Store.recordPlay(t)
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

    internal fun onTransition(newIndex: Int, reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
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
        if (sleepAtTrackEnd && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
            previous != null && previous.key != current?.key
        ) {
            sleepAtTrackEnd = false
            player?.pause()
            Logg.log("Sleep timer (end of track) fired: paused")
        }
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
        Logg.log("Playback error: ${e.errorCodeName} ${e.message}")
        val t = current
        if (t != null && recoveringKey != t.key && errorRecoveredKeys.add(t.key)) {
            // One recovery attempt with a fresh file id before giving up.
            recoverAndPlay(t)
            return
        }
        if (t != null) {
            markUnavailable(t)
            skipUnavailable(t)
            return
        }
        errorMessage = e.message ?: e.errorCodeName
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
        const val ACTION_FAVORITE = "ua.tgwave.app.FAVORITE"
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
            override fun onSeekTo(pos: Long) {
                Playback.seekTo(pos)
                updateSessionState()
            }
            override fun onSetRating(rating: android.media.Rating) {
                val t = Playback.current ?: return
                val wantFav = rating.hasHeart()
                if (wantFav != Store.isFavorite(t)) Playback.toggleFavoriteCurrent()
            }
            override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                if (action == ACTION_FAVORITE) Playback.toggleFavoriteCurrent()
            }
            override fun onStop() { if (Playback.isPlaying) Playback.toggle() }
        })
        session.setMediaButtonReceiver(
            PendingIntent.getService(
                this, 0,
                Intent(this, PlayerService::class.java).setAction(Intent.ACTION_MEDIA_BUTTON),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        session.setRatingType(android.media.Rating.RATING_HEART)
        session.isActive = true
        // Keep position/duration fresh for the system media controls
        // (progress bar + seek) and the sleep countdown, without waking
        // the phone when nothing is playing.
        val ticker = object : Runnable {
            override fun run() {
                if (Playback.isPlaying || Playback.sleepActive) updateNotification()
                android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(this, 10_000)
            }
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(ticker, 10_000)

        exo.addListener(object : Player.Listener {
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                Playback.onTransition(exo.currentMediaItemIndex, reason)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                Playback.onPlayingChanged(isPlaying)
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
            ACTION_FAVORITE -> Playback.toggleFavoriteCurrent()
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

    private var coverCacheKey: String = ""
    private var coverCacheBmp: Bitmap? = null

    /**
     * Notification / lock-screen art: the real album cover when Telegram
     * has one (loaded async, notification refreshes when it arrives),
     * otherwise a themed wave placeholder in the spirit of the in-app
     * generated covers — no more plain "sun" disc.
     */
    private fun coverBitmap(): Bitmap {
        val t = Playback.current
        val key = (t?.key ?: "none") + ":" + Th.accent
        coverCacheBmp?.let { if (key == coverCacheKey) return it }
        val size = 512
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val real = t?.let {
            Covers.cached(it.thumbFileId, 768) ?: Covers.decodeMini(it.miniThumb)
        }
        if (t != null && t.thumbFileId != 0 && real == null) {
            Covers.load(t.thumbFileId, 768) {
                coverCacheKey = ""
                updateNotification()
            }
        }
        if (real != null) {
            val scale = maxOf(size.toFloat() / real.width, size.toFloat() / real.height)
            val dw = real.width * scale
            val dh = real.height * scale
            canvas.drawBitmap(
                real, null,
                android.graphics.RectF(
                    (size - dw) / 2, (size - dh) / 2, (size + dw) / 2, (size + dh) / 2
                ),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
        } else {
            val bg = Paint().apply {
                shader = android.graphics.LinearGradient(
                    0f, 0f, size.toFloat(), size.toFloat(),
                    Th.bgElevated, Th.surfaceVariant, android.graphics.Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)
            val glow = Paint().apply {
                shader = android.graphics.RadialGradient(
                    size * 0.78f, size * 0.2f, size * 0.55f,
                    android.graphics.Color.argb(
                        120, android.graphics.Color.red(Th.accent),
                        android.graphics.Color.green(Th.accent),
                        android.graphics.Color.blue(Th.accent)
                    ),
                    android.graphics.Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), glow)
            val moon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Th.waveform }
            canvas.drawCircle(size * 0.78f, size * 0.2f, size * 0.045f, moon)
            // Deterministic wave bars, seeded by the track like in-app art.
            var state = (t?.title?.plus(t.performer) ?: "TGWave").hashCode()
            fun rnd(): Float {
                state = state * 1103515245 + 12345
                return ((state ushr 16) and 0x7FFF) / 32767f
            }
            val bars = 28
            val margin = size * 0.10f
            val slot = (size - margin * 2) / bars
            val barW = slot * 0.52f
            val midY = size * 0.58f
            val maxBar = size * 0.36f
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.LinearGradient(
                    0f, midY - maxBar / 2, 0f, midY + maxBar / 2,
                    Th.waveform, Th.accent, android.graphics.Shader.TileMode.CLAMP
                )
            }
            for (i in 0 until bars) {
                val env = kotlin.math.sin(i.toFloat() / bars * 3.14159f).toFloat()
                val hgt = maxBar * (0.18f + 0.82f * env) * (0.35f + 0.65f * rnd())
                val x = margin + i * slot + (slot - barW) / 2
                canvas.drawRoundRect(
                    android.graphics.RectF(x, midY - hgt / 2, x + barW, midY + hgt / 2),
                    barW / 2, barW / 2, barPaint
                )
            }
        }
        coverCacheKey = key
        coverCacheBmp = bmp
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
                    t != null -> listOf(
                        t.performer, t.sourceTitle,
                        if (Playback.sleepEndsAtMs > 0) getString(
                            R.string.sleep_remaining, formatMs(Playback.sleepRemainingMs)
                        ) else if (Playback.sleepAtTrackEnd) {
                            getString(R.string.sleep_timer) + ": " +
                                getString(R.string.sleep_end_track)
                        } else ""
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    else -> getString(R.string.tagline)
                }
            )
            .setSubText(
                if (t != null && t.durationSec > 0) {
                    formatMs(exo.currentPosition) + " / " + formatDuration(t.durationSec)
                } else null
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
            .addAction(
                if (t != null && Store.isFavorite(t)) R.drawable.ic_heart_filled
                else R.drawable.ic_heart,
                getString(R.string.favorites),
                actionIntent(ACTION_FAVORITE, 4)
            )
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
                .setState(state, exo.currentPosition, if (Playback.isPlaying) Store.playbackSpeed else 0f)
                .addCustomAction(
                    PlaybackState.CustomAction.Builder(
                        ACTION_FAVORITE, getString(R.string.favorites),
                        if (t != null && Store.isFavorite(t)) R.drawable.ic_heart_filled
                        else R.drawable.ic_heart
                    ).build()
                )
                .build()
        )
        if (t != null) {
            session.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, t.performer)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, t.sourceTitle)
                    .putLong(
                        MediaMetadata.METADATA_KEY_DURATION,
                        if (exo.duration > 0) exo.duration else t.durationSec * 1000L
                    )
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, t.title)
                    .putString(
                        MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
                        listOf(t.performer, t.sourceTitle)
                            .filter { it.isNotBlank() }.joinToString(" · ")
                    )
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION, t.sourceTitle)
                    .putRating(
                        MediaMetadata.METADATA_KEY_RATING,
                        android.media.Rating.newHeartRating(Store.isFavorite(t))
                    )
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverBitmap())
                    .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, coverBitmap())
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
