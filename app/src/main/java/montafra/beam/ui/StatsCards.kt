package montafra.beam.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.BatteryManager
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import montafra.beam.BatteryHealthInfo
import montafra.beam.DrainStats
import montafra.beam.HistorySample
import montafra.beam.R
import montafra.beam.fmt
import montafra.beam.fmtDurationShort
import montafra.beam.historyDayOptions
import montafra.beam.historyDefaultDays
import montafra.beam.settingsName
import montafra.beam.ui.charts.HistoryChart
import montafra.beam.ui.charts.series
import montafra.beam.ui.theme.BeamCard
import montafra.beam.ui.theme.LocalCardSpacing
import montafra.beam.ui.theme.cardShapeBottom
import montafra.beam.ui.theme.cardShapeMiddle
import montafra.beam.ui.theme.cardShapeSingle
import montafra.beam.ui.theme.cardShapeTop
import montafra.beam.valueStats

/**
 * The cards the statistics page can show, in their default order. [key] is what the
 * `statsCardOrder` / `statsCardsHidden` preferences store, so it must never change.
 */
enum class StatsCard(val key: String, @StringRes val titleRes: Int, val defaultVisible: Boolean) {
    Power("power", R.string.power, true),
    Level("level", R.string.chargeLevel, true),
    Drain("drain", R.string.statsDrain, true),
    Temperature("temperature", R.string.temperature, true),
    Health("health", R.string.statsHealth, true),
    Voltage("voltage", R.string.voltage, false),
    Current("current", R.string.current, false);

    companion object {
        fun forKey(key: String?): StatsCard? = entries.firstOrNull { it.key == key }
    }
}

/** The user's card arrangement: every card, in order, and which of them are switched off. */
@Immutable
class StatsLayout(val order: List<StatsCard>, val hidden: Set<StatsCard>) {
    val visible: List<StatsCard> get() = order.filter { it !in hidden }

    fun moved(from: Int, to: Int): StatsLayout {
        if (from == to || from !in order.indices || to !in order.indices) return this
        val list = order.toMutableList()
        list.add(to, list.removeAt(from))
        return StatsLayout(list, hidden)
    }

    fun withVisible(card: StatsCard, visible: Boolean) =
        StatsLayout(order, if (visible) hidden - card else hidden + card)
}

/** Unknown keys (a card since removed) are dropped and cards the stored order lacks are appended. */
fun SharedPreferences.statsLayout(): StatsLayout {
    val stored = getString("statsCardOrder", null)
        ?.split(',')
        ?.mapNotNull { StatsCard.forKey(it.trim()) }
        ?.distinct()
        .orEmpty()
    val order = stored + StatsCard.entries.filter { it !in stored }
    val hidden = getStringSet("statsCardsHidden", null)
        ?.mapNotNull { StatsCard.forKey(it) }
        ?.toSet()
        ?: StatsCard.entries.filter { !it.defaultVisible }.toSet()
    return StatsLayout(order, hidden)
}

fun SharedPreferences.saveStatsLayout(layout: StatsLayout) {
    edit()
        .putString("statsCardOrder", layout.order.joinToString(",") { it.key })
        // Always a fresh set: SharedPreferences may hand back, and then compare against, the very
        // instance it holds, and an edited copy of that is silently not saved.
        .putStringSet("statsCardsHidden", HashSet(layout.hidden.map { it.key }))
        .apply()
}

fun SharedPreferences.historyDays(): Int =
    getInt("historyDays", historyDefaultDays).coerceIn(historyDayOptions.first(), historyDayOptions.last())

@Immutable
data class StatsPrefs(val layout: StatsLayout, val historyDays: Int, val fahrenheit: Boolean)

private val StatsPrefKeys = setOf("statsCardOrder", "statsCardsHidden", "historyDays", "useFahrenheit")

private fun SharedPreferences.statsPrefs() =
    StatsPrefs(statsLayout(), historyDays(), getBoolean("useFahrenheit", false))

