package ua.tgwave.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** Vector icons drawn in one style (24dp grid), no text glyphs. */
enum class Icon {
    PLAY, PAUSE, NEXT, PREV, SHUFFLE, REPEAT, REPEAT_ONE, HEART, HEART_FILLED,
    PLUS, PIN, PIN_FILLED, QUEUE, CHEVRON_DOWN, CHEVRON_RIGHT, SEARCH,
    LAYERS, LIST, CACHE, DOWNLOAD, WAVE, PALETTE, GLOBE, TRASH, CHECK, SETTINGS,
    MOON, EXPAND, SEND, CHEVRON_UP, CHART
}

fun drawIcon(canvas: Canvas, icon: Icon, cx: Float, cy: Float, size: Float, color: Int) {
    val s = size / 24f
    canvas.save()
    canvas.translate(cx - 12f * s, cy - 12f * s)
    canvas.scale(s, s)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }
    fun path(block: Path.() -> Unit): Path = Path().apply(block)
    fun tri(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        canvas.drawPath(path { moveTo(x1, y1); lineTo(x2, y2); lineTo(x3, y3); close() }, fill)
    }
    fun heart(filled: Boolean) {
        val p = path {
            moveTo(12f, 20.2f)
            cubicTo(5f, 15.5f, 3f, 11.8f, 3f, 8.6f)
            cubicTo(3f, 5.9f, 5f, 4f, 7.6f, 4f)
            cubicTo(9.4f, 4f, 11f, 5f, 12f, 6.4f)
            cubicTo(13f, 5f, 14.6f, 4f, 16.4f, 4f)
            cubicTo(19f, 4f, 21f, 5.9f, 21f, 8.6f)
            cubicTo(21f, 11.8f, 19f, 15.5f, 12f, 20.2f)
            close()
        }
        canvas.drawPath(p, if (filled) fill else stroke)
    }
    fun pin(filled: Boolean) {
        val head = path {
            moveTo(9f, 3f); lineTo(15f, 3f); lineTo(15f, 8f)
            lineTo(18f, 12f); lineTo(6f, 12f); lineTo(9f, 8f); close()
        }
        canvas.drawPath(head, if (filled) fill else stroke)
        canvas.drawLine(12f, 12f, 12f, 21f, stroke)
    }
    when (icon) {
        Icon.PLAY -> tri(8f, 5f, 19f, 12f, 8f, 19f)
        Icon.PAUSE -> {
            canvas.drawRoundRect(RectF(6.5f, 5f, 10f, 19f), 1f, 1f, fill)
            canvas.drawRoundRect(RectF(14f, 5f, 17.5f, 19f), 1f, 1f, fill)
        }
        Icon.NEXT -> { tri(5f, 6f, 14.5f, 12f, 5f, 18f); canvas.drawRoundRect(RectF(16f, 6f, 19f, 18f), 1f, 1f, fill) }
        Icon.PREV -> { tri(19f, 6f, 9.5f, 12f, 19f, 18f); canvas.drawRoundRect(RectF(5f, 6f, 8f, 18f), 1f, 1f, fill) }
        Icon.PLUS -> {
            canvas.drawLine(12f, 5f, 12f, 19f, stroke)
            canvas.drawLine(5f, 12f, 19f, 12f, stroke)
        }
        Icon.CHEVRON_DOWN -> canvas.drawPath(path { moveTo(5f, 9f); lineTo(12f, 16f); lineTo(19f, 9f) }, stroke)
        Icon.CHEVRON_RIGHT -> canvas.drawPath(path { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }, stroke)
        Icon.HEART -> heart(false)
        Icon.HEART_FILLED -> heart(true)
        Icon.PIN -> pin(false)
        Icon.PIN_FILLED -> pin(true)
        Icon.SHUFFLE -> {
            canvas.drawPath(path {
                moveTo(4f, 6f); lineTo(8f, 6f)
                cubicTo(14f, 6f, 14f, 18f, 19.5f, 18f)
            }, stroke)
            canvas.drawPath(path {
                moveTo(4f, 18f); lineTo(8f, 18f)
                cubicTo(10.5f, 18f, 12f, 16.8f, 13.6f, 15f)
            }, stroke)
            canvas.drawPath(path {
                moveTo(13.6f, 9f)
                cubicTo(15.2f, 7.2f, 16.8f, 6f, 19.5f, 6f)
            }, stroke)
            canvas.drawPath(path { moveTo(16.5f, 3f); lineTo(19.8f, 6f); lineTo(16.5f, 9f) }, stroke)
            canvas.drawPath(path { moveTo(16.5f, 15f); lineTo(19.8f, 18f); lineTo(16.5f, 21f) }, stroke)
        }
        Icon.REPEAT, Icon.REPEAT_ONE -> {
            canvas.drawArc(RectF(5f, 5f, 19f, 19f), -35f, 285f, false, stroke)
            canvas.drawPath(path { moveTo(15.2f, 2.8f); lineTo(18.6f, 5.6f); lineTo(14.8f, 7.4f) }, stroke)
            if (icon == Icon.REPEAT_ONE) {
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    textSize = 9f
                    typeface = Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("1", 12f, 15.2f, tp)
            }
        }
        Icon.QUEUE -> {
            canvas.drawLine(4f, 6f, 15f, 6f, stroke)
            canvas.drawLine(4f, 11f, 15f, 11f, stroke)
            canvas.drawLine(4f, 16f, 10f, 16f, stroke)
            tri(14f, 14.5f, 20.5f, 18f, 14f, 21.5f)
        }
        Icon.SEARCH -> {
            canvas.drawCircle(10.5f, 10.5f, 6f, stroke)
            canvas.drawLine(15f, 15f, 20f, 20f, stroke)
        }
        Icon.LAYERS -> {
            canvas.drawPath(path { moveTo(12f, 4f); lineTo(20f, 8.5f); lineTo(12f, 13f); lineTo(4f, 8.5f); close() }, stroke)
            canvas.drawPath(path { moveTo(4f, 13f); lineTo(12f, 17.5f); lineTo(20f, 13f) }, stroke)
            canvas.drawPath(path { moveTo(4f, 17.5f); lineTo(12f, 22f); lineTo(20f, 17.5f) }, stroke)
        }
        Icon.LIST -> {
            for (y in floatArrayOf(6f, 12f, 18f)) {
                canvas.drawCircle(5f, y, 1.4f, fill)
                canvas.drawLine(9f, y, 20f, y, stroke)
            }
        }
        Icon.CACHE -> {
            canvas.drawOval(RectF(5f, 4f, 19f, 9f), stroke)
            canvas.drawPath(path { moveTo(5f, 6.5f); lineTo(5f, 17.5f); cubicTo(5f, 20f, 19f, 20f, 19f, 17.5f); lineTo(19f, 6.5f) }, stroke)
            canvas.drawPath(path { moveTo(5f, 12f); cubicTo(5f, 14.5f, 19f, 14.5f, 19f, 12f) }, stroke)
        }
        Icon.DOWNLOAD -> {
            canvas.drawLine(12f, 4f, 12f, 15f, stroke)
            canvas.drawPath(path { moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f) }, stroke)
            canvas.drawPath(path { moveTo(5f, 19f); lineTo(19f, 19f) }, stroke)
        }
        Icon.PALETTE -> {
            canvas.drawCircle(12f, 12f, 8.5f, stroke)
            canvas.drawCircle(8.5f, 9.5f, 1.5f, fill)
            canvas.drawCircle(12f, 7.5f, 1.5f, fill)
            canvas.drawCircle(15.5f, 9.5f, 1.5f, fill)
            canvas.drawPath(path {
                moveTo(12f, 20.5f)
                cubicTo(9f, 20.5f, 8f, 18.5f, 9.5f, 16.5f)
                cubicTo(10.8f, 14.8f, 13f, 15.2f, 14.5f, 14f)
            }, stroke)
        }
        Icon.GLOBE -> {
            canvas.drawCircle(12f, 12f, 8.5f, stroke)
            canvas.drawLine(3.5f, 12f, 20.5f, 12f, stroke)
            canvas.drawOval(RectF(8f, 3.5f, 16f, 20.5f), stroke)
        }
        Icon.TRASH -> {
            canvas.drawLine(4f, 6.5f, 20f, 6.5f, stroke)
            canvas.drawPath(path {
                moveTo(6f, 6.5f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 6.5f)
            }, stroke)
            canvas.drawPath(path {
                moveTo(9.5f, 6.5f); lineTo(9.5f, 4f); lineTo(14.5f, 4f); lineTo(14.5f, 6.5f)
            }, stroke)
            canvas.drawLine(10f, 10f, 10.4f, 16.5f, stroke)
            canvas.drawLine(14f, 10f, 13.6f, 16.5f, stroke)
        }
        Icon.CHECK -> canvas.drawPath(path {
            moveTo(4.5f, 12.5f); lineTo(9.5f, 17.5f); lineTo(19.5f, 6.5f)
        }, stroke)
        Icon.SETTINGS -> {
            // Sliders: three tracks with knobs.
            canvas.drawLine(4f, 7f, 20f, 7f, stroke)
            canvas.drawLine(4f, 12f, 20f, 12f, stroke)
            canvas.drawLine(4f, 17f, 20f, 17f, stroke)
            canvas.drawCircle(9f, 7f, 2.4f, fill)
            canvas.drawCircle(15f, 12f, 2.4f, fill)
            canvas.drawCircle(7f, 17f, 2.4f, fill)
        }
        Icon.MOON -> canvas.drawPath(path {
            moveTo(20f, 14.5f)
            cubicTo(16.5f, 17.5f, 10f, 18f, 6.8f, 14.8f)
            cubicTo(3.8f, 11.8f, 4.2f, 6.2f, 7.5f, 3.5f)
            cubicTo(5f, 7f, 5.6f, 11.4f, 8.6f, 14.2f)
            cubicTo(11.8f, 17.2f, 16.8f, 17.4f, 20f, 14.5f)
            close()
        }, stroke)
        Icon.EXPAND -> {
            canvas.drawPath(path { moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f) }, stroke)
            canvas.drawPath(path { moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f) }, stroke)
            canvas.drawPath(path { moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f) }, stroke)
            canvas.drawPath(path { moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f) }, stroke)
        }
        Icon.SEND -> {
            canvas.drawPath(path {
                moveTo(21f, 3f); lineTo(10.5f, 13.5f)
                moveTo(21f, 3f); lineTo(14.5f, 21f); lineTo(10.5f, 13.5f); lineTo(3f, 9.5f); close()
            }, stroke)
        }
        Icon.CHEVRON_UP -> canvas.drawPath(path { moveTo(5f, 15f); lineTo(12f, 8f); lineTo(19f, 15f) }, stroke)
        Icon.CHART -> {
            canvas.drawLine(5f, 20f, 5f, 13f, stroke)
            canvas.drawLine(10f, 20f, 10f, 8f, stroke)
            canvas.drawLine(15f, 20f, 15f, 11f, stroke)
            canvas.drawLine(20f, 20f, 20f, 5f, stroke)
        }
        Icon.WAVE -> {
            val hs = floatArrayOf(5f, 9f, 13f, 17f, 11f, 15f, 7f)
            hs.forEachIndexed { i, h ->
                val x = 4.5f + i * 2.6f
                canvas.drawLine(x, 12f - h / 2, x, 12f + h / 2, stroke)
            }
        }
    }
    canvas.restore()
}

