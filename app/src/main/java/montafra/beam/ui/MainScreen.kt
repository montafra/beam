package montafra.beam.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import android.content.Context
import android.content.SharedPreferences
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import android.os.Build
import android.provider.Settings
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import montafra.beam.BatteryData
import montafra.beam.BatteryViewModel
import montafra.beam.LocalHapticsEnabled
import montafra.beam.R
import montafra.beam.VendorBatteryHints
import montafra.beam.defaultFontKey
import montafra.beam.heroRestWeight
import montafra.beam.settingsName
import montafra.beam.ui.theme.BeamCard
import montafra.beam.ui.theme.BeamMaxContentWidth
import montafra.beam.ui.theme.HomeCardGap
import montafra.beam.ui.theme.LocalCardSpacing
import montafra.beam.ui.theme.cardShapeBottom
import montafra.beam.ui.theme.cardShapeMiddle
import montafra.beam.ui.theme.cardShapeSingle
import montafra.beam.ui.theme.cardShapeTop
import montafra.beam.ui.theme.heroNumberFontFamily
import montafra.beam.ui.theme.heroOutlineFor
import montafra.beam.ui.theme.heroWeightFor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(navController: BeamNavController, vm: BatteryViewModel = viewModel()) {
    val data by vm.data.collectAsState()
    val primary = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.background
    val haptic = LocalTapHaptics.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hapticsEnabled = LocalHapticsEnabled.current

    // Easter egg: tap the "Beam" title 10 times in a row to make it spin.
    val titleSpin = remember { Animatable(0f) }
    var beamTaps by remember { mutableStateOf(0) }
    val lastBeamTapMs = remember { LongArray(1) }
    val spinVibrator = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }
    // A subtle spin-flavored buzz that matches the title's spin.
    val spinHaptic = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            spinVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_SPIN)) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_SPIN, 0.4f)
                .compose()
        } else null
    }

    LaunchedEffect(Unit) { vm.requestUpdate() }

    val heroBacklight = remember { mutableStateOf(
        context.getSharedPreferences(settingsName, Context.MODE_PRIVATE).getBoolean("heroBacklight", true)
    ) }
    val keepScreenOn = remember { mutableStateOf(
        context.getSharedPreferences(settingsName, Context.MODE_PRIVATE).getBoolean("keepScreenOn", false)
    ) }
    val showChargeLevel = remember { mutableStateOf(
        context.getSharedPreferences(settingsName, Context.MODE_PRIVATE).getBoolean("showChargeLevel", true)
    ) }
    val heroUnit = remember { mutableStateOf(
        context.getSharedPreferences(settingsName, Context.MODE_PRIVATE).heroUnit()
    ) }
    val fontKey = remember { mutableStateOf(
        context.getSharedPreferences(settingsName, Context.MODE_PRIVATE).getString("fontFamily", defaultFontKey) ?: defaultFontKey
    ) }
    DisposableEffect(Unit) {
        val prefs = context.getSharedPreferences(settingsName, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            when (key) {
                "heroBacklight" -> heroBacklight.value = p.getBoolean(key, true)
                "keepScreenOn" -> keepScreenOn.value = p.getBoolean(key, false)
                "showChargeLevel" -> showChargeLevel.value = p.getBoolean(key, true)
                "heroUnit" -> heroUnit.value = p.heroUnit()
                "fontFamily" -> fontKey.value = p.getString(key, defaultFontKey) ?: defaultFontKey
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val view = LocalView.current
    DisposableEffect(keepScreenOn.value) {
        view.keepScreenOn = keepScreenOn.value
        onDispose { view.keepScreenOn = false }
    }

    val currentVersionCode = remember {
        try { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt() }
        catch (_: Exception) { 0 }
    }
    // Saveable so a rotation does not dismiss (or, via the LaunchedEffect below, re-present) an
    // open sheet — same reasoning as SettingsScreen's sheet flags. The entries themselves aren't
    // saveable, so a restored sheet refills them below rather than carrying the parsed changelog
    // through the bundle.
    var showChangelog by rememberSaveable { mutableStateOf(false) }
    var changelogEntries by remember { mutableStateOf(emptyList<ChangelogEntry>()) }
    var showVendorHint by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(settingsName, Context.MODE_PRIVATE)
        val lastSeen = prefs.getInt("lastSeenVersionCode", 0)
        if (currentVersionCode > lastSeen) {
            val all = loadChangelogs(context, lastSeen, currentVersionCode)
            // First run (no recorded version): only the current release, not the whole history.
            val entries = if (lastSeen == 0) all.take(1) else all
            if (entries.isNotEmpty()) {
                changelogEntries = entries
                showChangelog = true
            } else {
                prefs.edit().putInt("lastSeenVersionCode", currentVersionCode).apply()
            }
        }
        // Skipped when the changelog sheet shows to avoid stacking; the seen flag
        // stays false so the hint appears on the next launch instead.
        if (VendorBatteryHints.current?.promptOnFirstLaunch == true && !showChangelog &&
            !prefs.getBoolean("vendorBatteryHintSeen", false)
        ) {
            showVendorHint = true
        }
    }

    val noiseBitmap = remember { homeGrainBitmap() }

    val grainBrush = remember(noiseBitmap) {
        ShaderBrush(
            android.graphics.BitmapShader(
                noiseBitmap,
                android.graphics.Shader.TileMode.REPEAT,
                android.graphics.Shader.TileMode.REPEAT,
            )
        )
    }

    // Single morphing glow: 3 slow, coprime, linear-eased phases drift overlapping metaball
    // lobes so they read as one amorphous shape (no separately trackable orbs), plus a slow breath.
    val glow = rememberInfiniteTransition(label = "glow")
    val p1 by glow.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4_300, easing = LinearEasing), RepeatMode.Reverse),
        label = "p1",
    )
    val p2 by glow.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6_700, easing = LinearEasing), RepeatMode.Reverse),
        label = "p2",
    )
    val p3 by glow.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9_500, easing = LinearEasing), RepeatMode.Reverse),
        label = "p3",
    )
    val breathe by glow.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(11_000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathe",
    )

    val isOled = background == Color.Black
    val isLight = background.luminance() > 0.5f
    val glowScale = when {
        isLight -> 0.40f
        isOled -> 0.35f
        else -> 1.0f
    }
    // The surge wave is a one-off, so it can afford to read a little stronger than the ambient glow.
    val waveScale = when {
        isLight -> 0.60f
        isOled -> 0.70f
        else -> 1.0f
    }

    // Plug-in "charge surge": energy enters at the port (bottom centre) as a wave that floods up the
    // page; each card takes a spring kick as the front reaches it, bottom first, and the hero's
    // backlight flares when it arrives at the top. The springs are hand-tuned to M3 Expressive's
    // spatial/effects specs since the material3 on the classpath has no public MotionScheme.
    val surgeWave = remember { Animatable(0f) }
    val heroFlare = remember { Animatable(0f) }
    // The backlight brightens and swells, then settles back. Fired when the surge reaches the hero
    // and when the hero number's rapid-tap pump pops.
    val flareHero: () -> Unit = {
        scope.launch {
            heroFlare.animateTo(1f, spring(dampingRatio = 1f, stiffness = 800f))
            heroFlare.animateTo(0f, spring(dampingRatio = 1f, stiffness = 200f))
        }
    }
    // Impulse springs, indexed hero, metric top, metric middle, metric bottom.
    val cardKicks = remember { List(4) { Animatable(0f) } }
    val lifecycleOwner = LocalLifecycleOwner.current
    // Seeded from the VM (which outlives this screen) so coming back from Settings or recomposing
    // never reads as a fresh plug-in.
    var lastPlugged by remember { mutableStateOf(data.plugged) }
    // The hero's charging bolt. Mirrors the plug state, except on a surge, where it is held back
    // until the wave reaches the hero so it pops in with the hero's kick.
    var boltShown by remember { mutableStateOf(data.plugged == true) }
    LaunchedEffect(data.plugged) {
        val plugged = data.plugged
        // Only a seen false -> true edge: null -> true is just the first report arriving.
        val edge = lastPlugged == false && plugged == true
        lastPlugged = plugged
        val surge = edge &&
            // Plugged in with the screen off or the app backgrounded: don't replay it on return.
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            Settings.Global.getFloat(
                context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
            ) != 0f
        if (!surge) {
            boltShown = plugged == true
            return@LaunchedEffect
        }

        // Launched on the screen's scope, not this effect's: an unplug mid-surge restarts this
        // effect, and cancelling here would freeze the wave half-way up the page.
        scope.launch {
            surgeWave.snapTo(0f)
            surgeWave.animateTo(1f, tween(SurgeDurationMs, easing = EmphasizedDecelerateEasing))
            surgeWave.snapTo(0f)
        }
        // Hero, top, middle, bottom: the wave front reaches the bottom card first.
        val kickDelaysMs = longArrayOf(300L, 180L, 90L, 0L)
        cardKicks.forEachIndexed { i, kick ->
            scope.launch {
                delay(kickDelaysMs[i])
                // Re-read the live plug state: an unplug during the delay has already hidden the
                // bolt, and showing it now would leave it lit on an unplugged phone.
                if (i == 0 && vm.data.value.plugged == true) boltShown = true
                kick.snapTo(0f)
                // Started at rest with an upward velocity: peaks near 1 after ~60 ms, then one small
                // counter-swing before settling.
                kick.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 380f), initialVelocity = 36f)
            }
        }
        scope.launch {
            delay(kickDelaysMs[0])
            flareHero()
        }
    }

    // The statistics page below home. One nested-scroll connection on the root sees both lists'
    // drags, so a swipe anywhere on home reaches it (see StatsRevealConnection). Home's list is
    // hoisted for it: the chevron runs home to its end before moving the pages, and a return
    // from statistics brings it back to its top.
    val homeList = rememberLazyListState()
    // A press-hold on the hero owns its touch until the finger lifts: home's list is switched off
    // for it, so that drag can neither scroll home nor reach the pages through the connection.
    var heroHolding by remember { mutableStateOf(false) }
    val reveal = rememberStatsRevealState(homeList)
    val revealConnection = remember(reveal) { StatsRevealConnection(reveal) }
    // Scrolled off the screen: the hero glow is drawn for nobody, so it stops.
    val sheetCovers by remember(reveal) { derivedStateOf { reveal.progress == 1f } }
    // Back from statistics, home starts again from its top. Only once the pages have settled on
    // home: while they move, home has to stay at its end, the slot under its last card being the
    // chevron's (see StatsSheet), or its cards would run behind the chevron and statistics.
    LaunchedEffect(reveal, homeList) {
        var away = reveal.targetOpen   // restored open after a rotation
        snapshotFlow { reveal.targetOpen to (reveal.progress == 0f) }.collect { (open, atHome) ->
            if (open) {
                away = true
            } else if (atHome && away) {
                away = false
                // Its own coroutine: a touch on home interrupts the glide, which must not end
                // this collector with it.
                launch { homeList.animateScrollToItem(0) }
            }
        }
    }
    // Not while another screen is on top: during the push to settings this screen is still
    // composed, and its handler would otherwise win the back press over the nav host's.
    PredictiveBackHandler(enabled = reveal.targetOpen && !navController.canPop) { events ->
        try {
            events.collect { reveal.backPreview(it.progress) }
            reveal.close()
        } catch (e: CancellationException) {
            reveal.open()
            throw e
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(background)
            .nestedScroll(revealConnection)
    ) {
        if (!isOled) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(brush = grainBrush, alpha = homeGrainAlpha / 255f)
            }
        }

        // Surge wave: behind the cards, which are translucent enough to let it show through without
        // costing legibility. Read only at draw time, so it never recomposes the screen.
        Canvas(Modifier.fillMaxSize()) {
            val p = surgeWave.value
            if (p <= 0f || p >= 1f) return@Canvas
            val origin = Offset(size.width / 2f, size.height)
            val radius = p * hypot(size.width, size.height) * 1.05f
            if (radius < 1f) return@Canvas
            // Quick fade-in so the wave doesn't pop at the port, then it fades as it travels.
            val life = (p * 10f).coerceAtMost(1f) * (1f - p)
            val band = 140.dp.toPx()
            val inner = ((radius - band) / radius).coerceIn(0f, 0.998f)
            val crest = ((radius - band * 0.35f) / radius).coerceIn(inner + 0.001f, 0.999f)
            val tint = primary.copy(alpha = 0.08f * life * waveScale)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to tint,
                    inner to tint,
                    crest to primary.copy(alpha = 0.32f * life * waveScale),
                    1f to Color.Transparent,
                    center = origin,
                    radius = radius,
                ),
                radius = radius,
                center = origin,
            )
        }

        Scaffold(
            // Home scrolls up as the chevron and the statistics page come up beneath it, all by
            // the same distance, as one page between two stops (see StatsSheet). Read at draw
            // time, so the move never recomposes home. The grain and surge layers above stay put
            // as the shared background.
            modifier = Modifier.graphicsLayer {
                translationY = -reveal.progress * reveal.travelPx
            },
            containerColor = Color.Transparent,
            // safeDrawing rather than the systemBars default: it also covers the display cutout,
            // which sits on a long edge in landscape and would otherwise clip the cards.
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            modifier = Modifier
                                .graphicsLayer { rotationZ = titleSpin.value }
                                .pointerInput(Unit) {
                                    detectTapGestures {
                                        val now = System.currentTimeMillis()
                                        if (now - lastBeamTapMs[0] > 800L) beamTaps = 0
                                        lastBeamTapMs[0] = now
                                        beamTaps++
                                        if (beamTaps >= 10) {
                                            beamTaps = 0
                                            if (hapticsEnabled) {
                                                if (spinHaptic != null) spinVibrator.vibrate(spinHaptic)
                                                else haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            scope.launch {
                                                titleSpin.animateTo(
                                                    titleSpin.value + 720f,
                                                    spring(stiffness = Spring.StiffnessLow, dampingRatio = 0.5f),
                                                )
                                            }
                                        }
                                    }
                                },
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                    ),
                    // The bar owns its insets separately from the scaffold's; the default is
                    // systemBars, which misses the cutout the gear would sit under in landscape.
                    windowInsets = WindowInsets.safeDrawing
                        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                    actions = {
                        IconButton(onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            navController.navigate("settings")
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.ico_settings),
                                contentDescription = stringResource(R.string.settings),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    },
                )
            },
        ) { padding ->
            val layoutDirection = LocalLayoutDirection.current
            // Centred and width-capped so a landscape phone or tablet gets margins instead of
            // cards stretched across the whole display. The top bar stays full width.
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = homeList,
                    userScrollEnabled = !heroHolding,
                    // Top inset stays layout padding (the TopAppBar is transparent, content must not
                    // slide under it); the nav-bar inset goes into contentPadding so cards scroll
                    // beneath the gesture pill instead of stopping above it.
                    modifier = Modifier
                        .fillMaxHeight()
                        .widthIn(max = BeamMaxContentWidth)
                        .align(Alignment.TopCenter)
                        .padding(top = padding.calculateTopPadding()),
                    // The side gutter is content padding rather than layout padding so the list's
                    // clip includes it: the surge's scale kick pushes card edges a few dp out.
                    contentPadding = PaddingValues(
                        // The scaffold's start/end insets clear a landscape side nav bar or
                        // cutout; they are zero in portrait, so this stays the plain 16.dp.
                        start = 16.dp + padding.calculateStartPadding(layoutDirection),
                        end = 16.dp + padding.calculateEndPadding(layoutDirection),
                        // Plus the statistics handle, which sits on top of the nav-bar inset, so
                        // the last card scrolls clear of the chevron.
                        bottom = padding.calculateBottomPadding() + StatsHandleHeight,
                    ),
                    verticalArrangement = Arrangement.spacedBy(LocalCardSpacing.current.homeGroup),
                ) {
                    item { Spacer(Modifier.height(4.dp)) }
                    item {
                        Box(modifier = Modifier
                            .fillMaxWidth()
                            // Smaller lift than the metric cards: the 4dp spacer above is all the
                            // room the list's clip leaves it.
                            .surgeBump(lift = 4.dp) { cardKicks[0].value }
                            .clip(cardShapeSingle(radius = 40.dp))
                        ) {
                            val glowMod = Modifier.matchParentSize().let { m ->
                                if (Build.VERSION.SDK_INT >= 31) m.graphicsLayer {
                                    renderEffect = BlurEffect(40f, 40f, TileMode.Decal)
                                } else m
                            }
                            if (heroBacklight.value && !sheetCovers) Canvas(glowMod) {
                                val w = size.width
                                val h = size.height
                                val a = (p1 - 0.5f) * 2f   // -1..1 waves
                                val b = (p2 - 0.5f) * 2f
                                val c = (p3 - 0.5f) * 2f
                                val br = breathe
                                // Surge flare: the glow brightens and swells, then settles back.
                                val fl = heroFlare.value
                                val gs = glowScale * (1f + 1.5f * fl)
                                val rs = 1f + 0.12f * fl

                                val cx = w * 0.50f + w * 0.05f * a   // gentle whole-shape sway, centered
                                val cy = h * 0.50f + h * 0.03f * b   // centered, no directional bias

                                // Ambient halo — steady, large, fills gaps so the union never splits.
                                run {
                                    val r = w * 0.78f * (0.92f + 0.08f * br) * rs
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(primary.copy(alpha = (0.07f + 0.03f * br) * gs), Color.Transparent),
                                            center = Offset(cx, cy), radius = r,
                                        ),
                                        radius = r, center = Offset(cx, cy),
                                    )
                                }

                                // 3 metaball lobes on phase-offset Lissajous paths (each steered by a
                                // different pair of phases). Large radius vs small drift ⇒ always overlapping
                                // = one shape. Symmetric wander, no vertical bias.
                                // entry = (driftA, driftB, baseAngle, rFrac, rPulse, alpha)
                                val lobes = listOf(
                                    listOf(a, b, -0.35f, 0.40f, c, 0.13f),
                                    listOf(b, c,  0.55f, 0.36f, a, 0.12f),
                                    listOf(c, a,  0.05f, 0.42f, b, 0.14f),
                                )
                                for (l in lobes) {
                                    val dA = l[0]; val dB = l[1]; val ang = l[2]
                                    val rFrac = l[3]; val rPulse = l[4]; val alpha = l[5]
                                    val ox = cx + w * 0.085f * dA + w * 0.045f * cos(ang + dB * 0.8f).toFloat()
                                    val oy = cy + h * 0.06f * dB + h * 0.045f * sin(ang + dA * 0.8f).toFloat()
                                    val r = w * rFrac * (0.85f + 0.15f * (rPulse * 0.5f + 0.5f)) * rs
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(primary.copy(alpha = alpha * (0.80f + 0.20f * br) * gs), Color.Transparent),
                                            center = Offset(ox, oy), radius = r,
                                        ),
                                        radius = r, center = Offset(ox, oy),
                                    )
                                }

                                // Steady bright core — keeps a hot center so the shape never reads as hollow/split.
                                val coreR = w * 0.16f * (0.85f + 0.15f * br) * rs
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        listOf(primary.copy(alpha = ((0.24f + 0.10f * br) * gs).coerceAtMost(1f)), Color.Transparent),
                                        center = Offset(cx, cy), radius = coreR,
                                    ),
                                    radius = coreR, center = Offset(cx, cy),
                                )
                            }
                            HeroCard(
                                data, heroUnit.value, showChargeLevel.value, fontKey.value, boltShown,
                                onPop = flareHero,
                                onHoldingChange = { heroHolding = it },
                            ) {
                                cardKicks[0].value
                            }
                        }
                    }
                    // Deliberate extra break between the hero and the metrics, on top of the two
                    // homeGroup gaps this spacer item sits between. Fixed, so the hero stays visually
                    // detached from the metric group at every Card Spacing setting.
                    item { Spacer(Modifier.height(8.dp)) }
                    item {
                        val homeSeam = LocalCardSpacing.current.homeInner
                        MetricCard(
                            shape = cardShapeTop(radius = 24.dp, seam = homeSeam),
                            modifier = Modifier.surgeBump { cardKicks[1].value },
                        ) {
                            MetricRow(stringResource(R.string.power), data.power)
                            MetricRow(stringResource(R.string.current), data.current)
                            MetricRow(stringResource(R.string.voltage), data.voltage)
                            MetricRow(stringResource(R.string.temperature), data.temperature)
                            MetricRow(stringResource(R.string.energy), data.energy)
                        }
                        HomeCardGap()
                        MetricCard(
                            shape = cardShapeMiddle(seam = homeSeam),
                            modifier = Modifier.surgeBump { cardKicks[2].value },
                        ) {
                            val rows = listOf(
                                stringResource(R.string.chargeLevel) to data.chargeLevel,
                                stringResource(R.string.charging) to data.charging,
                                stringResource(R.string.chargingSince) to data.chargingSince,
                                stringResource(R.string.timeToFullCharge) to data.timeToFullCharge,
                            ).filter { (_, v) -> v != "-" }
                            rows.forEach { (label, value) -> MetricRow(label, value) }
                        }
                        HomeCardGap()
                        MetricCard(
                            shape = cardShapeBottom(radius = 24.dp, seam = homeSeam),
                            modifier = Modifier.surgeBump { cardKicks[3].value },
                        ) {
                            MetricRow(stringResource(R.string.screenTime), data.screenTime)
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }

        StatsSheet(reveal, navController)
    }

    if (showChangelog) {
        ChangelogSheet(
            entries = changelogEntries,
            onDismiss = {
                showChangelog = false
                context.getSharedPreferences(settingsName, Context.MODE_PRIVATE)
                    .edit().putInt("lastSeenVersionCode", currentVersionCode).apply()
            },
        )
    }

    val hintVendor = VendorBatteryHints.current
    if (showVendorHint && hintVendor != null) {
        VendorBatteryHintSheet(
            vendor = hintVendor,
            onDismiss = {
                showVendorHint = false
                context.getSharedPreferences(settingsName, Context.MODE_PRIVATE)
                    .edit().putBoolean("vendorBatteryHintSeen", true).apply()
            },
        )
    }
}

