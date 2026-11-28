package montafra.beam.ui.charts

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt
import montafra.beam.HistorySample
import montafra.beam.ui.LocalSilentHaptics

/** One chart's data: [times] ascending, [values] NaN where a sample had no reading. */
@Immutable
class ChartSeries(val times: LongArray, val values: FloatArray) {
    companion object {
        val Empty = ChartSeries(LongArray(0), FloatArray(0))
    }
}

fun List<HistorySample>.series(value: (HistorySample) -> Float): ChartSeries {
    val t = LongArray(size)
    val v = FloatArray(size)
    forEachIndexed { i, s ->
        t[i] = s.timeMs
        v[i] = value(s)
    }
    return ChartSeries(t, v)
}

// M3 emphasized decelerate, as used for the app's other entrances.
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** About one point per this many pixels: finer than that only adds noise to the line. */
private const val PxPerBin = 3

/**
 * A time-series line chart for battery history, drawn by hand on a Canvas: a monotone curve (it
 * never overshoots the data, so a level chart can't dip below a reading), a gradient fill under
 * it, shaded [bands] (the charging stretches), three or so grid lines with labels, and a scrub
 * cursor on horizontal drag or tap.
 *
 * With [negativeColor] set the chart is signed: the zero line is always in range, and the curve
 * and fill take [negativeColor] below it — power and current, which go negative while charging.
 * The line breaks wherever two readings are more than [maxGapMs] apart, so time the recorder
 * missed is not drawn as data; a reading with no neighbour shows as a dot.
 */