/** 48dp touch target icon button with pressed halo. */
class IconBtn(
    ctx: Context,
    var icon: Icon,
    var iconColor: Int,
    desc: String,
    private val iconSizeDp: Int = 24,
    private val onClick: () -> Unit
) : View(ctx) {
    init {
        contentDescription = desc
        isClickable = true
        isFocusable = true
        minimumWidth = dp(ctx, 48)
        minimumHeight = dp(ctx, 48)
        setOnClickListener { onClick() }
    }

    override fun onMeasure(w: Int, h: Int) {
        val size = dp(context, 48)
        setMeasuredDimension(
            resolveSize(size, w), resolveSize(size, h)
        )
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (isPressed || isFocused) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(46, Color.red(Th.accent), Color.green(Th.accent), Color.blue(Th.accent))
            }
            val r = minOf(width, height) / 2f - dp(context, 2)
            canvas.drawCircle(width / 2f, height / 2f, r, p)
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(context, 2).toFloat()
                color = Th.accent
            }
            canvas.drawCircle(width / 2f, height / 2f, r - dp(context, 1), ring)
        }
        drawIcon(
            canvas, icon, width / 2f, height / 2f,
            dp(context, iconSizeDp).toFloat(), iconColor
        )
    }
}

fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

/**
 * Lazy album-cover loading: minithumbnail instantly, real thumbnail from
 * TDLib, cached in a byte-bounded LRU (16 MB). List rows decode small
 * (256 px), the player cover decodes bigger (768 px) — a 3500-track room
 * never holds 3500 bitmaps, only the visible rows ask for covers, and
 * duplicate requests for one file share a single download/poll.
 */
