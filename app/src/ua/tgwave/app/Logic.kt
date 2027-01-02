package ua.tgwave.app

/**
 * Pure, Android-free logic for TGWave v0.6: paging merge, backup merge,
 * listening statistics ranking, source scan diff, new-track badges and the
 * sleep-timer fade. Kept dependency-free so it can be host-tested in the
 * sandbox on synthetic data (including a 3500-track room) without a phone
 * or a live Telegram account.
 */
object Logic {

    /**
     * Indices of [incoming] keys that are not already in [existing] and not
     * repeated inside [incoming] itself. Used for track paging (messageId
     * keys), backup import merge (uniqueId keys) and history merge, so no
     * path can create duplicates.
     */
    fun newKeyIndices(existing: Set<String>, incoming: List<String>): List<Int> {
        val seen = HashSet(existing)
        val out = ArrayList<Int>()
        for (i in incoming.indices) {
            val k = incoming[i]
            if (k.isEmpty()) continue
            if (seen.add(k)) out.add(i)
        }
        return out
    }

    /** One listening-statistics row, aggregated from play events. */
    data class PlayStat(val key: String, val count: Int, val lastAt: Long)

    /** Aggregate raw play events (key + timestamp) into per-track stats. */
    fun aggregatePlays(events: List<Pair<String, Long>>): List<PlayStat> {
        val counts = HashMap<String, Int>()
        val last = HashMap<String, Long>()
        for ((key, at) in events) {
            if (key.isEmpty()) continue
            counts[key] = (counts[key] ?: 0) + 1
            if (at > (last[key] ?: 0L)) last[key] = at
        }
        return counts.map { (key, count) -> PlayStat(key, count, last[key] ?: 0L) }
    }

    /** Most played first; ties broken by most recent. */
    fun rankMostPlayed(stats: List<PlayStat>, limit: Int): List<PlayStat> =
        stats.sortedWith(
            compareByDescending<PlayStat> { it.count }.thenByDescending { it.lastAt }
        ).take(limit.coerceAtLeast(0))

    /** Recently played first, one row per track. */
    fun rankRecent(stats: List<PlayStat>, limit: Int): List<PlayStat> =
        stats.sortedByDescending { it.lastAt }.take(limit.coerceAtLeast(0))

    /** Result of comparing a cached/known track set with a fresh scan. */
    data class ScanDiff(val available: Int, val unavailableKeys: List<String>, val newKeys: List<String>)

    /**
     * [known] = keys we had (cache/playlist), [found] = keys the scan just
     * saw on the server. Known-but-not-found = unavailable (deleted or no
     * longer audio); found-but-not-known = new.
     */
    fun scanDiff(known: Set<String>, found: Set<String>): ScanDiff {
        val unavailable = known.filter { it !in found }.sorted()
        val fresh = found.filter { it !in known }.sorted()
        return ScanDiff(known.size - unavailable.size, unavailable, fresh)
    }

    /**
     * New tracks in a pinned source since it was last opened. Without a
     * baseline mark there is no badge (first open sets the baseline), and
     * deletions never produce a negative badge.
     */
    fun badgeNew(totalNow: Int, totalAtOpen: Int, hasBaseline: Boolean): Int =
        if (!hasBaseline || totalNow < 0 || totalAtOpen < 0) 0
        else maxOf(0, totalNow - totalAtOpen)