@Composable
fun HistoryChart(
    series: ChartSeries,
    startMs: Long,
    endMs: Long,
    maxGapMs: Long,
    unit: String,
    formatValue: (Float) -> String,
    emptyText: String,
    modifier: Modifier = Modifier,
    animationKey: Any? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    negativeColor: Color? = null,
    fixedMin: Float? = null,
    fixedMax: Float? = null,
    bands: List<LongRange> = emptyList(),
    height: Dp = 168.dp,
) {
    val context = LocalContext.current
    val haptic = LocalSilentHaptics.current
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    val pillStyle = MaterialTheme.typography.labelMedium.copy(color = scheme.inverseOnSurface)
    val emptyStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurfaceVariant)
    val gridColor = scheme.outlineVariant.copy(alpha = 0.6f)
    val zeroColor = scheme.outline.copy(alpha = 0.8f)
    val bandColor = scheme.tertiaryContainer.copy(alpha = 0.45f)
    val pillColor = scheme.inverseSurface
    val cursorColor = scheme.onSurfaceVariant.copy(alpha = 0.6f)
    val ringColor = scheme.surfaceContainerHigh

    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val is24 = DateFormat.is24HourFormat(context)
    val multiDay = endMs - startMs > 26 * 3_600_000L
    val longSpan = endMs - startMs > 8 * 86_400_000L
    val formats = remember(locale, is24, longSpan) { ChartTimeFormats(locale, is24, longSpan) }

    var widthPx by remember { mutableIntStateOf(0) }
    val bins = remember(series, startMs, endMs, maxGapMs, widthPx) {
        Bins.of(series, startMs, endMs, maxGapMs, (widthPx / PxPerBin).coerceAtLeast(2))
    }
    val scale = remember(bins, fixedMin, fixedMax, negativeColor != null) {
        AxisScale.of(bins, fixedMin, fixedMax, includeZero = negativeColor != null)
    }

    // Draw-in from the left, replayed when the range changes or data first turns up. A fresh
    // Animatable, at 0, comes from the very composition that brings the new data, so its first
    // frame is already hidden. Snapping a shared one back to 0 from an effect could only happen
    // after that composition, which let one frame of the full new chart flash through first.
    val hasData = bins.count >= 2
    val reveal = remember(animationKey, hasData) { Animatable(0f) }
    LaunchedEffect(reveal) {
        reveal.animateTo(1f, tween(800, easing = EmphasizedDecelerate))
    }

    // Read only at draw time, so dragging the cursor redraws without recomposing.
    var scrubX by remember { mutableStateOf<Float?>(null) }
    // The gesture handlers outlive recompositions (the range end moves with every history
    // write), so they read the latest values through these instead of restarting mid-drag.
    val currentBins by rememberUpdatedState(bins)
    val currentStart by rememberUpdatedState(startMs)
    val currentEnd by rememberUpdatedState(endMs)
    val lastTick = remember { intArrayOf(-1) }
    fun tickAt(x: Float, width: Int) {
        val t = currentStart + ((x / width) * (currentEnd - currentStart)).roundToLong()
        val i = currentBins.nearest(t)
        if (i >= 0 && i != lastTick[0]) {
            lastTick[0] = i
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    fun endScrub() {
        scrubX = null
        lastTick[0] = -1
    }

    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged { widthPx = it.width }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        scrubX = o.x
                        tickAt(o.x, size.width)
                    },
                    onDragEnd = { endScrub() },
                    onDragCancel = { endScrub() },
                ) { change, _ ->
                    change.consume()
                    val x = change.position.x.coerceIn(0f, size.width.toFloat())
                    scrubX = x
                    tickAt(x, size.width)
                }
            }
            .pointerInput(Unit) {
                // A tap pins the cursor where it lands; a second tap clears it.
                detectTapGestures { o ->
                    if (scrubX == null) {
                        scrubX = o.x
                        tickAt(o.x, size.width)
                    } else {
                        endScrub()
                    }
                }
            }
            .drawWithCache {
                val labelH = measurer.measure("0", labelStyle).size.height.toFloat()
                val plotTop = labelH + 4.dp.toPx()
                val plotBottom = size.height - labelH - 6.dp.toPx()
                val plotH = (plotBottom - plotTop).coerceAtLeast(1f)
                val w = size.width
                val span = (endMs - startMs).coerceAtLeast(1L).toFloat()
                fun xOf(t: Long) = (t - startMs) / span * w
                fun yOf(v: Float) = plotTop + (scale.hi - v) / (scale.hi - scale.lo) * plotH

                val geometry = if (bins.count >= 2) ChartGeometry.build(bins, ::xOf, ::yOf,
                    baseY = if (negativeColor != null) yOf(0f) else plotBottom) else null
                val zeroY = if (negativeColor != null) yOf(0f) else plotBottom
                val stroke = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val dotR = 2.5.dp.toPx()
                val posFill = Brush.verticalGradient(
                    listOf(color.copy(alpha = 0.32f), color.copy(alpha = 0.02f)),
                    startY = plotTop, endY = zeroY,
                )
                val negFill = negativeColor?.let {
                    Brush.verticalGradient(
                        listOf(it.copy(alpha = 0.02f), it.copy(alpha = 0.32f)),
                        startY = zeroY, endY = plotBottom,
                    )
                }

                onDrawBehind {
                    if (geometry == null) {
                        val layout = measurer.measure(emptyText, emptyStyle)
                        drawText(
                            layout,
                            topLeft = Offset(
                                (w - layout.size.width) / 2f,
                                (size.height - layout.size.height) / 2f,
                            ),
                        )
                        return@onDrawBehind
                    }

                    // Grid and its labels, then the zero line on top for signed charts.
                    var v = scale.lo
                    while (v <= scale.hi + scale.step * 0.001f) {
                        val y = yOf(v)
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
                        val text = scale.format(v) + unit
                        val layout = measurer.measure(text, labelStyle)
                        drawText(layout, topLeft = Offset(w - layout.size.width, y - layout.size.height - 1.dp.toPx()))
                        v += scale.step
                    }
                    if (negativeColor != null) {
                        drawLine(zeroColor, Offset(0f, zeroY), Offset(w, zeroY), strokeWidth = 1.dp.toPx())
                    }

                    // Time axis: start, middle and end of the range.
                    val fmt: (Long) -> String = { if (multiDay) formats.day(it) else formats.time(it) }
                    val xLabelY = plotBottom + 4.dp.toPx()
                    listOf(0f, 0.5f, 1f).forEach { f ->
                        val layout = measurer.measure(fmt(startMs + (span * f).toLong()), labelStyle)
                        val x = (w * f - layout.size.width * f).coerceIn(0f, max(0f, w - layout.size.width))
                        drawText(layout, topLeft = Offset(x, xLabelY))
                    }

                    clipRect(left = 0f, top = 0f, right = w * reveal.value, bottom = plotBottom) {
                        bands.forEach { band ->
                            val l = xOf(max(band.first, startMs))
                            val r = xOf(min(band.last, endMs))
                            if (r >= 0f && l <= w) {
                                drawRect(bandColor, Offset(l, plotTop), Size(max(r - l, 2.dp.toPx()), plotH))
                            }
                        }
                        clipRect(top = 0f, bottom = zeroY) {
                            geometry.fills.forEach { drawPath(it, posFill) }
                            geometry.lines.forEach { drawPath(it, color, style = stroke) }
                        }
                        if (negativeColor != null && negFill != null) {
                            clipRect(top = zeroY, bottom = plotBottom) {
                                geometry.fills.forEach { drawPath(it, negFill) }
                                geometry.lines.forEach { drawPath(it, negativeColor, style = stroke) }
                            }
                        }
                        geometry.dots.forEach { (x, y) ->
                            val c = if (negativeColor != null && y > zeroY) negativeColor else color
                            drawCircle(c, dotR, Offset(x, y))
                        }
                    }

                    scrubX?.let { sx ->
                        val i = bins.nearest(startMs + (sx / w * span).roundToLong())
                        if (i < 0) return@let
                        val x = xOf(bins.t[i])
                        val y = yOf(bins.v[i])
                        drawLine(cursorColor, Offset(x, plotTop), Offset(x, plotBottom), strokeWidth = 1.dp.toPx())
                        val c = if (negativeColor != null && bins.v[i] < 0f) negativeColor else color
                        drawCircle(ringColor, 7.dp.toPx(), Offset(x, y))
                        drawCircle(c, 5.dp.toPx(), Offset(x, y))
                        val label = formatValue(bins.v[i]) + " · " +
                            (if (multiDay) formats.dayTime(bins.t[i]) else formats.time(bins.t[i]))
                        drawPill(measurer, label, pillStyle, pillColor, x, w)
                    }
                }
            },
    )
}