// AGSL domain-warp that melts the rendered number while it's held. The text is
// supplied as the `content` shader (the name MUST match the layer name passed to
// createRuntimeShaderEffect). Each sampled coordinate is pushed around by a couple
// of cheap crossed-axis sine layers whose phase advances with `time`, and a
// downward `droop` that grows toward the baseline so it reads as melting rather
// than shaking. Amplitude scales with `progress` (0 = identity), and everything is
// normalized against `size` so the look is resolution-independent.
private const val LIQUIFY_AGSL = """
    uniform shader content;
    uniform float2 size;
    uniform float time;
    uniform float progress;

    half4 main(float2 coord) {
        float2 uv = coord / size;
        float amp = progress * 9.0;                       // max px displacement; keeps glyphs legible
        float wx = sin(uv.y * 11.0 + time * 1.7) + 0.5 * sin(uv.y * 23.0 - time * 2.3);
        float wy = sin(uv.x * 9.0  + time * 1.3) + 0.5 * sin(uv.x * 19.0 + time * 2.9);
        float droop = uv.y * progress * 6.0;              // melt bias: more droop toward baseline
        float2 offset = float2(wx * amp, wy * amp + droop);
        return content.eval(coord + offset);
    }
"""

// Owns the API 33+ RuntimeShader so the platform type never appears in HeroCard's
// bytecode: a RuntimeShader-typed local there (e.g. the cast on a remember result)
// crashes pre-33 devices with NoClassDefFoundError even when the value is null.
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LiquifyEffect {
    private val shader = RuntimeShader(LIQUIFY_AGSL)

    fun renderEffect(width: Float, height: Float, time: Float, progress: Float): RenderEffect {
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("progress", progress)
        return android.graphics.RenderEffect
            .createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
    }
}

