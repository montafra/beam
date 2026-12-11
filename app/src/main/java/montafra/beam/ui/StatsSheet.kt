package montafra.beam.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import montafra.beam.R
import montafra.beam.StatsViewModel
import montafra.beam.drainStats
import montafra.beam.pluggedSpans
import montafra.beam.ui.theme.BeamMaxContentWidth
import montafra.beam.ui.theme.HomeCardGap
import montafra.beam.ui.theme.LocalCardSpacing
import montafra.beam.window

/** The slot the chevron sits in: above the nav bar on home, under the status bar on statistics. */
val StatsHandleHeight = 48.dp

/** How far a released drag has to have carried the pages for them to switch. */
private val SwitchDistance = 48.dp

/** A release faster than this switches in its direction, however short the drag. */
private val FlingThreshold = 125.dp

/**
 * Where the home ⇄ statistics pager stands: [progress] runs from 0 (home fills the screen) to 1
 * (statistics does, home scrolled off the top). The two pages follow the finger directly while
 * dragged. On release a fling goes its way, and a slower drag switches pages once it has covered
 * [SwitchDistance], so a short swipe is enough; anything less springs back.
 */
@Stable
class StatsRevealState internal constructor(initiallyOpen: Boolean, private val scope: CoroutineScope) {
    var progress by mutableFloatStateOf(if (initiallyOpen) 1f else 0f)
        private set

    /** Where the pages are headed, or rest: what is saved across rotation and what back acts on. */
    var targetOpen by mutableStateOf(initiallyOpen)
        private set

    /**
     * How far everything moves between home and statistics, in px: home, the chevron and the
     * statistics page all shift by exactly `progress * travelPx`, which is what keeps them one
     * page. Set by [StatsSheet]'s layout; state, so home's layer follows a rotation.
     */
    var travelPx by mutableFloatStateOf(0f)
        internal set
    internal var flingThresholdPx = 0f
    internal var switchDistancePx = 0f
    internal var haptics: HapticFeedback = NoOpHapticFeedback

    /**
     * Home's list. The pages only line up as one with it at its end (the slot under its last card
     * is the chevron's), so whatever moves them off home without a swipe through home first runs
     * it there: a tap on the chevron, a drag on it.
     */
    internal var home: LazyListState? = null

    private var settleJob: Job? = null

    /** The end the current drag started from, or NaN between gestures. */
    private var gestureOrigin = Float.NaN

    /** At one end rather than held or springing in between. */
    val isSettled: Boolean get() = progress == 0f || progress == 1f

    /**
     * Moves the pages by a vertical drag of [deltaPx] (negative = finger moving up = towards
     * statistics) and returns how much of it was used, clamped at both ends. Grabbing the pages
     * mid-spring takes them over from the animation.
     */
    fun dragBy(deltaPx: Float): Float {
        if (travelPx <= 0f || deltaPx == 0f) return 0f
        val old = progress
        val new = (old - deltaPx / travelPx).coerceIn(0f, 1f)
        // Clamped against an end: not a drag of the pages, so it must not open a gesture either,
        // or the fling of a plain list scroll that follows would be taken for a release.
        if (new == old) return 0f
        settleJob?.cancel()
        settleJob = null
        if (gestureOrigin.isNaN()) gestureOrigin = if (targetOpen) 1f else 0f
        progress = new
        // One tick at the point where letting go starts to switch pages.
        val wasPast = travelled(old) >= switchDistancePx
        val isPast = travelled(new) >= switchDistancePx
        if (wasPast != isPast) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when (new) {
            1f -> targetOpen = true
            0f -> targetOpen = false
        }
        return -(new - old) * travelPx
    }

    /**
     * A drag on the chevron. Pulled up from home, it first runs home to its end, as a swipe on
     * home does, and only the rest moves the pages.
     */
    internal fun dragHandle(deltaPx: Float) {
        val list = home
        val rest = if (list != null && progress == 0f && deltaPx < 0f) {
            deltaPx + list.dispatchRawDelta(-deltaPx)
        } else {
            deltaPx
        }
        dragBy(rest)
    }