private fun DrawScope.drawPill(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    color: Color,
    centerX: Float,
    width: Float,
) {
    val layout = measurer.measure(text, style)
    val padH = 8.dp.toPx()
    val padV = 3.dp.toPx()
    val pw = layout.size.width + padH * 2
    val ph = layout.size.height + padV * 2
    val left = (centerX - pw / 2f).coerceIn(0f, max(0f, width - pw))
    drawRoundRect(color, Offset(left, 0f), Size(pw, ph), CornerRadius(ph / 2f))
    drawText(layout, topLeft = Offset(left + padH, padV))
}

/**
 * Locale-aware time labels. Within about a week a weekday tells the days apart ("Wed 26"); past
 * that weekdays repeat, so [longSpan] switches the date part to month and day ("Nov 26").
 */
private class ChartTimeFormats(locale: Locale, is24: Boolean, longSpan: Boolean) {
    private val datePart = if (longSpan) "MMMd" else "EEEd"
    private val timePart = if (is24) "Hm" else "hm"
    private val timeFmt = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, timePart), locale)
    private val dayFmt = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, datePart), locale)
    private val dayTimeFmt = SimpleDateFormat(
        // The pill keeps the weekday alone within a week, as before: "Wed 14:05".
        DateFormat.getBestDateTimePattern(locale, (if (longSpan) "MMMd" else "EEE") + timePart), locale,
    )

    fun time(t: Long): String = timeFmt.format(Date(t))
    fun day(t: Long): String = dayFmt.format(Date(t))
    fun dayTime(t: Long): String = dayTimeFmt.format(Date(t))
}

/**
 * The series averaged into [n] equal time bins over the range, keeping only the bins that got a
 * reading. Each bin sits at the mean time of its readings, not its centre, so sparse screen-off
 * samples land where they were taken.
 */
private class Bins(
    val t: LongArray,
    val v: FloatArray,
    val count: Int,
    /** Largest gap the line still bridges: the caller's, widened to a few bins on long ranges. */
    val gapMs: Long,
) {
    val min: Float get() = (0 until count).minOfOrNull { v[it] } ?: 0f
    val max: Float get() = (0 until count).maxOfOrNull { v[it] } ?: 0f

    /** Index of the bin closest in time to [time], or -1 when there are none. */
    fun nearest(time: Long): Int {
        if (count == 0) return -1
        var lo = 0
        var hi = count - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (t[mid] < time) lo = mid + 1 else hi = mid
        }
        return if (lo > 0 && abs(t[lo - 1] - time) < abs(t[lo] - time)) lo - 1 else lo
    }

    companion object {
        fun of(series: ChartSeries, startMs: Long, endMs: Long, maxGapMs: Long, n: Int): Bins {
            val span = (endMs - startMs).coerceAtLeast(1L)
            val binMs = span.toDouble() / n
            val sumT = DoubleArray(n)
            val sumV = DoubleArray(n)
            val cnt = IntArray(n)
            for (i in series.times.indices) {
                val time = series.times[i]
                val value = series.values[i]
                if (time < startMs || time > endMs || !value.isFinite()) continue
                val b = ((time - startMs) / binMs).toInt().coerceIn(0, n - 1)
                sumT[b] += (time - startMs).toDouble()
                sumV[b] += value.toDouble()
                cnt[b]++
            }
            val filled = cnt.count { it > 0 }
            val t = LongArray(filled)
            val v = FloatArray(filled)
            var k = 0
            for (b in 0 until n) {
                if (cnt[b] == 0) continue
                t[k] = startMs + (sumT[b] / cnt[b]).toLong()
                v[k] = (sumV[b] / cnt[b]).toFloat()
                k++
            }
            return Bins(t, v, filled, max(maxGapMs, (binMs * 2.5).toLong()))
        }
    }
}