    /** Sleep-timer fade: full volume until [fadeMs] remains, then linear to 0. */
    fun sleepFadeVolume(remainingMs: Long, fadeMs: Long = 10_000L): Float = when {
        remainingMs <= 0L -> 0f
        fadeMs <= 0L -> 1f
        remainingMs >= fadeMs -> 1f
        else -> (remainingMs.toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
    }

    /** Human position label for the track list, e.g. "1 240 / 3 500". */
    fun positionLabel(position: Int, total: Int): String {
        fun grouped(n: Int): String {
            val s = n.coerceAtLeast(0).toString()
            val sb = StringBuilder()
            for (i in s.indices) {
                if (i > 0 && (s.length - i) % 3 == 0) sb.append(' ')
                sb.append(s[i])
            }
            return sb.toString()
        }
        return grouped(position) + " / " + grouped(total)
    }

    /** Clamp a playback speed into the supported 0.5x..2x range. */
    fun clampSpeed(speed: Float): Float =
        if (speed.isNaN() || speed <= 0f) 1f else speed.coerceIn(0.5f, 2f)

    /** Validate one backup track key set; returns how many rows are usable. */
    fun usableBackupRows(keys: List<String>, cap: Int): Int =
        keys.count { it.isNotEmpty() }.coerceAtMost(cap.coerceAtLeast(0))

    // ---------- bot inline buttons (v0.7) ----------

    /**
     * Classify a TDLib InlineKeyboardButtonType by class name into what
     * the UI can do with it. Pure string logic so it is host-testable
     * without TDLib: callback buttons are pressed through TDLib, URL
     * buttons open after confirmation, copy-text copies, disabled stays
     * inert, everything else (webapp/login/buy/game/switch-inline/user)
     * is honestly unsupported in a player.
     */
    fun botButtonKind(typeClassName: String): String = when {
        typeClassName.endsWith("TypeCallback") -> "callback"
        typeClassName.endsWith("TypeUrl") -> "url"
        typeClassName.endsWith("TypeCopyText") -> "copy"
        typeClassName.endsWith("TypeDisabled") -> "disabled"
        else -> "unsupported"
    }

    /** Rows of buttons keep Telegram's row structure; empty rows drop. */
    fun botButtonRows(rows: List<List<String>>): List<List<String>> =
        rows.map { row -> row.filter { it.isNotBlank() } }.filter { it.isNotEmpty() }

    // ---------- audio spectrum (v0.7) ----------

    /**
     * Log-spaced spectrum bands from mono PCM in [-1, 1], computed with a
     * radix-2 FFT and a Hann window. Pure math, host-tested on synthetic
     * tones. Returns [bands] levels in roughly 0..1 (a full-scale sine
     * in a band reads near 1). Silence returns zeros, never NaN.
     */
    fun bandLevels(samples: FloatArray, sampleRate: Int, bands: Int = 24): FloatArray {
        val out = FloatArray(bands.coerceAtLeast(1))
        if (samples.isEmpty() || sampleRate <= 0) return out
        var n = 1
        while (n * 2 <= samples.size && n < 4096) n *= 2
        if (n < 64) return out
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        for (i in 0 until n) {
            val w = 0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * i / (n - 1))
            re[i] = samples[i].toDouble() * w
        }
        // Iterative Cooley-Tukey FFT.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * Math.PI / len
            val wr = kotlin.math.cos(ang)
            val wi = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var cwr = 1.0
                var cwi = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cwr - im[i + k + len / 2] * cwi
                    val vi = re[i + k + len / 2] * cwi + im[i + k + len / 2] * cwr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nwr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr
                    cwr = nwr
                }
                i += len
            }
            len *= 2
        }
        // Bands from ~40 Hz to Nyquist, log spaced; peak magnitude per band.
        val minHz = 40.0
        val maxHz = sampleRate / 2.0
        for (b in out.indices) {
            val f0 = minHz * Math.pow(maxHz / minHz, b.toDouble() / out.size)
            val f1 = minHz * Math.pow(maxHz / minHz, (b + 1).toDouble() / out.size)
            val k0 = maxOf(1, (f0 * n / sampleRate).toInt())
            val k1 = minOf(n / 2 - 1, maxOf(k0, (f1 * n / sampleRate).toInt()))
            var peak = 0.0
            for (k in k0..k1) {
                val mag = kotlin.math.sqrt(re[k] * re[k] + im[k] * im[k])
                if (mag > peak) peak = mag
            }
            // Hann window halves a sine's peak; scale so full scale ~1.
            out[b] = (peak * 4.0 / n).toFloat().coerceIn(0f, 1f)
        }
        return out
    }

    /** Bass / mid / high summary of [bandLevels] output, each 0..1. */
    fun bassMidHigh(bands: FloatArray): Triple<Float, Float, Float> {
        if (bands.isEmpty()) return Triple(0f, 0f, 0f)
        fun avg(from: Int, to: Int): Float {
            val a = from.coerceIn(0, bands.size - 1)
            val b = to.coerceIn(a + 1, bands.size)
            var s = 0f
            var peak = 0f
            for (i in a until b) { s += bands[i]; if (bands[i] > peak) peak = bands[i] }
            // Peak-weighted: a single strong tone must read as energy in
            // its range, not be diluted by neighbouring empty bands.
            return (0.6f * peak + 0.4f * (s / (b - a))).coerceIn(0f, 1f)
        }
        val third = maxOf(1, bands.size / 3)
        return Triple(avg(0, third), avg(third, third * 2), avg(third * 2, bands.size))
    }
}