/** The statistics preferences, kept current while the caller is composed. */
@Composable
fun rememberStatsPrefs(): State<StatsPrefs> {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(settingsName, Context.MODE_PRIVATE) }
    val state = remember { mutableStateOf(prefs.statsPrefs()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key in StatsPrefKeys) state.value = p.statsPrefs()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

/** What every card is drawn from: the history inside the selected range, plus derived figures. */
@Immutable
class StatsData(
    val window: List<HistorySample>,
    val startMs: Long,
    val endMs: Long,
    /** Changes with the selected range; replays the charts' draw-in. */
    val rangeKey: String,
    val fahrenheit: Boolean,
    val drain: DrainStats,
    val bands: List<LongRange>,
    val health: BatteryHealthInfo,
)

// How far apart two readings may be and still be joined by the line. Power and current swing
// within seconds, so a screen-off reading tells nothing about the minutes around it; level,
// temperature and voltage drift slowly enough to bridge the sparse screen-off samples.
private const val FastGapMs = 5 * 60_000L
private const val SlowGapMs = 2 * 3_600_000L
// Gap cap for time-weighted means: long enough to give screen-off stretches their due weight.
private const val MeanGapMs = 30 * 60_000L

/** Card [index] of [count] on the statistics page: one stacked group, like home's metric cards. */
@Composable
fun statsCardShape(index: Int, count: Int): Shape {
    val seam = LocalCardSpacing.current.homeInner
    return when {
        count == 1 -> cardShapeSingle(radius = 24.dp)
        index == 0 -> cardShapeTop(radius = 24.dp, seam = seam)
        index == count - 1 -> cardShapeBottom(radius = 24.dp, seam = seam)
        else -> cardShapeMiddle(seam = seam)
    }
}

@Composable
fun StatsCardView(card: StatsCard, data: StatsData, shape: Shape) {
    when (card) {
        StatsCard.Power -> SignedCard(card, data, shape, unit = "W") { it.watts }
        StatsCard.Current -> SignedCard(card, data, shape, unit = "A") { it.amps }
        StatsCard.Level -> LevelCard(data, shape)
        StatsCard.Drain -> DrainCard(data, shape)
        StatsCard.Temperature -> {
            val unit = if (data.fahrenheit) "°F" else "°C"
            UnsignedCard(card, data, shape, unit, format = { fmt(it.toDouble()) + unit }) { s ->
                if (data.fahrenheit) s.celsius * 9f / 5f + 32f else s.celsius
            }
        }
        StatsCard.Voltage -> UnsignedCard(
            card, data, shape, unit = "V",
            format = { "%.2f".format(Locale.ROOT, it) + "V" },
        ) { it.volts }
        StatsCard.Health -> HealthCard(data.health, shape)
    }
}

/** Power or current: signed, positive while discharging, charging below the zero line. */
@Composable
private fun SignedCard(
    card: StatsCard,
    data: StatsData,
    shape: Shape,
    unit: String,
    value: (HistorySample) -> Float,
) {
    val format: (Float) -> String = { fmt(it.toDouble()) + unit }
    val discharging = remember(data.window) { data.window.valueStats(MeanGapMs, { !it.plugged }, value) }
    val charging = remember(data.window) { data.window.valueStats(MeanGapMs, { it.plugged }, value) }
    val onScreen = remember(data.window) { data.window.valueStats(MeanGapMs, { !it.plugged && it.screenOn }, value) }
    val offScreen = remember(data.window) { data.window.valueStats(MeanGapMs, { !it.plugged && !it.screenOn }, value) }
    val series = remember(data.window) { data.window.series(value) }
    val none = stringResource(R.string.indeterminate)

    StatsCardFrame(stringResource(card.titleRes), shape, showChargingLegend = data.bands.isNotEmpty()) {
        Headline(
            value = discharging?.let { format(it.mean) } ?: none,
            caption = stringResource(R.string.statsAvgDischarging),
        )
        Spacer(Modifier.height(12.dp))
        HistoryChart(
            series = series,
            startMs = data.startMs,
            endMs = data.endMs,
            maxGapMs = FastGapMs,
            unit = unit,
            formatValue = format,
            emptyText = stringResource(R.string.statsNoData),
            animationKey = data.rangeKey,
            negativeColor = MaterialTheme.colorScheme.tertiary,
            bands = data.bands,
        )
        Spacer(Modifier.height(12.dp))
        val items = buildList {
            add(stringResource(R.string.statsPeak) to (discharging?.let { format(it.max) } ?: none))
            add(stringResource(R.string.statsScreenOn) to (onScreen?.let { format(it.mean) } ?: none))
            add(stringResource(R.string.statsScreenOff) to (offScreen?.let { format(it.mean) } ?: none))
            // The charging peak is the most negative reading; shown as a magnitude.
            charging?.takeIf { it.min < 0f }?.let {
                add(stringResource(R.string.statsChargingPeak) to format(abs(it.min)))
            }
        }
        StatRow(items)
    }
}

@Composable
private fun UnsignedCard(
    card: StatsCard,
    data: StatsData,
    shape: Shape,
    unit: String,
    format: (Float) -> String,
    value: (HistorySample) -> Float,
) {
    val stats = remember(data.window, data.fahrenheit) { data.window.valueStats(MeanGapMs, value = value) }
    val series = remember(data.window, data.fahrenheit) { data.window.series(value) }
    val none = stringResource(R.string.indeterminate)

    StatsCardFrame(stringResource(card.titleRes), shape, showChargingLegend = data.bands.isNotEmpty()) {
        Headline(
            value = stats?.let { format(it.mean) } ?: none,
            caption = stringResource(R.string.statsAverage),
        )
        Spacer(Modifier.height(12.dp))
        HistoryChart(
            series = series,
            startMs = data.startMs,
            endMs = data.endMs,
            maxGapMs = SlowGapMs,
            unit = unit,
            formatValue = format,
            emptyText = stringResource(R.string.statsNoData),
            animationKey = data.rangeKey,
            bands = data.bands,
        )
        Spacer(Modifier.height(12.dp))
        StatRow(
            listOf(
                stringResource(R.string.statsMin) to (stats?.let { format(it.min) } ?: none),
                stringResource(R.string.statsMax) to (stats?.let { format(it.max) } ?: none),
            )
        )
    }
}

@Composable
private fun LevelCard(data: StatsData, shape: Shape) {
    val format: (Float) -> String = { "%.0f%%".format(Locale.ROOT, it) }
    val series = remember(data.window) { data.window.series { it.level } }
    val stats = remember(data.window) { data.window.valueStats(MeanGapMs) { it.level } }
    val latest = data.window.lastOrNull { it.level.isFinite() }
    val rate = data.drain.overallPctPerHour
    val none = stringResource(R.string.indeterminate)

    val caption = when {
        latest == null -> null
        latest.plugged -> stringResource(R.string.charging)
        rate != null && rate > 0.1 ->
            stringResource(R.string.statsTimeLeft, fmtDurationShort((latest.level / rate * 3_600_000.0).toLong()))
        else -> null
    }

    StatsCardFrame(stringResource(R.string.chargeLevel), shape, showChargingLegend = data.bands.isNotEmpty()) {
        Headline(value = latest?.let { format(it.level) } ?: none, caption = caption)
        Spacer(Modifier.height(12.dp))
        HistoryChart(
            series = series,
            startMs = data.startMs,
            endMs = data.endMs,
            maxGapMs = SlowGapMs,
            unit = "%",
            formatValue = format,
            emptyText = stringResource(R.string.statsNoData),
            animationKey = data.rangeKey,
            fixedMin = 0f,
            fixedMax = 100f,
            bands = data.bands,
        )
        Spacer(Modifier.height(12.dp))
        StatRow(
            listOf(
                stringResource(R.string.statsDrainRate) to (rate?.let { perHour(it) } ?: none),
                stringResource(R.string.statsCharged) to
                    (if (data.drain.chargedPct > 0.0) "+" + format(data.drain.chargedPct.toFloat()) else none),
                stringResource(R.string.statsLowest) to (stats?.let { format(it.min) } ?: none),
            )
        )
    }
}

@Composable
private fun perHour(rate: Double): String =
    stringResource(R.string.statsPerHour, "%.1f".format(Locale.ROOT, rate))

/** Drain while unplugged, split into screen on and screen off, with the share of time each took. */
@Composable
private fun DrainCard(data: StatsData, shape: Shape) {
    val d = data.drain
    val onColor = MaterialTheme.colorScheme.primary
    val offColor = MaterialTheme.colorScheme.tertiary
    val none = stringResource(R.string.indeterminate)

    StatsCardFrame(stringResource(R.string.statsDrain), shape) {
        Spacer(Modifier.height(12.dp))
        val total = d.onMs + d.offMs
        if (total == 0L) {
            Text(
                stringResource(R.string.statsNoData),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            DrainBreakdown(d, total, onColor, offColor, none)
        }
    }
}

@Composable
private fun DrainBreakdown(d: DrainStats, total: Long, onColor: Color, offColor: Color, none: String) {
    Column {
        val onShare = d.onMs.toFloat() / total
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val gap = if (onShare in 0.001f..0.999f) 4.dp.toPx() else 0f
            val r = CornerRadius(size.height / 2f)
            val onW = (size.width - gap) * onShare
            if (onW > 0f) drawRoundRect(onColor, Offset.Zero, Size(onW, size.height), r)
            val offW = size.width - gap - onW
            if (offW > 0f) drawRoundRect(offColor, Offset(onW + gap, 0f), Size(offW, size.height), r)
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            DrainColumn(
                label = stringResource(R.string.statsScreenOn),
                dot = onColor,
                rate = d.onPctPerHour?.let { perHour(it) } ?: none,
                watts = d.onWatts,
                ms = d.onMs,
                modifier = Modifier.weight(1f),
            )
            DrainColumn(
                label = stringResource(R.string.statsScreenOff),
                dot = offColor,
                rate = d.offPctPerHour?.let { perHour(it) } ?: none,
                watts = d.offWatts,
                ms = d.offMs,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DrainColumn(label: String, dot: Color, rate: String, watts: Double?, ms: Long, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Text(rate, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        val sub = listOfNotNull(watts?.let { fmt(it) + "W" }, fmtDurationShort(ms)).joinToString(" · ")
        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HealthCard(health: BatteryHealthInfo, shape: Shape) {
    StatsCardFrame(stringResource(R.string.statsHealth), shape) {
        Spacer(Modifier.height(4.dp))
        val status = when (health.health) {
            BatteryManager.BATTERY_HEALTH_GOOD -> R.string.healthGood
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> R.string.healthOverheat
            BatteryManager.BATTERY_HEALTH_DEAD -> R.string.healthDead
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> R.string.healthOverVoltage
            BatteryManager.BATTERY_HEALTH_COLD -> R.string.healthCold
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> R.string.healthFailure
            else -> R.string.healthUnknown
        }
        HealthRow(stringResource(R.string.healthStatus), stringResource(status))
        health.cycleCount?.let { HealthRow(stringResource(R.string.healthCycles), it.toString()) }
        health.estimatedCapacityMah?.let { HealthRow(stringResource(R.string.healthEstCapacity), mah(it)) }
        health.designCapacityMah?.let { HealthRow(stringResource(R.string.healthDesignCapacity), mah(it)) }
        health.capacityPercent?.let { pct ->
            HealthRow(stringResource(R.string.healthCapacity), "%.0f%%".format(Locale.ROOT, pct))
            LinearProgressIndicator(
                progress = { (pct / 100.0).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp),
            )
        }
        health.technology?.let { HealthRow(stringResource(R.string.healthTechnology), it) }
        if (health.estimatedCapacityMah != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.healthEstimateNote),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun mah(v: Double) = "%,d mAh".format(Locale.getDefault(), v.roundToInt())

@Composable
private fun HealthRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun StatsCardFrame(
    title: String,
    shape: Shape,
    showChargingLegend: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    BeamCard(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        // Home's translucent metric-card fill: these sit on the same background, as the lower
        // half of the same page.
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (showChargingLegend) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(
                                MaterialTheme.colorScheme.tertiaryContainer,
                                RoundedCornerShape(3.dp),
                            )
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.charging),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun Headline(value: String, caption: String?) {
    Spacer(Modifier.height(4.dp))
    Text(value, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
    if (caption != null) {
        Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StatRow(items: List<Pair<String, String>>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    value,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}