/** The value axis: [lo]..[hi] in [step]s, snapped to round numbers unless fixed. */
private class AxisScale(val lo: Float, val hi: Float, val step: Float) {
    private val decimals: Int = (0..3).firstOrNull { d ->
        val scaled = step * 10.0.pow(d)
        abs(scaled - Math.round(scaled)) < 1e-3
    } ?: 3

    fun format(v: Float): String = "%.${decimals}f".format(Locale.ROOT, if (abs(v) < step * 1e-3f) 0f else v)

    companion object {
        fun of(bins: Bins, fixedMin: Float?, fixedMax: Float?, includeZero: Boolean): AxisScale {
            if (fixedMin != null && fixedMax != null) {
                return AxisScale(fixedMin, fixedMax, (fixedMax - fixedMin) / 4f)
            }
            var a = fixedMin ?: bins.min
            var b = fixedMax ?: bins.max
            if (includeZero) {
                a = min(a, 0f)
                b = max(b, 0f)
            }
            if (b - a < 1e-3f) {
                val pad = max(abs(a) * 0.1f, 0.5f)
                a -= pad
                b += pad
            }
            val step = niceStep((b - a) / 3f)
            val lo = fixedMin ?: (floor(a / step) * step)
            var hi = fixedMax ?: (ceil(b / step) * step)
            if (hi <= lo) hi = lo + step
            return AxisScale(lo, hi, step)
        }

        private fun niceStep(raw: Float): Float {
            val exp = floor(log10(raw.toDouble()))
            val base = 10.0.pow(exp)
            val f = raw / base
            val nice = when {
                f <= 1.0 -> 1.0
                f <= 2.0 -> 2.0
                f <= 2.5 -> 2.5
                f <= 5.0 -> 5.0
                else -> 10.0
            }
            return (nice * base).toFloat()
        }
    }
}

/** The paths for one size of chart, built once per data change rather than per frame. */
private class ChartGeometry(
    val lines: List<Path>,
    val fills: List<Path>,
    val dots: List<Pair<Float, Float>>,
) {
    companion object {
        fun build(bins: Bins, xOf: (Long) -> Float, yOf: (Float) -> Float, baseY: Float): ChartGeometry {
            val lines = ArrayList<Path>()
            val fills = ArrayList<Path>()
            val dots = ArrayList<Pair<Float, Float>>()
            val xs = FloatArray(bins.count) { xOf(bins.t[it]) }
            val ys = FloatArray(bins.count) { yOf(bins.v[it]) }
            var from = 0
            for (i in 1..bins.count) {
                val broken = i == bins.count || bins.t[i] - bins.t[i - 1] > bins.gapMs
                if (!broken) continue
                val to = i - 1
                if (to == from) {
                    dots.add(xs[from] to ys[from])
                } else {
                    val tangents = monotoneTangents(xs, ys, from, to)
                    lines.add(Path().apply {
                        moveTo(xs[from], ys[from])
                        curve(xs, ys, tangents, from, to)
                    })
                    fills.add(Path().apply {
                        moveTo(xs[from], baseY)
                        lineTo(xs[from], ys[from])
                        curve(xs, ys, tangents, from, to)
                        lineTo(xs[to], baseY)
                        close()
                    })
                }
                from = i
            }
            return ChartGeometry(lines, fills, dots)
        }

        /** Fritsch–Carlson tangents, so the cubic never overshoots between two readings. */
        private fun monotoneTangents(x: FloatArray, y: FloatArray, from: Int, to: Int): FloatArray {
            val n = to - from + 1
            val d = FloatArray(n - 1) { k ->
                val dx = x[from + k + 1] - x[from + k]
                if (dx == 0f) 0f else (y[from + k + 1] - y[from + k]) / dx
            }
            val m = FloatArray(n)
            m[0] = d[0]
            m[n - 1] = d[n - 2]
            for (k in 1 until n - 1) m[k] = if (d[k - 1] * d[k] <= 0f) 0f else (d[k - 1] + d[k]) / 2f
            for (k in 0 until n - 1) {
                if (d[k] == 0f) {
                    m[k] = 0f
                    m[k + 1] = 0f
                    continue
                }
                val a = m[k] / d[k]
                val b = m[k + 1] / d[k]
                val s = a * a + b * b
                if (s > 9f) {
                    val t = 3f / sqrt(s)
                    m[k] = t * a * d[k]
                    m[k + 1] = t * b * d[k]
                }
            }
            return m
        }

        private fun Path.curve(x: FloatArray, y: FloatArray, m: FloatArray, from: Int, to: Int) {
            for (k in 0 until to - from) {
                val i = from + k
                val h = x[i + 1] - x[i]
                cubicTo(
                    x[i] + h / 3f, y[i] + m[k] * h / 3f,
                    x[i + 1] - h / 3f, y[i + 1] - m[k + 1] * h / 3f,
                    x[i + 1], y[i + 1],
                )
            }
        }
    }
}
