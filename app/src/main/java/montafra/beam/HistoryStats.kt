package montafra.beam

import kotlin.math.max
import kotlin.math.min

/**
 * Summaries of a stretch of battery history for the statistics sheet. Everything here expects a
 * list sorted by time, which is what HistoryStore hands out.
 */

/** Longest gap between two samples that the drain figures still bridge. */
private const val DrainMaxGapMs = 6 * 3_600_000L
/** Least time a drain rate is computed over; below it the 1% level steps dominate. */
private const val DrainMinSpanMs = 10 * 60_000L
/** What the last sample of a run stands for: about one screen-on bucket. */
private const val LastSampleWeightMs = 30_000L

/** The samples timed within [fromMs]..[toMs]. */
fun List<HistorySample>.window(fromMs: Long, toMs: Long): List<HistorySample> {
    val start = lowerBound(fromMs)
    var end = lowerBound(toMs)
    while (end < size && this[end].timeMs <= toMs) end++
    return if (start >= end) emptyList() else subList(start, end)
}

private fun List<HistorySample>.lowerBound(t: Long): Int {
    var lo = 0
    var hi = size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].timeMs < t) lo = mid + 1 else hi = mid
    }
    return lo
}

class ValueStats(val min: Float, val mean: Float, val max: Float)

/**
 * Time-weighted min / mean / max of [value] over the samples passing [include]. Samples are
 * uneven (30 s buckets with the screen on, sparse broadcasts with it off), so each one stands for
 * the time until the next, capped at [maxGapMs] so a gap with no data counts for little.
 */
fun List<HistorySample>.valueStats(
    maxGapMs: Long,
    include: (HistorySample) -> Boolean = { true },
    value: (HistorySample) -> Float,
): ValueStats? {
    var lo = Float.POSITIVE_INFINITY
    var hi = Float.NEGATIVE_INFINITY
    var sum = 0.0
    var weight = 0.0
    for (i in indices) {
        val s = this[i]
        if (!include(s)) continue
        val v = value(s)
        if (!v.isFinite()) continue
        lo = min(lo, v)
        hi = max(hi, v)
        val w = if (i + 1 < size) (this[i + 1].timeMs - s.timeMs).coerceIn(1L, maxGapMs)
        else min(LastSampleWeightMs, maxGapMs)
        sum += v.toDouble() * w
        weight += w
    }
    if (weight == 0.0) return null
    return ValueStats(lo, (sum / weight).toFloat(), hi)
}

/**
 * The stretches spent on the cable, for shading charts. A span runs from its first plugged sample
 * to the first unplugged one after it (the unplug happened somewhere in between), and a gap of
 * more than [maxGapMs] between plugged samples ends it at the last one seen.
 */
fun List<HistorySample>.pluggedSpans(maxGapMs: Long): List<LongRange> {
    val spans = ArrayList<LongRange>()
    var start = -1L
    var last = -1L
    for (s in this) {
        if (s.plugged) {
            if (start >= 0 && s.timeMs - last > maxGapMs) {
                spans.add(start..last)
                start = -1L
            }
            if (start < 0) start = s.timeMs
            last = s.timeMs
        } else if (start >= 0) {
            spans.add(start..min(s.timeMs, last + maxGapMs))
            start = -1L
        }
    }
    if (start >= 0) spans.add(start..last)
    return spans
}

class DrainStats(
    /** Percentage points per hour, screen on / off / both; null without enough time unplugged. */
    val onPctPerHour: Double?,
    val offPctPerHour: Double?,
    val overallPctPerHour: Double?,
    /** Time unplugged with the screen on / off that the rates cover. */
    val onMs: Long,
    val offMs: Long,
    /** Mean power over those same stretches. */
    val onWatts: Double?,
    val offWatts: Double?,
    /** Percentage points gained on the cable. */
    val chargedPct: Double,
)

/**
 * How fast the level fell while unplugged, split by screen state. Works on consecutive sample
 * pairs: a pair counts only if both ends are unplugged and not too far apart, and as screen-on
 * only if both ends are (a screen-off sample sits at the end of a screen-off stretch, and the
 * first bucket after waking at the end of one too).
 */
fun List<HistorySample>.drainStats(): DrainStats {
    var onDrop = 0.0
    var offDrop = 0.0
    var onMs = 0L
    var offMs = 0L
    var onW = 0.0
    var onWms = 0L
    var offW = 0.0
    var offWms = 0L
    var charged = 0.0
    for (i in 1 until size) {
        val a = this[i - 1]
        val b = this[i]
        val dt = b.timeMs - a.timeMs
        if (dt <= 0 || dt > DrainMaxGapMs || !a.level.isFinite() || !b.level.isFinite()) continue
        val drop = (a.level - b.level).toDouble()
        if (a.plugged || b.plugged) {
            if (drop < 0) charged -= drop
            continue
        }
        val on = a.screenOn && b.screenOn
        if (on) {
            onDrop += drop
            onMs += dt
        } else {
            offDrop += drop
            offMs += dt
        }
        // A bucket's watts describe the stretch before it, so the pair takes b's.
        if (b.watts.isFinite()) {
            if (on) {
                onW += b.watts.toDouble() * dt
                onWms += dt
            } else {
                offW += b.watts.toDouble() * dt
                offWms += dt
            }
        }
    }
    fun rate(drop: Double, ms: Long) = if (ms >= DrainMinSpanMs) drop / (ms / 3_600_000.0) else null
    return DrainStats(
        onPctPerHour = rate(onDrop, onMs),
        offPctPerHour = rate(offDrop, offMs),
        overallPctPerHour = rate(onDrop + offDrop, onMs + offMs),
        onMs = onMs,
        offMs = offMs,
        onWatts = if (onWms > 0) onW / onWms else null,
        offWatts = if (offWms > 0) offW / offWms else null,
        chargedPct = charged,
    )
}