    private fun travelled(p: Float): Float =
        if (gestureOrigin.isNaN()) 0f else kotlin.math.abs(p - gestureOrigin) * travelPx

    /**
     * The end of a drag, with its vertical [velocity] in px/s (negative = upwards). Returns
     * whether the drag had moved the pages — and so whether the fling belongs to them rather than
     * to the list it started on.
     */
    fun release(velocity: Float): Boolean {
        if (gestureOrigin.isNaN()) return false
        if (progress == gestureOrigin) {
            // Pulled out and pushed back home: nothing to settle, the fling is the list's.
            gestureOrigin = Float.NaN
            return false
        }
        settle(velocity)
        return true
    }

    /** Only reached through [release], so a gesture (and its origin) is always in progress. */
    private fun settle(velocity: Float) {
        val origin = gestureOrigin
        val target = when {
            velocity <= -flingThresholdPx -> 1f
            velocity >= flingThresholdPx -> 0f
            travelled(progress) >= switchDistancePx -> 1f - origin
            else -> origin
        }
        animateTo(target, if (travelPx > 0f) -velocity / travelPx else 0f)
    }

    /**
     * Opens statistics. Asked from part way down home's list (a tap on the chevron), home first
     * glides to its end and the pages only head off once it is there: until then they are home,
     * for back and for a second tap alike. A touch on home that takes the list over on the way
     * drops the open.
     */
    fun open() {
        val list = home
        if (progress > 0f || list == null || !list.canScrollForward) {
            animateTo(1f, 0f)
            return
        }
        gestureOrigin = Float.NaN
        settleJob?.cancel()
        settleJob = scope.launch {
            // Throws, ending this job, when a touch on home interrupts it.
            list.animateScrollToItem(list.layoutInfo.totalItemsCount - 1)
            settleJob = null
            animateTo(1f, 0f)
        }
    }

    fun close() = animateTo(0f, 0f)
    fun toggle() = if (targetOpen) close() else open()

    /** Predictive back: the pages slide a little towards home with the gesture before it commits. */
    internal fun backPreview(backProgress: Float) {
        settleJob?.cancel()
        settleJob = null
        progress = 1f - 0.15f * backProgress
    }

    private fun animateTo(target: Float, velocity: Float) {
        targetOpen = target == 1f
        gestureOrigin = Float.NaN
        settleJob?.cancel()
        if (progress == target) return
        settleJob = scope.launch {
            // Near-critical damping: the pages are clamped at both ends, so a real overshoot would
            // only show as a stall against the edge.
            animate(progress, target, velocity, spring(dampingRatio = 0.9f, stiffness = 380f)) { v, _ ->
                progress = v.coerceIn(0f, 1f)
            }
        }
    }
}

@Composable
fun rememberStatsRevealState(home: LazyListState): StatsRevealState {
    val scope = rememberCoroutineScope()
    val state = rememberSaveable(
        saver = Saver<StatsRevealState, Boolean>(
            save = { it.targetOpen },
            restore = { StatsRevealState(it, scope) },
        ),
    ) { StatsRevealState(false, scope) }
    state.haptics = LocalSilentHaptics.current
    state.home = home
    return state
}

/**
 * Routes vertical drags between the two lists and the pages, so statistics can be reached from a
 * swipe anywhere on home: home scrolls to its end first and the rest of the swipe moves the
 * pages; the statistics list scrolls back to its top first and the rest moves them back. Once the
 * pages are between their ends they take every drag until they settle.
 *
 * Only a drag moves the pages, never a fling, so a fling that runs home into its end does not
 * switch. A release is handled once, in [onPreFling]: the settle runs on its own, and by
 * [onPostFling] the pages are still mid-way, which must not be read as a second release.
 */
class StatsRevealConnection(private val state: StatsRevealState) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || state.isSettled) return Offset.Zero
        return Offset(0f, state.dragBy(available.y))
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        return Offset(0f, state.dragBy(available.y))
    }

    override suspend fun onPreFling(available: Velocity): Velocity =
        if (state.release(available.y)) available else Velocity.Zero
}

