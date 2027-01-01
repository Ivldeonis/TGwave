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
}