private const val SurgeDurationMs = 1300

// Rapid-tap "pump" on the hero number. A press landing within PumpTapWindowMs of the previous one
// steps it up a level, bolder and bigger; a press at PumpMaxLevel pops it back to rest. With no
// new press PumpIdleMs after the last release, it deflates.
private const val PumpTapWindowMs = 350L
private const val PumpMaxLevel = 5
// 1.15x at the top step: the weight and outline carry most of the effect, size only backs it.
private const val PumpScaleStep = 0.03f
// Outline width, as a fraction of the font size, at the pump's top step. About one weight
// class (Bold to Black) of extra stem thickness.
private const val PumpOutlineEm = 0.04f
private const val PumpIdleMs = 700L
// How far a pumpJolt of 1 stretches the number tall (and -1 splats it wide).
private const val PumpJoltStretch = 0.06f

/**
 * Gesture bookkeeping for the hero's tap streak. Only touched by the pointer handler and the
 * coroutines it launches, never read during composition, so none of it is snapshot state.
 */
private class TapStreak {
    var lastDownMs = 0L
    var level = 0
    var deflateJob: Job? = null
}

// M3 emphasized decelerate, the same curve PredictiveNav uses for its push transition.
private val EmphasizedDecelerateEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/**
 * Applies a plug-in surge kick to a card: a lift plus a slight swell, scaled by [kick] (about 1 at
 * its peak, briefly negative on the counter-swing). Read inside the layer so the per-frame value
 * never recomposes the card.
 */
