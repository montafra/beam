package montafra.beam

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import montafra.beam.ui.heroUnit
import montafra.beam.ui.homeGrainAlpha
import montafra.beam.ui.homeGrainBitmap
import montafra.beam.ui.theme.ThemePrefs
import montafra.beam.ui.theme.heroWeightFor
import montafra.beam.ui.theme.isDark
import montafra.beam.ui.theme.readThemePrefs
import montafra.beam.ui.theme.resolveColorScheme
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Home's hero card as a home-screen widget: the hero's reading, in whichever unit Home settings
 * pick for it, and the charge bar, bolt and level when the hero shows them, on the hero's card
 * with a still frame of its backlight glow.
 *
 * Everything is drawn into one bitmap at the widget's size. RemoteViews can't do radial glows,
 * theme-derived colours or bundled fonts on every API level this app supports, and drawing the
 * whole card is what lets it follow every theme setting the in-app hero follows.
 */
class BeamHeroWidgetProvider : AppWidgetProvider() {
    companion object {
        private const val VALUE_KEY = "widgetHeroValue"
        private const val LEVEL_KEY = "widgetHeroLevel"
        private const val PLUGGED_KEY = "widgetHeroPlugged"
        private const val SIG_KEY = "widgetHeroSig"
        private const val LAST_KEY = "widgetHeroLastMs"
        private const val PLACEHOLDER = "-"

        /**
         * The poll broadcast lands every intervalMs and power or current moves on nearly every one,
         * but each redraw marshals a full-card bitmap to the launcher. Plug changes and theme
         * changes skip the wait.
         */
        private const val MIN_REDRAW_MS = 5_000L

        /** How much of the theme background is left under an outline-only card. */
        private const val OUTLINE_BG_ALPHA = 0.25f

        /** Longest side of the bitmap, to stay well inside the RemoteViews bitmap budget. */
        private const val MAX_SIDE_PX = 1200f

        // Fallback size (dp) for launchers that haven't reported the widget's options yet.
        private const val DEFAULT_W_DP = 250
        private const val DEFAULT_H_DP = 130

        /** The resolved scheme for the last signature: a custom seed costs a gamut search per tone. */
        @Volatile
        private var schemeCache: Pair<String, ColorScheme>? = null

        /** Home's background grain tile, built once per process. */
        private val grainTile: Bitmap by lazy { homeGrainBitmap() }

        private fun prefs(context: Context): SharedPreferences =
            context.getSharedPreferences(settingsName, Context.MODE_MULTI_PROCESS)

        private fun widgetIds(context: Context, mgr: AppWidgetManager): IntArray =
            mgr.getAppWidgetIds(ComponentName(context, BeamHeroWidgetProvider::class.java))

        /**
         * Everything the drawing depends on besides the readings. A change redraws at once, so a
         * theme edit, a hero toggle or unit pick, or a day/night switch shows up on the next poll
         * broadcast.
         */
        private fun signature(context: Context, p: SharedPreferences): String {
            val theme = p.readThemePrefs()
            // Auto colour follows the wallpaper on API 31+; its accent stands in for the palette.
            val wallpaper = if (theme.customColor == null && Build.VERSION.SDK_INT >= 31) {
                context.getColor(android.R.color.system_accent1_200)
            } else 0
            return listOf(
                theme.mode, theme.customColor, theme.colorStyle.key, theme.fontFamily,
                theme.outlineOnlyCards, theme.cardSpacing.key, theme.isDark(context), wallpaper,
                p.getBoolean("heroBacklight", true), p.getBoolean("showChargeLevel", true),
                p.heroUnit().key,
            ).joinToString("|")
        }

        private fun scheme(context: Context, theme: ThemePrefs, sig: String): ColorScheme {
            schemeCache?.let { (s, cs) -> if (s == sig) return cs }
            return resolveColorScheme(context, theme, theme.isDark(context)).also {
                schemeCache = sig to it
            }
        }

        /** Force every placed widget to redraw — used when the app font or language changes. */
        fun requestUpdate(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = widgetIds(context, mgr)
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, BeamHeroWidgetProvider::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
            )
        }

        private fun redraw(context: Context, mgr: AppWidgetManager, ids: IntArray) {
            val p = prefs(context)
            val sig = signature(context, p)
            val reading = p.getString(VALUE_KEY, PLACEHOLDER) ?: PLACEHOLDER
            val level = p.getString(LEVEL_KEY, PLACEHOLDER) ?: PLACEHOLDER
            val plugged = p.getBoolean(PLUGGED_KEY, false)
            for (id in ids) {
                mgr.updateAppWidget(id, buildViews(context, p, sig, mgr.getAppWidgetOptions(id), reading, level, plugged))
            }
            p.edit()
                .putString(SIG_KEY, sig)
                .putLong(LAST_KEY, SystemClock.elapsedRealtime())
                .apply()
        }