/**
 * The statistics page and the chevron that leads to it, laid out as the lower part of one tall
 * page: home, then the chevron's slot, then statistics. The whole page scrolls by a single
 * distance ([StatsRevealState.travelPx]) between two stops: at rest the chevron sits just above
 * the nav bar pointing up, open it sits just under the status bar turned into a V, and home,
 * chevron and statistics move by exactly the same amount in between (home's share of the move is
 * in MainScreen). The page has no background of its own: home's stays still behind it.
 */
@Composable
fun StatsSheet(
    state: StatsRevealState,
    navController: BeamNavController,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    val topInset = insets.getTop(density)
    val bottomInset = insets.getBottom(density)
    val handlePx = with(density) { StatsHandleHeight.roundToPx() }
    state.flingThresholdPx = with(density) { FlingThreshold.toPx() }
    state.switchDistancePx = with(density) { SwitchDistance.toPx() }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val screenHeight = constraints.maxHeight
        // The chevron's slot at rest: just above the nav bar, at the foot of home.
        val restY = screenHeight - bottomInset - handlePx
        // From there to just under the status bar. Every part moves by this, so the drag maps one
        // to one onto all of them.
        val travel = (restY - topInset).coerceAtLeast(1).toFloat()
        if (state.travelPx != travel) state.travelPx = travel
        val shown by remember(state) { derivedStateOf { state.progress > 0f } }
        // The statistics list scrolled down tucks the chevron away and any scroll back up brings
        // it back. Only while statistics is settled open: any move of the pages shows it again.
        var tucked by remember { mutableStateOf(false) }
        val chevronHidden by remember(state) { derivedStateOf { tucked && state.progress == 1f } }

        // Statistics starts a status bar's height above the chevron's slot, so once open it runs
        // from the screen's top to its foot, edge to edge. Its list is padded clear of the status
        // bar and the slot, so it opens with the chevron over empty space, and scrolled cards pass
        // beneath both, as home's do at its foot. The band above the slot is home's tail while the
        // pages move, so it is only let through in proportion to how far statistics is open.
        Column(
            Modifier
                .fillMaxWidth()
                .height(with(density) { screenHeight.toDp() })
                .offset { IntOffset(0, (restY - topInset - state.progress * travel).roundToInt()) }
                .drawWithContent {
                    clipRect(top = topInset * (1f - state.progress)) {
                        this@drawWithContent.drawContent()
                    }
                },
        ) {
            if (shown) {
                StatsContent(
                    navController = navController,
                    onTuck = { tucked = it },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        RevealHandle(
            state = state,
            hidden = chevronHidden,
            modifier = Modifier.offset {
                IntOffset(0, (restY - state.progress * travel).roundToInt())
            },
        )
    }
}

@Composable
private fun RevealHandle(state: StatsRevealState, hidden: Boolean, modifier: Modifier = Modifier) {
    val haptic = LocalTapHaptics.current
    val draggable = rememberDraggableState { state.dragHandle(it) }
    // Tucked away: faded out and lifted a little towards the status bar.
    val tuck by animateFloatAsState(if (hidden) 1f else 0f, tween(180), label = "chevronTuck")
    // A small nudge each time home appears on its own, hinting that it pulls up.
    val bob = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (state.progress > 0f) return@LaunchedEffect
        delay(900)
        repeat(2) {
            bob.animateTo(-5f, tween(180, easing = FastOutSlowInEasing))
            bob.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 600f))
        }
    }
    val description = stringResource(if (state.targetOpen) R.string.statsHide else R.string.statsShow)
    Box(
        modifier
            .fillMaxWidth()
            .height(StatsHandleHeight)
            // Hidden, the strip lets touches through to the statistics list beneath it.
            .draggable(
                state = draggable,
                orientation = Orientation.Vertical,
                enabled = !hidden,
                onDragStopped = { velocity -> state.release(velocity) },
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !hidden,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                state.toggle()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ico_chevron_right),
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(28.dp)
                .graphicsLayer {
                    // ">" turned to "^" at rest, through ">" again to "v" when open.
                    rotationZ = -90f + 180f * state.progress
                    translationY = bob.value.dp.toPx() - tuck * 12.dp.toPx()
                    alpha = 1f - tuck
                },
        )
    }
}