object Covers {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val cache = LinkedHashMap<Long, Bitmap>(64, 0.75f, true)
    private var cacheBytes = 0
    private val waiting = HashMap<Long, MutableList<(Bitmap) -> Unit>>()
    private val main = Handler(Looper.getMainLooper())

    private fun key(fileId: Int, maxDim: Int): Long =
        fileId.toLong() * 4096 + (if (maxDim > 384) 1 else 0)

    fun cached(fileId: Int, maxDim: Int = 256): Bitmap? =
        if (fileId == 0) null else synchronized(cache) { cache[key(fileId, maxDim)] }

    fun load(fileId: Int, maxDim: Int = 256, cb: (Bitmap) -> Unit) {
        if (fileId == 0) return
        cached(fileId, maxDim)?.let { cb(it); return }
        val k = key(fileId, maxDim)
        synchronized(waiting) {
            val list = waiting[k]
            if (list != null) {
                list.add(cb)
                return
            }
            waiting[k] = mutableListOf(cb)
        }
        if (Td.fileState(fileId) == null) Td.refreshFile(fileId) {}
        Td.download(fileId, 0, priority = 8)
        var tries = 0
        val poll = object : Runnable {
            override fun run() {
                val local = Td.fileState(fileId)?.local
                val path = local?.path
                if (!path.isNullOrEmpty() && File(path).exists() &&
                    (local.isDownloadingCompleted || File(path).length() > 0)
                ) {
                    Thread {
                        val bmp = decodeSampled(path, maxDim)
                        val callbacks = synchronized(waiting) { waiting.remove(k) } ?: emptyList()
                        if (bmp != null) {
                            synchronized(cache) {
                                cache[k]?.let { cacheBytes -= it.byteCount }
                                cache[k] = bmp
                                cacheBytes += bmp.byteCount
                                val it = cache.entries.iterator()
                                while (cacheBytes > MAX_BYTES && it.hasNext()) {
                                    val e = it.next()
                                    if (e.key == k) continue
                                    cacheBytes -= e.value.byteCount
                                    it.remove()
                                }
                            }
                            main.post { callbacks.forEach { c -> c(bmp) } }
                        }
                    }.start()
                    return
                }
                if (++tries < 60) main.postDelayed(this, 350)
                else synchronized(waiting) { waiting.remove(k) }
            }
        }
        main.postDelayed(poll, 150)
    }