        private fun buildViews(
            context: Context,
            p: SharedPreferences,
            sig: String,
            options: Bundle?,
            reading: String,
            level: String,
            plugged: Boolean,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_hero)
            views.setImageViewBitmap(
                R.id.widget_hero_img,
                renderCard(context, p, sig, options, reading, level, plugged),
            )
            val showLevel = p.getBoolean("showChargeLevel", true)
            val description = context.withAppLanguage().getString(p.heroUnit().labelRes) + " " +
                reading + if (showLevel) ", $level" else ""
            views.setContentDescription(R.id.widget_hero_img, description)
            views.setOnClickPendingIntent(
                R.id.widget_hero_root,
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            return views
        }

        private fun renderCard(
            context: Context,
            p: SharedPreferences,
            sig: String,
            options: Bundle?,
            reading: String,
            level: String,
            plugged: Boolean,
        ): Bitmap {
            val theme = p.readThemePrefs()
            val cs = scheme(context, theme, sig)
            val heroBacklight = p.getBoolean("heroBacklight", true)
            val showLevel = p.getBoolean("showChargeLevel", true)

            // Portrait size: the launcher reports min width and max height for it.
            val wDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)?.takeIf { it > 0 } ?: DEFAULT_W_DP
            val hDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)?.takeIf { it > 0 } ?: DEFAULT_H_DP
            val metrics = context.resources.displayMetrics
            val d = min(metrics.density, MAX_SIDE_PX / max(wDp, hDp))
            // sp resolved the way Compose does (non-linear font scaling on API 34+), then moved to
            // the bitmap's own density, which the size cap may have lowered.
            val spRatio = d / metrics.density
            fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, metrics) * spRatio
            val w = (wDp * d).toInt().coerceAtLeast(1)
            val h = (hDp * d).toInt().coerceAtLeast(1)

            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            val background = cs.background.toArgb()
            val primary = cs.primary.toArgb()
            val onSurface = cs.onSurface.toArgb()
            val isOled = theme.mode == "oled"
            val isLight = ColorUtils.calculateLuminance(background) > 0.5

            // The card shape: cardShapeSingle(radius = 40.dp), which Card Spacing shifts like every
            // outer radius, and never rounder than a short widget can hold.
            val radiusDp = (40f + theme.cardSpacing.outerShift.value).coerceAtLeast(0f)
            val radius = min(radiusDp * d, min(w, h) / 2f)
            val cardRect = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val clip = Path().apply { addRoundRect(cardRect, radius, radius, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)

            // 1. What the in-app card sits on: the screen background. Outline-only cards fade it
            // to a faint tint so the wallpaper shows through the card, as only the hairline
            // marks the card's edge there...
            val bgAlpha = if (theme.outlineOnlyCards) OUTLINE_BG_ALPHA else 1f
            paint.color = ColorUtils.setAlphaComponent(background, (bgAlpha * 255).roundToInt())
            canvas.drawRect(cardRect, paint)

            // ...with home's grain over it, which every theme but OLED has, faded alike.
            if (!isOled) {
                paint.color = 0xFF000000.toInt()
                paint.shader = BitmapShader(grainTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                paint.alpha = (homeGrainAlpha * bgAlpha).roundToInt()
                canvas.drawRect(cardRect, paint)
                paint.shader = null
                paint.alpha = 255
            }

            // 2. A still frame of the hero backlight (MainScreen's glow canvas with every phase at
            // rest and breathe halfway), under the card's translucent fill just as in the app.
            if (heroBacklight) {
                val glowScale = when {
                    isLight -> 0.40f
                    isOled -> 0.35f
                    else -> 1.0f
                }
                drawGlow(canvas, w.toFloat(), h.toFloat(), primary, glowScale, d)
            }

            // 3. The card itself: surfaceContainerHigh at 45%. Outline-only cards have no fill at
            // all - BeamCard makes the container transparent - just the hairline below.
            if (!theme.outlineOnlyCards) {
                paint.color = ColorUtils.setAlphaComponent(
                    cs.surfaceContainerHigh.toArgb(),
                    (0.45f * 255).toInt(),
                )
                canvas.drawRect(cardRect, paint)
            }
            canvas.restore()

            // 4. Outline-only cards get BeamCard's 0.5dp outline instead.
            if (theme.outlineOnlyCards) {
                val stroke = 0.5f * d
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = stroke
                paint.color = cs.outline.toArgb()
                val inset = RectF(cardRect).apply { inset(stroke / 2f, stroke / 2f) }
                canvas.drawRoundRect(inset, radius, radius, paint)
                paint.style = Paint.Style.FILL
            }

            // ---- Content: HeroCard's own layout, in its own dp and sp. ----
            // Column: 24dp sides, 8dp top, 28dp bottom with the charge level (8dp without).
            // Number: a Box with 32/20dp padding around a displayLarge line (64sp in a 68sp
            // line, -0.25sp tracking). Then 4dp, the 5dp bar, 14dp, and the bolt + labelMedium
            // row (12sp in a 16sp line, 0.5sp tracking).
            val font = BeamFont.forKey(theme.fontFamily)
            val numberWeight = heroWeightFor(theme.fontFamily, heroRestWeight, 0f)
            val numberFace = font?.typeface(context, numberWeight)
                ?: Typeface.create(Typeface.DEFAULT, numberWeight, false)
            // labelMedium is Medium, plus the system "Bold text" bump the typography adds.
            val adjust = if (Build.VERSION.SDK_INT >= 31) {
                context.resources.configuration.fontWeightAdjustment
                    .takeIf { it != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED } ?: 0
            } else 0
            val labelWeight = font?.clampWeight(500 + adjust) ?: (500 + adjust).coerceIn(1, 1000)
            val labelFace = font?.typeface(context, labelWeight)
                ?: Typeface.create(Typeface.DEFAULT, labelWeight, false)

            val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = numberFace
                color = onSurface
                textSize = sp(64f)
                letterSpacing = -0.25f / 64f
            }
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = labelFace
                color = ColorUtils.setAlphaComponent(onSurface, (0.6f * 255).toInt())
                textSize = sp(12f)
                letterSpacing = 0.5f / 12f
            }

            // The hero at its native size, then one uniform scale-down if the widget is too short
            // for the stack or too narrow for the number - never up, so it never outgrows the
            // hero, and gaps shrink with the text instead of collapsing around it.
            val rowH0 = max(14f * d, sp(16f))
            val stackH0 = (8f + 20f) * d + sp(68f) + 20f * d +
                if (showLevel) (4f + 5f + 14f) * d + rowH0 + 28f * d else 8f * d
            val numberW0 = numberPaint.measureText(reading)
            val s = minOf(
                1f,
                h / stackH0,
                if (numberW0 > 0f) (w - 48f * d) / numberW0 else 1f,
            ).coerceAtLeast(0.1f)
            fun dp(v: Float) = v * d * s
            numberPaint.textSize *= s
            labelPaint.textSize *= s
            val numberLine = sp(68f) * s
            val labelLine = sp(16f) * s
            val rowH = rowH0 * s

            // Compose centres the font's ascent..descent inside a line taller or shorter than it
            // (LineHeightStyle Center, no font padding); the baseline lands where this says.
            fun baselineIn(lineTop: Float, line: Float, paint: Paint): Float {
                val fm = paint.fontMetrics
                return lineTop + (line - fm.ascent - fm.descent) / 2f
            }

            val cx = w / 2f
            var y = (h - stackH0 * s) / 2f + dp(8f + 20f)
            canvas.drawText(
                reading,
                cx - numberPaint.measureText(reading) / 2f,
                baselineIn(y, numberLine, numberPaint),
                numberPaint,
            )
            y += numberLine + dp(20f)

            if (showLevel) {
                // The charge bar: 55% of the column's width, round caps.
                y += dp(4f)
                val barH = dp(5f)
                val barW = (w - dp(48f)) * 0.55f
                val half = barH / 2f
                val left = cx - barW / 2f
                val right = cx + barW / 2f
                val barY = y + half
                val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = barH
                    strokeCap = Paint.Cap.ROUND
                }
                bar.color = ColorUtils.setAlphaComponent(primary, (0.18f * 255).toInt())
                canvas.drawLine(left + half, barY, right - half, barY, bar)
                val progress = level.removeSuffix("%").toFloatOrNull()?.div(100f)?.coerceIn(0f, 1f) ?: 0f
                if (progress > 0f) {
                    bar.color = primary
                    canvas.drawLine(left + half, barY, left + half + (barW - barH) * progress, barY, bar)
                }
                y += barH + dp(14f)

                // The bolt (while plugged) and the level: one centred row, both vertically
                // centred in it as Row(CenterVertically) does.
                val bolt = if (plugged) ContextCompat.getDrawable(context, R.drawable.ico_lightning)?.mutate() else null
                val boltSize = dp(14f)
                val boltGap = dp(2f)
                val textW = labelPaint.measureText(level)
                val rowW = textW + if (bolt != null) boltSize + boltGap else 0f
                var x = cx - rowW / 2f
                val rowMid = y + rowH / 2f
                if (bolt != null) {
                    bolt.setTint(primary)
                    bolt.setBounds(
                        x.roundToInt(),
                        (rowMid - boltSize / 2f).roundToInt(),
                        (x + boltSize).roundToInt(),
                        (rowMid + boltSize / 2f).roundToInt(),
                    )
                    bolt.draw(canvas)
                    x += boltSize + boltGap
                }
                canvas.drawText(level, x, baselineIn(rowMid - labelLine / 2f, labelLine, labelPaint), labelPaint)
            }

            return bitmap
        }

        /** MainScreen's hero glow at rest: halo, three metaball lobes and a core, all in primary. */
        private fun drawGlow(canvas: Canvas, w: Float, h: Float, primary: Int, gs: Float, d: Float) {
            val br = 0.5f
            val cx = w * 0.50f
            val cy = h * 0.50f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            fun blob(x: Float, y: Float, r: Float, alpha: Float) {
                if (r <= 0f) return
                val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
                paint.shader = RadialGradient(
                    x, y, r,
                    ColorUtils.setAlphaComponent(primary, a),
                    ColorUtils.setAlphaComponent(primary, 0),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(x, y, r, paint)
            }

            // The app blurs this layer by 40px on API 31+; widen each falloff to soften it alike.
            val soften = 1f + 20f * d / max(w, 1f)

            blob(cx, cy, w * 0.78f * (0.92f + 0.08f * br) * soften, (0.07f + 0.03f * br) * gs)

            // entry = (baseAngle, rFrac, alpha); the drifts are all zero at rest.
            val lobes = listOf(
                Triple(-0.35f, 0.40f, 0.13f),
                Triple(0.55f, 0.36f, 0.12f),
                Triple(0.05f, 0.42f, 0.14f),
            )
            for ((ang, rFrac, alpha) in lobes) {
                val ox = cx + w * 0.045f * cos(ang)
                val oy = cy + h * 0.045f * sin(ang)
                val r = w * rFrac * (0.85f + 0.15f * 0.5f) * soften
                blob(ox, oy, r, alpha * (0.80f + 0.20f * br) * gs)
            }

            blob(cx, cy, w * 0.16f * (0.85f + 0.15f * br) * soften, (0.24f + 0.10f * br) * gs)
            paint.shader = null
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != batteryDataResp) return
        val mgr = AppWidgetManager.getInstance(context)
        val ids = widgetIds(context, mgr)
        if (ids.isEmpty()) return

        val p = prefs(context)
        // Whichever reading the hero is set to show.
        val reading = intent.getStringExtra(p.heroUnit().extra) ?: return
        val level = intent.getStringExtra("chargeLevel") ?: PLACEHOLDER
        val plugged = intent.getBooleanExtra("plugged", false)
        val sigChanged = signature(context, p) != p.getString(SIG_KEY, null)
        val plugFlipped = plugged != p.getBoolean(PLUGGED_KEY, false)
        val textChanged = reading != p.getString(VALUE_KEY, null) || level != p.getString(LEVEL_KEY, null)
        if (!sigChanged && !plugFlipped && !textChanged) return
        if (!sigChanged && !plugFlipped) {
            val now = SystemClock.elapsedRealtime()
            val last = p.getLong(LAST_KEY, 0L)
            // A last stamp ahead of now is from before a reboot: treat it as long ago.
            if (last <= now && now - last < MIN_REDRAW_MS) return
        }
        p.edit()
            .putString(VALUE_KEY, reading)
            .putString(LEVEL_KEY, level)
            .putBoolean(PLUGGED_KEY, plugged)
            .apply()
        redraw(context, mgr, ids)
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        redraw(context, mgr, ids)
        context.sendBroadcast(Intent(batteryDataReq).setPackage(context.packageName))
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        mgr: AppWidgetManager,
        id: Int,
        newOptions: Bundle?,
    ) {
        redraw(context, mgr, intArrayOf(id))
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        if (prefs(context).getBoolean("notificationEnabled", true)) {
            try {
                context.startForegroundService(Intent(context, StatusService::class.java))
            } catch (_: Exception) {
            }
        }
        context.sendBroadcast(Intent(batteryDataReq).setPackage(context.packageName))
    }
}