/**
 * The ranges the charts can cover, up to a week; [All] is however long history is kept, offered
 * only when that is shorter than a week.
 */
private enum class StatsRange(val key: String, val hours: Int) {
    Hour("1h", 1),
    SixHours("6h", 6),
    Day("24h", 24),
    Week("7d", 7 * 24),
    All("all", 0);

    fun spanMs(historyDays: Int): Long = (if (hours == 0) historyDays * 24L else hours.toLong()) * 3_600_000L

    companion object {
        /** Segments the selector shows. */
        private const val MaxShown = 3

        /**
         * The fixed ranges shorter than what history keeps, then 7d, or [All] when history keeps
         * less than a week. 6h, the range least missed next to 1h and 24h, is left out whenever
         * it would make a segment too many.
         */
        fun visible(historyDays: Int): List<StatsRange> {
            val last = if (historyDays >= 7) Week else All
            val shorter = listOf(Hour, SixHours, Day).filter { it.hours < historyDays * 24 }.toMutableList()
            if (shorter.size + 1 > MaxShown) shorter.remove(SixHours)
            return shorter + last
        }

        /** A saved range the current retention no longer offers falls back to 24h. */
        fun forKey(key: String, historyDays: Int): StatsRange {
            val shown = visible(historyDays)
            return shown.firstOrNull { it.key == key } ?: shown.firstOrNull { it == Day } ?: All
        }
    }
}

/**
 * Easter egg at the foot of statistics: dragging on past the end of the list pulls up a shrug,
 * which springs back out of sight on release. The pull is half the finger's travel, capped at
 * [maxPx], with one tick as it passes [thresholdPx], where the shrug is fully shown.
 *
 * It sits inside [StatsRevealConnection], which never loses anything to it: mid-move the pages
 * take every drag before the list (and this) sees it, and settled on statistics an upward
 * leftover is clamped there anyway.
 */