    private fun decodeSampled(path: String, maxDim: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
            sample *= 2
        }
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (_: Throwable) {
        null
    }

    fun decodeMini(base64: String): Bitmap? {
        if (base64.isEmpty()) return null
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
    }
}

/** Cover/avatar palettes derived from the active theme so skins recolor art too. */
private fun coverPalettes(): Array<IntArray> = arrayOf(
    intArrayOf(Th.bgElevated, Th.surfaceVariant, Th.accent),
    intArrayOf(Th.surface, Th.accentSoft, Th.waveform),
    intArrayOf(Th.bg, Th.surfaceVariant, Th.waveform),
    intArrayOf(Th.accentSoft, Th.surface, Th.accent),
    intArrayOf(Th.bgElevated, Th.outline, Th.waveform)
)

private fun withAlpha(color: Int, alpha: Int): Int =
    Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

/**
 * Album cover: real thumbnail when Telegram has one, otherwise a generated
 * wave artwork, deterministic per track so different tracks look different.
 */
class CoverView(
    ctx: Context,
    seed: String,
    thumbFileId: Int = 0,
    miniThumb: String = "",
    private val cornerDp: Int = 24,
    private val big: Boolean = false
) : View(ctx) {
    private var seed: String = seed
    private var thumbFileId: Int = thumbFileId
    private var bitmap: Bitmap? = null
    private var alive = true
    private var generation = 0

    init {
        bind(seed, thumbFileId, miniThumb)
    }

    /** Rebind to another track (recycled list row). Stale loads are dropped. */
    fun bind(newSeed: String, newThumbFileId: Int, newMiniThumb: String) {
        seed = newSeed
        thumbFileId = newThumbFileId
        val gen = ++generation
        val maxDim = if (big) 768 else 256
        bitmap = Covers.cached(newThumbFileId, maxDim) ?: Covers.decodeMini(newMiniThumb)
        if (newThumbFileId != 0 && Covers.cached(newThumbFileId, maxDim) == null) {
            Covers.load(newThumbFileId, maxDim) { bmp ->
                if (alive && generation == gen) {
                    bitmap = bmp
                    invalidate()
                }
            }
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        alive = false
        generation++
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        alive = true
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val r = dp(context, cornerDp).toFloat().coerceAtMost(minOf(w, h) / 3f)
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        val bmp = bitmap
        if (bmp != null) {
            val scale = maxOf(w / bmp.width, h / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            canvas.drawBitmap(
                bmp, null,
                RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
            // Soft bottom shade so the card sits in the dark theme.
            val shade = Paint().apply {
                shader = LinearGradient(
                    0f, h * 0.55f, 0f, h,
                    Color.TRANSPARENT, withAlpha(Th.bg, 110), Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w, h, shade)
        } else {
            drawGenerated(canvas, w, h)
        }
        canvas.restore()
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 1).toFloat()
            color = withAlpha(Th.textSecondary, 70)
        }
        canvas.drawRoundRect(RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), r, r, border)
    }

    private fun drawGenerated(canvas: Canvas, w: Float, h: Float) {
        val hash = seed.hashCode()
        val palette = coverPalettes()[abs(hash) % 5]
        val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, w, h, palette[0], palette[1], Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, bg)
        // Warm glow upper right, small moon disc (not a giant sun).
        val glow = Paint().apply {
            shader = RadialGradient(
                w * 0.78f, h * 0.2f, w * 0.55f,
                withAlpha(Th.accent, 120), Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, glow)
        val moon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Th.waveform, 200) }
        canvas.drawCircle(w * 0.78f, h * 0.2f, minOf(w, h) * 0.055f, moon)
        // Thin sine waves behind the bars.
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = maxOf(1.5f, w * 0.004f)
            color = withAlpha(Th.waveform, 70)
        }
        for (layer in 0..1) {
            val p = Path()
            val baseY = h * (0.62f + layer * 0.1f)
            val amp = h * (0.05f + layer * 0.025f)
            val phase = (hash % 628) / 100f + layer * 1.7f
            var x = 0f
            while (x <= w) {
                val y = baseY + sin(x / w * 6.28f * 1.6f + phase).toFloat() * amp
                if (x == 0f) p.moveTo(x, y) else p.lineTo(x, y)
                x += w / 48f
            }
            canvas.drawPath(p, wavePaint)
        }
        // Deterministic equalizer bars, centred like a waveform.
        val bars = 36
        val margin = w * 0.09f
        val slot = (w - margin * 2) / bars
        val barW = slot * 0.52f
        val midY = h * 0.58f
        val maxBar = h * 0.34f
        var state = hash
        fun rnd(): Float {
            state = state * 1103515245 + 12345
            return ((state ushr 16) and 0x7FFF) / 32767f
        }
        val heights = FloatArray(bars) { i ->
            val env = sin(i.toFloat() / bars * 3.14159f).toFloat()
            (0.18f + 0.82f * env) * (0.35f + 0.65f * rnd())
        }
        // Light smoothing so it reads as a wave, not noise.
        for (i in 1 until bars - 1) {
            heights[i] = (heights[i - 1] + heights[i] * 2 + heights[i + 1]) / 4f
        }
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, midY - maxBar / 2, 0f, midY + maxBar / 2,
                Th.waveform, palette[2], Shader.TileMode.CLAMP
            )
        }
        for (i in 0 until bars) {
            val bh = maxBar * heights[i]
            val x = margin + i * slot + (slot - barW) / 2
            barPaint.alpha = (150 + 105 * heights[i]).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(
                RectF(x, midY - bh / 2, x + barW, midY + bh / 2),
                barW / 2, barW / 2, barPaint
            )
        }
    }
}