private fun Modifier.surgeBump(lift: Dp = 8.dp, kick: () -> Float): Modifier = graphicsLayer {
    val k = kick()
    translationY = -k * lift.toPx()
    val s = 1f + k * 0.02f
    scaleX = s
    scaleY = s
}

@Composable
private fun HeroCard(
    data: BatteryData,
    heroUnit: HeroUnit,
    showChargeLevel: Boolean,
    fontKey: String,
    boltVisible: Boolean,
    onPop: () -> Unit,
    onHoldingChange: (Boolean) -> Unit,
    boltKick: () -> Float,
) {
    val context = LocalContext.current
    val haptic = LocalTapHaptics.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val tapSound = rememberTapSound()
    val scope = rememberCoroutineScope()
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    // The pointer handler below is keyed on Unit, so it must read the latest callbacks.
    val currentOnPop by rememberUpdatedState(onPop)
    val currentOnHoldingChange by rememberUpdatedState(onHoldingChange)

    val restWeight = heroRestWeight.toFloat()
    val scaleAnim = remember { Animatable(1f) }
    val tapWeight = remember { Animatable(restWeight) }
    var holdActive by remember { mutableStateOf(false) }
    // Rapid-tap pump. pumpBold is the level as 0..1 (springs carry it a little past both ends) and
    // drives the weight climb and outline; pumpScale sits on top of scaleAnim's hold squeeze; and
    // pumpJolt is an impulse (about 1 at its peak, then a counter-swing) that squashes and
    // stretches the number on each step. tapWeight stays the press morph alone.
    val pumpBold = remember { Animatable(0f) }
    val pumpScale = remember { Animatable(1f) }
    val pumpJolt = remember { Animatable(0f) }
    val streak = remember { TapStreak() }
    // The press target is the number Box, but a hold stays alive while the finger
    // remains anywhere inside the card — these track both bounds for that check.
    var cardCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var heroBoxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    // Liquify hold (API 33+ only): a RuntimeShader melts the rendered number while
    // held, then un-melts on release. `warpProgress` is the 0..1 amount of melt;
    // `warpTime` advances every frame to animate the flow. Both default to a no-op
    // (0f) so the resting state and pre-33 path stay clean.
    val liquify = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LiquifyEffect() else null
    }
    val warpProgress = remember { Animatable(0f) }
    var warpTime by remember { mutableFloatStateOf(0f) }

    val vibrator = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }
    // Primitive support for the liquify haptics. THUD requires API 30 (R); these are
    // only ever played on the API 33+ path, so the query is always safe there.
    val splashCapable = remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            vibrator.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_THUD,
                VibrationEffect.Composition.PRIMITIVE_TICK,
                VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            )
    }
    // Hold start: a strong THUD then a settling run of fading ticks with growing gaps
    // — "starts strong, fades out", like a drop hitting liquid and rippling away.
    val splashEffect = remember(splashCapable) {
        if (splashCapable) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1.0f, 0)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.7f, 90)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.45f, 150)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.25f, 230)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.12f, 320)
                .compose()
        } else null
    }
    // Fallback splash for devices without primitives: a single decaying waveform.
    val splashWaveform = remember {
        VibrationEffect.createWaveform(
            longArrayOf(0, 60, 70, 80, 100, 120),
            intArrayOf(0, 200, 130, 80, 45, 20),
            -1,
        )
    }
    // Release: a soft, short tick acknowledging the un-melt.
    val releaseTickEffect = remember(splashCapable) {
        if (splashCapable) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.5f, 0)
                .compose()
        } else null
    }
    val releaseTickWaveform = remember {
        VibrationEffect.createWaveform(longArrayOf(0, 22), intArrayOf(0, 110), -1)
    }
    // Pump steps: one tick per level, firming up as the number climbs.
    val pumpTicks = remember(splashCapable) {
        if (splashCapable) {
            List(PumpMaxLevel) { i ->
                VibrationEffect.startComposition()
                    .addPrimitive(
                        VibrationEffect.Composition.PRIMITIVE_TICK,
                        0.3f + 0.7f * (i + 1) / PumpMaxLevel,
                        0,
                    )
                    .compose()
            }
        } else null
    }
    // Pop: one hard THUD with a short fading tail.
    val popEffect = remember(splashCapable) {
        if (splashCapable) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1.0f, 0)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.5f, 40)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.25f, 70)
                .compose()
        } else null
    }

    // Feedback for a pump or pop step. Primitives go straight to the vibrator, which bypasses
    // LocalTapHaptics and its click, so the tap sound is played alongside them by hand.
    fun stepFeedback(effect: VibrationEffect?, fallback: HapticFeedbackType) {
        if (hapticsEnabled && effect != null) {
            vibrator.vibrate(effect)
            tapSound()
        } else {
            haptic.performHapticFeedback(fallback)
        }
    }

    fun deflate() {
        streak.level = 0
        val settle = spring<Float>(dampingRatio = 0.4f, stiffness = 260f)
        scope.launch { pumpBold.animateTo(0f, settle) }
        scope.launch { pumpScale.animateTo(1f, settle) }
    }

    fun pop() {
        streak.level = 0
        currentOnPop()
        stepFeedback(popEffect, HapticFeedbackType.LongPress)
        // Low damping: scale and weight both wobble through rest (briefly thinner and smaller than
        // normal) before settling, like a burst balloon flapping.
        val jelly = spring<Float>(dampingRatio = 0.3f, stiffness = 380f)
        scope.launch {
            // Splat: the inverse of a pump step's stretch, squashed wide and short at the burst.
            pumpJolt.snapTo(0f)
            pumpJolt.animateTo(0f, jelly, initialVelocity = -45f)
        }
        scope.launch {
            // One last gulp of air past the top step, then it bursts.
            pumpScale.animateTo(
                1.05f + PumpScaleStep * PumpMaxLevel,
                spring(dampingRatio = 1f, stiffness = 1500f),
            )
            pumpScale.animateTo(1f, jelly)
        }
        // Undershoots below 0, which heroWeightFor turns into a brief dip thinner than rest.
        scope.launch { pumpBold.animateTo(0f, jelly) }
    }

    fun pump() {
        if (streak.level >= PumpMaxLevel) {
            pop()
            return
        }
        val level = ++streak.level
        val boing = spring<Float>(dampingRatio = 0.5f, stiffness = 700f)
        scope.launch { pumpBold.animateTo(level.toFloat() / PumpMaxLevel, boing) }
        scope.launch { pumpScale.animateTo(1f + PumpScaleStep * level, boing) }
        scope.launch {
            // Started at rest with an upward velocity, like the surge kicks: stretches tall,
            // peaking near 1, then one counter-squash before settling.
            pumpJolt.snapTo(0f)
            pumpJolt.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 500f), initialVelocity = 45f)
        }
        stepFeedback(pumpTicks?.get(level - 1), HapticFeedbackType.TextHandleMove)
    }

    LaunchedEffect(holdActive) {
        // The liquify hold (squeeze + warp + haptics) is API 33+ only. On older
        // devices a hold does nothing visually — only the tap weight-morph applies.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect

        if (holdActive) {
            // Firm, non-bouncy squeeze.
            launch { scaleAnim.animateTo(0.84f, spring(stiffness = 200f, dampingRatio = 1f)) }
            // Melt in.
            launch { warpProgress.animateTo(1f, spring(stiffness = 200f, dampingRatio = 1f)) }
            // Advance shader time every frame for as long as we're held. This loop is
            // cancelled when holdActive flips (the LaunchedEffect restarts); the release
            // branch starts its own loop to finish the un-melt.
            launch {
                val start = System.nanoTime()
                while (true) {
                    withFrameNanos { now -> warpTime = (now - start) / 1e9f }
                }
            }
            // One-shot decaying splash on hold start.
            if (hapticsEnabled) {
                vibrator.vibrate(splashEffect ?: splashWaveform)
            }
        } else {
            vibrator.cancel()
            // Release: reverse the melt — only if we actually melted (skips quick taps).
            if (warpProgress.value > 0.001f) {
                if (hapticsEnabled) {
                    vibrator.vibrate(releaseTickEffect ?: releaseTickWaveform)
                }
                // Keep advancing time so the un-melt still flows, until progress settles.
                launch {
                    val start = System.nanoTime()
                    while (warpProgress.value > 0.001f || warpProgress.isRunning) {
                        withFrameNanos { now -> warpTime = (now - start) / 1e9f }
                    }
                }
                launch { scaleAnim.animateTo(1f, spring(stiffness = 240f, dampingRatio = 0.3f)) }
                warpProgress.animateTo(0f, spring(stiffness = 240f, dampingRatio = 1f))
            }
        }
    }

    val animatedProgress by animateFloatAsState(
        targetValue = data.chargeLevelFloat,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "charge-progress",
    )

    BeamCard(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { cardCoords = it },
        shape = cardShapeSingle(radius = 40.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = if (showChargeLevel) 28.dp else 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .onGloballyPositioned { heroBoxCoords = it }
                    .pointerInput(Unit) {
                        val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                        // The press must start on the number, but from there the gesture is
                        // tracked manually: it survives outside this Box and only ends when
                        // the finger lifts or leaves the card bounds. detectTapGestures can't
                        // do this — it cancels as soon as the pointer exits its own node.
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            streak.deflateJob?.cancel()
                            // A press hot on the heels of the last one keeps the streak going and
                            // pumps the number; anything slower is a plain tap.
                            val isStreak = down.uptimeMillis - streak.lastDownMs < PumpTapWindowMs
                            streak.lastDownMs = down.uptimeMillis
                            if (isStreak) {
                                pump()
                            } else {
                                if (hapticsEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                // A fresh tap starts a new streak, so shed anything left over from
                                // the last one (a no-op when it already sits at rest).
                                streak.level = 0
                                val shed = spring<Float>(dampingRatio = 0.6f, stiffness = 500f)
                                scope.launch { pumpBold.animateTo(0f, shed) }
                                scope.launch { pumpScale.animateTo(1f, shed) }
                                scope.launch {
                                    tapWeight.animateTo(
                                        200f,
                                        spring(stiffness = 1000f, dampingRatio = 0.65f),
                                    )
                                }
                            }
                            val longPressJob = scope.launch {
                                delay(longPressTimeout)
                                holdActive = true
                                // From here the touch is the hero's until the finger lifts: home's
                                // list is switched off, so the drag can't scroll it or move the pages.
                                currentOnHoldingChange(true)
                            }
                            try {
                                var lifted = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) {
                                        lifted = true
                                        break
                                    }
                                    // Card bounds in this Box's coordinate space; if the layout
                                    // isn't resolved yet, err on keeping the gesture alive.
                                    val inCard = run {
                                        val card = cardCoords?.takeIf { it.isAttached } ?: return@run true
                                        val box = heroBoxCoords?.takeIf { it.isAttached } ?: return@run true
                                        box.localBoundingBoxOf(card, clipBounds = false)
                                            .contains(change.position)
                                    }
                                    if (!inCard) break
                                    if (holdActive) {
                                        // The lock on home's list (onHoldingChange) is what keeps the
                                        // drag from scrolling home or moving the pages; consuming
                                        // keeps it from anything else listening.
                                        change.consume()
                                    } else if (
                                        change.isConsumed ||
                                        (change.position - down.position).getDistance() >
                                        viewConfiguration.touchSlop
                                    ) {
                                        // Moved before the hold began: a scroll, not a press. The
                                        // list sees this event only after us, so checking for its
                                        // consumption alone would let a slow scroll turn into a hold.
                                        break
                                    }
                                }
                                val held = holdActive
                                longPressJob.cancel()
                                holdActive = false
                                if (!isStreak) {
                                    scope.launch {
                                        tapWeight.animateTo(
                                            restWeight,
                                            spring(stiffness = 500f, dampingRatio = 0.4f),
                                        )
                                    }
                                }
                                // Stays pumped while taps keep coming (or the finger is down), and
                                // lets the air out once they stop.
                                if (streak.level > 0) {
                                    streak.deflateJob = scope.launch {
                                        delay(PumpIdleMs)
                                        deflate()
                                    }
                                }
                                if (held && !lifted) {
                                    // Off the card the effect has let go, but the touch stays the
                                    // hero's until it lifts, so the rest of the drag does nothing.
                                    do {
                                        val event = awaitPointerEvent()
                                        event.changes.forEach { it.consume() }
                                    } while (event.changes.any { it.pressed })
                                }
                            } finally {
                                // Also on a cancelled gesture, so home's list is never left locked
                                // and the hold can't start after its touch is gone.
                                longPressJob.cancel()
                                currentOnHoldingChange(false)
                            }
                        }
                    }
                    .padding(horizontal = 32.dp, vertical = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
            // Press thins the number (variable-font weight morph) like the
            // Android 16 lock-screen clock; it stays thin through a hold and
            // springs back to bold on release. Rapid taps pump it heavier than
            // rest instead (see pump()): first up the real wght axis, then with an
            // outline once the axis runs out. heroWeightFor remaps both onto
            // whatever the selected font's wght axis can reach, and the same value
            // feeds both the family and the style so they can't disagree.
            val pump = pumpBold.value
            val numberWeight = heroWeightFor(fontKey, tapWeight.value.roundToInt(), pump)
            val heroStyle = MaterialTheme.typography.displayLarge.copy(
                fontFamily = heroNumberFontFamily(context, fontKey, numberWeight),
                fontWeight = FontWeight(numberWeight),
            )
            val outlinePx = with(LocalDensity.current) {
                heroOutlineFor(fontKey, pump) * PumpOutlineEm * heroStyle.fontSize.toPx()
            }
            Row(
                modifier = Modifier
                    .graphicsLayer {
                        val s = scaleAnim.value * pumpScale.value
                        // Pump squash-and-stretch: a positive jolt draws the number up tall, a
                        // negative one (the pop) splats it wide.
                        val j = pumpJolt.value * PumpJoltStretch
                        scaleX = s * (1f - j)
                        scaleY = s * (1f + j)
                        // Liquify (API 33+): rebuild the RenderEffect every frame so the
                        // animated time/progress uniforms take effect (uniforms of an
                        // already-applied effect can't be mutated). Reading warpProgress.value
                        // and warpTime here registers this lambda as a per-frame snapshot
                        // reader. The card-root clip keeps any melt overflow inside the border.
                        if (liquify != null && warpProgress.value > 0f) {
                            renderEffect = liquify.renderEffect(
                                size.width, size.height, warpTime, warpProgress.value,
                            )
                        } else {
                            renderEffect = null
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The number animates on each new reading; the unit beside it stays put.
                val (number, unit) = heroUnit.split(heroUnit.reading(data))
                AnimatedContent(
                    targetState = number,
                    transitionSpec = {
                        (fadeIn(tween(300)) + scaleIn(tween(300), initialScale = 0.94f))
                            .togetherWith(fadeOut(tween(200)))
                    },
                    label = "hero-value",
                ) { value ->
                    HeroText(value, heroStyle, onSurface, outlinePx)
                }
                HeroText(unit, heroStyle, onSurface, outlinePx)
            }
            }
            if (showChargeLevel) {
                Spacer(Modifier.height(4.dp))
                Canvas(Modifier.fillMaxWidth(0.55f).height(5.dp)) {
                    val half = size.height / 2f
                    val y = half
                    drawLine(
                        color = primary.copy(alpha = 0.18f),
                        start = Offset(half, y),
                        end = Offset(size.width - half, y),
                        strokeWidth = size.height,
                        cap = StrokeCap.Round,
                    )
                    if (animatedProgress > 0f) {
                        drawLine(
                            color = primary,
                            start = Offset(half, y),
                            end = Offset(half + (size.width - size.height) * animatedProgress, y),
                            strokeWidth = size.height,
                            cap = StrokeCap.Round,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Plug state rather than charging status, so the bolt stays lit through
                    // charge-limit and adaptive-charging pauses while still on the cable. Timed
                    // by MainScreen so a plug-in reveals it in step with the surge.
                    AnimatedVisibility(
                        visible = boltVisible,
                        enter = fadeIn(tween(150)) +
                            scaleIn(spring(dampingRatio = 0.5f, stiffness = 800f), initialScale = 0.3f) +
                            expandHorizontally(
                                spring(dampingRatio = 0.8f, stiffness = 380f),
                                expandFrom = Alignment.End,
                            ),
                        exit = fadeOut(tween(150)) +
                            scaleOut(tween(150), targetScale = 0.3f) +
                            shrinkHorizontally(
                                spring(dampingRatio = 1f, stiffness = 380f),
                                shrinkTowards = Alignment.End,
                            ),
                        label = "charging-bolt",
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ico_lightning),
                                contentDescription = stringResource(R.string.charging),
                                tint = primary,
                                modifier = Modifier
                                    .size(14.dp)
                                    // Wiggles when the plug-in surge reaches the hero.
                                    .graphicsLayer { rotationZ = boltKick() * 18f },
                            )
                            Spacer(Modifier.width(2.dp))
                        }
                    }
                    Text(
                        text = data.chargeLevel,
                        style = MaterialTheme.typography.labelMedium,
                        color = onSurface.copy(alpha = 0.6f),
                    )
                }
            }
        }
    }
}

/**
 * The hero number's text, thickened past its font's heaviest weight by an [outlinePx]-wide
 * outline drawn over the fill in the same colour. drawStyle only changes how the text draws,
 * never its layout, so the overlay always sits exactly on the fill and a changing width costs
 * a redraw, not a relayout. Only composed while the pump calls for it.
 */
@Composable
private fun HeroText(text: String, style: TextStyle, color: Color, outlinePx: Float) {
    Box {
        Text(text = text, style = style, color = color)
        if (outlinePx > 0.5f) {
            Text(
                text = text,
                style = style.copy(drawStyle = Stroke(width = outlinePx, join = StrokeJoin.Round)),
                color = color,
            )
        }
    }
}

@Composable
private fun MetricCard(
    shape: androidx.compose.ui.graphics.Shape = cardShapeSingle(radius = 24.dp),
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BeamCard(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            content()
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        AnimatedContent(
            targetState = value,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
            label = "metric-$label",
        ) { v ->
            Text(
                text = v,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