private class ShrugPull(
    private val scope: CoroutineScope,
    private val maxPx: Float,
    private val thresholdPx: Float,
) : NestedScrollConnection {
    var haptics: HapticFeedback = NoOpHapticFeedback
    private var pull by mutableFloatStateOf(0f)
    private var armed = false
    private var springBack: Job? = null

    /** How far the shrug is shown, 0 (hidden) to 1. */
    val reveal: Float get() = (pull / thresholdPx).coerceIn(0f, 1f)

    private fun pullBy(deltaPx: Float) {
        springBack?.cancel()
        springBack = null
        pull = (pull + deltaPx).coerceIn(0f, maxPx)
        if (!armed && pull >= thresholdPx) {
            armed = true
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    // The finger heading back down mid-pull: the shrug retracts before the list scrolls back.
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f || pull == 0f) return Offset.Zero
        val used = minOf(available.y, pull * 2f)
        pullBy(-used / 2f)
        return Offset(0f, used)
    }

    // The finger moving up past the end of the list: whatever the list could not scroll is pull.
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
        pullBy(-available.y / 2f)
        return Offset(0f, available.y)
    }

    // Release: back out of sight. A fling out of a pull is spent on the spring, not the list.
    override suspend fun onPreFling(available: Velocity): Velocity {
        armed = false
        if (pull == 0f) return Velocity.Zero
        springBack?.cancel()
        springBack = scope.launch {
            animate(pull, 0f, animationSpec = spring()) { v, _ -> pull = v }
        }
        return available
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatsContent(navController: BeamNavController, onTuck: (Boolean) -> Unit, modifier: Modifier) {
    val vm: StatsViewModel = viewModel()
    val history by vm.history.collectAsState()
    val health by vm.health.collectAsState()
    val prefs by rememberStatsPrefs()
    val haptic = LocalTapHaptics.current
    var rangeKey by rememberSaveable { mutableStateOf(StatsRange.Day.key) }
    val ranges = StatsRange.visible(prefs.historyDays)
    val range = StatsRange.forKey(rangeKey, prefs.historyDays)

    // Pick up whatever the service wrote while the page was away, and the current health.
    LaunchedEffect(Unit) { vm.refresh() }
    // The range ends now: moved on with each write, and every minute for when nothing is written
    // (screen-off history only arrives with battery broadcasts).
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(history) { nowMs = System.currentTimeMillis() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            nowMs = System.currentTimeMillis()
        }
    }

    val startMs = nowMs - range.spanMs(prefs.historyDays)
    val window = remember(history, startMs, nowMs) { history.window(startMs, nowMs) }
    val data = remember(window, health, prefs.fahrenheit, range) {
        StatsData(
            window = window,
            startMs = startMs,
            endMs = nowMs,
            rangeKey = range.key,
            fahrenheit = prefs.fahrenheit,
            drain = window.drainStats(),
            bands = window.pluggedSpans(maxGapMs = 20 * 60_000L),
            health = health,
        )
    }

    val layoutDirection = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    // No list-wide spacing: the header and the range selector keep home's loose gap between
    // groups, while the cards stack tightly into one group like home's metric cards.
    val groupGap = LocalCardSpacing.current.homeGroup
    // Which way the list itself scrolls, by what it consumed: down tucks the chevron away, up
    // brings it back. Drags that move the pages are taken by MainScreen's connection before the
    // list sees them, so they consume nothing here and leave the chevron as it is.
    val currentOnTuck by rememberUpdatedState(onTuck)
    val tuckConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y < 0f) currentOnTuck(true) else if (consumed.y > 0f) currentOnTuck(false)
                return Offset.Zero
            }
        }
    }
    // Gone with the list's scroll: the next open starts at the top, chevron shown.
    DisposableEffect(Unit) { onDispose { currentOnTuck(false) } }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val shrug = remember(scope, density) {
        ShrugPull(
            scope = scope,
            maxPx = with(density) { 150.dp.toPx() },
            thresholdPx = with(density) { 90.dp.toPx() },
        )
    }
    shrug.haptics = haptic
    // The shrug's outside the tuck: post-scroll runs innermost first, so the tuck still reads only
    // what the list itself scrolled, and a pull alone never hides the chevron.
    Box(modifier.fillMaxSize().nestedScroll(shrug).nestedScroll(tuckConnection)) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = BeamMaxContentWidth)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(
                start = 16.dp + insets.calculateStartPadding(layoutDirection),
                end = 16.dp + insets.calculateEndPadding(layoutDirection),
                // The status bar and the chevron's slot, which the list runs beneath (see StatsSheet).
                top = insets.calculateTopPadding() + StatsHandleHeight,
                bottom = 16.dp + insets.calculateBottomPadding(),
            ),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = groupGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.stats),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        navController.navigate("settings/theme/home")
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ico_tune),
                            contentDescription = stringResource(R.string.statsCustomize),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            item(key = "range") {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(bottom = groupGap)) {
                    ranges.forEachIndexed { i, r ->
                        SegmentedButton(
                            selected = r == range,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                rangeKey = r.key
                            },
                            shape = SegmentedButtonDefaults.itemShape(i, ranges.size),
                            label = {
                                SegmentedLabel(
                                    when {
                                        r == StatsRange.All ->
                                            stringResource(R.string.rangeDays, prefs.historyDays)
                                        r.hours <= 24 -> stringResource(R.string.rangeHours, r.hours)
                                        else -> stringResource(R.string.rangeDays, r.hours / 24)
                                    }
                                )
                            },
                        )
                    }
                }
            }
            val visible = prefs.layout.visible
            itemsIndexed(visible, key = { _, card -> card.key }) { i, card ->
                if (i > 0) HomeCardGap()
                StatsCardView(card, data, statsCardShape(i, visible.size))
            }
            // Out of sight until pulled up past the end of the list (see ShrugPull).
            item(key = "shrug") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 24.dp)
                        .padding(vertical = 16.dp),
                ) {
                    Text(
                        text = "¯\\_(ツ)_/¯",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                val reveal = shrug.reveal
                                alpha = reveal
                                translationY = (1f - reveal) * 12.dp.toPx()
                            },
                    )
                }
            }
        }
    }
}