/** Round source avatar: deterministic gradient + initials. */
class AvatarView(ctx: Context, private val title: String, private val sizeDp: Int = 50) : View(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        val size = dp(context, sizeDp)
        setMeasuredDimension(resolveSize(size, w), resolveSize(size, h))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val palette = coverPalettes()[abs(title.hashCode()) % 5]
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w, h, palette[1], palette[0], Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(w / 2, h / 2, minOf(w, h) / 2f, p)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 1).toFloat()
            color = withAlpha(Th.accent, 90)
        }
        canvas.drawCircle(w / 2, h / 2, minOf(w, h) / 2f - 1f, ring)
        val initials = title.trim().split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { "♪" }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Th.waveform
            textSize = h * 0.34f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val bounds = Rect()
        tp.getTextBounds(initials, 0, initials.length, bounds)
        canvas.drawText(initials, w / 2, h / 2 - bounds.exactCenterY(), tp)
    }
}

/** Small TGWave logo mark: rounded square, ink gradient, amber wave. */
class LogoView(ctx: Context, private val sizeDp: Int = 40) : View(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        val size = dp(context, sizeDp)
        setMeasuredDimension(resolveSize(size, w), resolveSize(size, h))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                Th.surface, Th.accentSoft, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(RectF(0f, 0f, w, h), w * 0.28f, w * 0.28f, p)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 1).toFloat()
            color = withAlpha(Th.accent, 120)
        }
        canvas.drawRoundRect(RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), w * 0.28f, w * 0.28f, border)
        drawIcon(canvas, Icon.WAVE, w / 2, h / 2, w * 0.72f, Th.waveform)
    }
}


/** Decorative thin wave lines (hero / player footer), static. */
class WaveStrip(ctx: Context, private val seed: Int = 7) : View(ctx) {
    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = maxOf(1.5f, h * 0.03f)
        }
        for (layer in 0..2) {
            paint.color = withAlpha(Th.waveform, 110 - layer * 32)
            val p = Path()
            val baseY = h * (0.42f + layer * 0.18f)
            val amp = h * (0.16f + layer * 0.05f)
            val phase = seed * 0.7f + layer * 1.9f
            var x = 0f
            while (x <= w) {
                val y = baseY + sin(x / w * 6.28f * 1.4f + phase).toFloat() * amp
                if (x == 0f) p.moveTo(x, y) else p.lineTo(x, y)
                x += w / 64f
            }
            canvas.drawPath(p, paint)
        }
    }
}

/**
 * Ambient theme background: themed gradient always, optional theme-pack
 * background art (assets/background.webp) center-cropped under a dim/scrim
 * for readability, slow gradient drift / aurora and declarative particles
 * (snow, petals, leaves, rain, bubbles, fireflies, stars, embers, dust)
 * only while [animating] is true (player screen visible, animation setting
 * on, no battery saver). ~30 fps, stops when detached or hidden, so
 * background/mini-player never pay for it. Reduced mode keeps the art and
 * a sparse static particle field; off keeps only art + gradient.
 */
class AnimatedBackgroundView(ctx: Context) : View(ctx) {
    var animating: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value) postInvalidateOnAnimation() else invalidate()
            }
        }
    var playerMode: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }
    var reducedMode: Boolean = false
        set(value) { if (field != value) { field = value; invalidate() } }
    private var startMs = System.currentTimeMillis()
    private var bgBitmap: Bitmap? = null
    private var bgKey: String = ""

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startMs = System.currentTimeMillis()
        if (animating) postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        bgBitmap?.recycle(); bgBitmap = null; bgKey = ""
        super.onDetachedFromWindow()
    }

    /** Decode theme art sampled to roughly screen size; null = gradient. */
    private fun themeBitmap(): Bitmap? {
        val path = Themes.current.backgroundPath
        if (path.isBlank()) {
            if (bgKey.isNotEmpty()) { bgBitmap?.recycle(); bgBitmap = null; bgKey = "" }
            return null
        }
        val file = File(path)
        val key = path + ":" + file.lastModified() + ":" + file.length()
        if (key == bgKey) return bgBitmap
        bgBitmap?.recycle(); bgBitmap = null; bgKey = key
        if (!file.isFile) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val targetW = maxOf(width, 720); val targetH = maxOf(height, 1280)
            while (bounds.outWidth / (sample * 2) >= targetW &&
                bounds.outHeight / (sample * 2) >= targetH) sample *= 2
            bgBitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            })
            bgBitmap
        } catch (e: Throwable) {
            Logg.log("Theme background decode failed: ${e.message}")
            null
        }
    }

    private fun frac(v: Float): Float = v - kotlin.math.floor(v)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val theme = Themes.current
        val base = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                Th.bgElevated, Th.bg, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, base)
        // Theme-pack background art, center-cropped, dimmed for text.
        themeBitmap()?.let { bmp ->
            val scale = maxOf(w / bmp.width, h / bmp.height)
            val dw = bmp.width * scale; val dh = bmp.height * scale
            val left = (w - dw) / 2f; val top = (h - dh) / 2f
            canvas.drawBitmap(
                bmp, null, RectF(left, top, left + dw, top + dh),
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            val dim = (theme.backgroundDim + if (playerMode) 0f else 0.18f)
                .coerceIn(0f, 0.9f)
            val scrimPaint = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h,
                    withAlpha(Th.bg, (dim * 255 * 0.72f).toInt()),
                    withAlpha(Th.bg, (dim * 255).toInt()),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
        }
        val intensity = theme.animIntensity.coerceIn(0f, 1f)
        val live = animating && theme.animated
        val t = if (live) (System.currentTimeMillis() - startMs) / 1000f else 0f
        // Warm accent glow near the top, drifting slowly (aurora = wider sweep).
        val sweep = if (theme.animType == "aurora") 0.30f else 0.14f
        val cx = w * (0.72f + sin(t * 0.11f).toFloat() * sweep)
        val cy = h * (0.10f + sin(t * 0.07f + 1.3f).toFloat() * 0.05f)
        val glowAlpha = (40 + 90 * intensity).toInt()
        val glow = Paint().apply {
            shader = RadialGradient(
                cx, cy, w * 0.85f,
                withAlpha(Th.accent, glowAlpha), Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, glow)
        if (theme.animType == "aurora") {
            val cx2 = w * (0.18f + sin(t * 0.09f + 2.6f).toFloat() * 0.18f)
            val glow2 = Paint().apply {
                shader = RadialGradient(
                    cx2, h * 0.32f, w * 0.7f,
                    withAlpha(Th.waveform, (glowAlpha * 0.55f).toInt()),
                    Color.TRANSPARENT, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w, h, glow2)
        }
        drawParticles(canvas, w, h, t, live, intensity)
        if (live && isShown) postInvalidateDelayed(33)
    }

    private fun drawParticles(
        canvas: Canvas, w: Float, h: Float, t: Float, live: Boolean, intensity: Float
    ) {
        val theme = Themes.current
        val type = theme.particleType
        if (type == "none" || theme.particleCount <= 0) return
        if (!live && !(reducedMode && playerMode)) return
        val total = if (live) theme.particleCount
            else minOf(18, theme.particleCount / 4)
        val speed = theme.particleSpeed.coerceIn(0.1f, 1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val density = resources.displayMetrics.density
        for (i in 0 until total) {
            // Deterministic pseudo-random field: stable across frames.
            val r1 = frac(i * 0.6180339887f)
            val r2 = frac(i * 0.7548776662f + 0.37f)
            val r3 = frac(i * 0.5698402909f + 0.71f)
            val phase = r2
            val sway = sin(t * (0.5f + r3) + i * 1.7f).toFloat()
            when (type) {
                "snow" -> {
                    val fall = frac(phase + t * speed * (0.018f + r3 * 0.035f))
                    val x = w * frac(r1 + sway * 0.012f + t * 0.002f)
                    val radius = density * (1.1f + r3 * 2.6f)
                    paint.color = Color.WHITE
                    paint.alpha = (70 + 150 * intensity * (0.35f + 0.65f * r2)).toInt()
                    canvas.drawCircle(x, h * fall, radius, paint)
                }
                "petals", "leaves" -> {
                    val fall = frac(phase + t * speed * (0.016f + r3 * 0.028f))
                    val x = w * frac(r1 + sway * 0.035f)
                    val y = h * fall
                    val size = density * (4f + r3 * 6f)
                    paint.color = if (type == "petals") Th.waveform else Th.accent
                    paint.alpha = (80 + 130 * intensity).toInt()
                    canvas.save()
                    canvas.translate(x, y)
                    canvas.rotate((t * (24f + r3 * 50f) + i * 37f) % 360f)
                    canvas.drawOval(RectF(-size, -size * 0.45f, size, size * 0.45f), paint)
                    canvas.restore()
                }
                "rain" -> {
                    val fall = frac(phase + t * speed * (0.45f + r3 * 0.45f))
                    val x = w * r1
                    val y = h * fall
                    val len = density * (10f + r3 * 18f)
                    paint.color = Th.waveform
                    paint.alpha = (45 + 105 * intensity * (0.4f + 0.6f * r2)).toInt()
                    paint.strokeWidth = density * (0.8f + r3 * 0.7f)
                    paint.strokeCap = Paint.Cap.ROUND
                    canvas.drawLine(x, y, x - len * 0.18f, y + len, paint)
                    paint.style = Paint.Style.FILL
                }
                "bubbles" -> {
                    val rise = 1f - frac(phase + t * speed * (0.020f + r3 * 0.035f))
                    val x = w * frac(r1 + sway * 0.010f)
                    val radius = density * (2f + r3 * 7f)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = density * 1.1f
                    paint.color = Th.waveform
                    paint.alpha = (55 + 120 * intensity).toInt()
                    canvas.drawCircle(x, h * rise, radius, paint)
                    paint.style = Paint.Style.FILL
                    paint.alpha = (35 + 70 * intensity).toInt()
                    canvas.drawCircle(x - radius * 0.35f, h * rise - radius * 0.35f,
                        radius * 0.22f, paint)
                }
                "fireflies", "embers" -> {
                    val rise = 1f - frac(phase + t * speed * (0.010f + r3 * 0.022f))
                    val x = w * frac(r1 + sway * 0.025f)
                    val y = h * rise
                    val twinkle = 0.35f + 0.65f *
                        abs(sin(t * (0.7f + r3 * 1.4f) + i * 2.3f)).toFloat()
                    val radius = density * (1.4f + r3 * 2.2f)
                    paint.color = Th.accent
                    paint.alpha = (26 * twinkle * intensity).toInt().coerceAtLeast(0)
                    canvas.drawCircle(x, y, radius * 3.2f, paint)
                    paint.color = Th.waveform
                    paint.alpha = ((60 + 170 * intensity) * twinkle).toInt()
                    canvas.drawCircle(x, y, radius, paint)
                }
                "stars" -> {
                    val x = w * r1
                    val y = h * frac(r2 + t * 0.0015f)
                    val twinkle = 0.30f + 0.70f *
                        abs(sin(t * (0.5f + r3) + i * 1.9f)).toFloat()
                    paint.color = Color.WHITE
                    paint.alpha = ((50 + 180 * intensity) * twinkle).toInt()
                    val radius = density * (0.7f + r3 * 1.5f)
                    canvas.drawCircle(x, y, radius, paint)
                    if (r3 > 0.86f) {
                        paint.alpha = (90 * twinkle * intensity).toInt()
                        paint.strokeWidth = density * 0.8f
                        val arm = radius * 4f
                        canvas.drawLine(x - arm, y, x + arm, y, paint)
                        canvas.drawLine(x, y - arm, x, y + arm, paint)
                        paint.style = Paint.Style.FILL
                    }
                }
                else -> { // dust / notes: gentle upward drift (prototype)
                    val yFrac = 1f - frac(phase + t * speed * (0.012f + r3 * 0.020f))
                    val x = w * frac(r1 + sway * 0.012f)
                    paint.color = Th.waveform
                    paint.alpha = (28 + 90 * intensity * (0.4f + 0.6f * yFrac)).toInt()
                    canvas.drawCircle(x, h * yFrac, density * (1f + r3 * 1.8f), paint)
                }
            }
        }
    }
}

/**
 * Reactive waveform on the player, as in the animated-theme prototype:
 * bars dance to the real RMS level of our own playback pipeline
 * ([AudioLevel], tapped inside ExoPlayer — no microphone, no permission),
 * with a travelling phase so it is visibly alive. Paused/reduced/off
 * settles into a soft static wave, never a dead row of sticks.
 * Animates only while attached and visible (~30 fps).
 */
class ReactiveWaveView(ctx: Context) : View(ctx) {
    /** bars | line | ring (off is handled by not showing the view). */
    var mode: String = "bars"
        set(value) { field = value; invalidate() }
    var waveEnabled: Boolean = true
        set(value) {
            field = value
            invalidate()
        }
    private var smoothed = 0f
    private val barLevels = FloatArray(42)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val playing = Playback.isPlaying
        val nowMs = System.currentTimeMillis()
        val fresh = nowMs - AudioLevel.updatedAtMs < 700
        // Real level when the pipeline reports it; gentle synthetic breathing
        // only as fallback before the first buffers arrive.
        val target = when {
            !playing || !waveEnabled -> 0f
            fresh -> (AudioLevel.rms * 2.6f).coerceIn(0.06f, 1f)
            else -> 0.35f + 0.2f * sin(nowMs / 420.0).toFloat()
        }
        smoothed += (target - smoothed) * if (target > smoothed) 0.55f else 0.16f
        val t = nowMs / 1000f
        val bars = barLevels.size
        val t2 = t
        fun levelAt(i: Int): Float {
            val env = sin(i.toFloat() / bars * 3.14159f).toFloat()
            val dance = 0.45f + 0.55f * abs(sin(t2 * 3.1f + i * 0.62f)).toFloat() *
                (0.6f + 0.4f * abs(sin(t2 * 5.3f + i * 1.31f)).toFloat())
            val level = if (playing && waveEnabled) {
                (0.10f + 0.90f * smoothed * env * dance).coerceIn(0.05f, 1f)
            } else {
                0.14f + 0.20f * env
            }
            barLevels[i] += (level - barLevels[i]) * 0.45f
            return barLevels[i]
        }
        val levels = FloatArray(bars) { levelAt(it) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h, Th.waveform, Th.accent, Shader.TileMode.CLAMP
            )
            strokeCap = Paint.Cap.ROUND
            alpha = if (playing && waveEnabled) 240 else 130
        }
        when (mode) {
            "line" -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(context, 3).toFloat()
                val path = Path()
                val margin = w * 0.04f
                for (i in 0 until bars) {
                    val x = margin + (w - margin * 2) * i / (bars - 1)
                    val y = h / 2f - (levels[i] - 0.18f) * h * 0.85f
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, paint)
                // Mirror line underneath, softer.
                paint.alpha = (paint.alpha * 0.35f).toInt()
                val mirror = Path()
                for (i in 0 until bars) {
                    val x = margin + (w - margin * 2) * i / (bars - 1)
                    val y = h / 2f + (levels[i] - 0.18f) * h * 0.85f
                    if (i == 0) mirror.moveTo(x, y) else mirror.lineTo(x, y)
                }
                canvas.drawPath(mirror, paint)
            }
            "ring" -> {
                paint.style = Paint.Style.STROKE
                val cx = w / 2f
                val cy = h / 2f
                val baseR = minOf(w, h) * 0.30f
                paint.strokeWidth = dp(context, 3).toFloat()
                val ringPaint = Paint(paint).apply { alpha = (paint.alpha * 0.4f).toInt() }
                canvas.drawCircle(cx, cy, baseR, ringPaint)
                val spokes = 48
                for (i in 0 until spokes) {
                    val lvl = levels[(i * bars / spokes).coerceIn(0, bars - 1)]
                    val angle = (i.toFloat() / spokes) * 6.28318f - 1.5708f
                    val len = minOf(w, h) * 0.20f * lvl
                    val x1 = cx + kotlin.math.cos(angle) * baseR
                    val y1 = cy + kotlin.math.sin(angle) * baseR
                    val x2 = cx + kotlin.math.cos(angle) * (baseR + len)
                    val y2 = cy + kotlin.math.sin(angle) * (baseR + len)
                    canvas.drawLine(x1, y1, x2, y2, paint)
                }
                val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Th.accent
                    alpha = if (playing && waveEnabled) 220 else 120
                }
                canvas.drawCircle(cx, cy, baseR * (0.16f + 0.30f * smoothed), core)
            }
            else -> { // bars
                val margin = w * 0.04f
                val slot = (w - margin * 2) / bars
                val barW = slot * 0.52f
                val midY = h / 2f
                paint.strokeWidth = barW
                for (i in 0 until bars) {
                    val bh = (h * levels[i]).coerceAtLeast(dp(context, 3).toFloat())
                    val x = margin + i * slot + slot / 2
                    canvas.drawLine(x, midY - bh / 2, x, midY + bh / 2, paint)
                }
            }
        }
        if (waveEnabled && isShown) postInvalidateDelayed(33)
    }
}
