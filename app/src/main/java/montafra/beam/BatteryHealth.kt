package montafra.beam

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build

/**
 * The battery's long-term condition, for the statistics page's health card. Every field is null
 * when the device does not report it, and the card leaves that row out.
 */
data class BatteryHealthInfo(
    /** One of the BatteryManager.BATTERY_HEALTH_* constants. */
    val health: Int? = null,
    val technology: String? = null,
    /** Android 14+ only. */
    val cycleCount: Int? = null,
    /** Full-charge capacity extrapolated from the fuel gauge: charge counter / level. */
    val estimatedCapacityMah: Double? = null,
    val designCapacityMah: Double? = null,
) {
    val capacityPercent: Double?
        get() {
            val est = estimatedCapacityMah ?: return null
            val design = designCapacityMah ?: return null
            return (est / design * 100.0).takeIf { it in 30.0..130.0 }
        }
}

/**
 * Reads [BatteryHealthInfo] from the sticky battery broadcast and BatteryManager. Unlike the live
 * metrics, none of this depends on the current-scalar workarounds, so the UI process reads it
 * directly rather than going through StatusService.
 */
fun readBatteryHealth(context: Context): BatteryHealthInfo {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val mgr = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager

    val health = intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
        ?.takeIf { it > 0 && it != BatteryManager.BATTERY_HEALTH_UNKNOWN }
    val technology = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.trim()?.takeIf { it.isNotEmpty() }
    val cycles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        intent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
    } else null

    val level = intent?.let {
        val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (l >= 0 && s > 0) l.toDouble() / s else null
    }
    val counterUah = mgr.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        .takeIf { it > 0 && it != Long.MIN_VALUE }
    // Below ~10% the extrapolation magnifies the counter's rounding too much to mean anything.
    // A device reporting the counter in mAh rather than µAh lands far below the plausible range
    // and is dropped here too, rather than shown as a 4 mAh battery.
    val estimated = if (counterUah != null && level != null && level >= 0.1) {
        (counterUah / 1000.0 / level).takeIf { it in PlausibleMah }
    } else null

    return BatteryHealthInfo(
        health = health,
        technology = technology,
        cycleCount = cycles,
        estimatedCapacityMah = estimated,
        designCapacityMah = designCapacityMah(context),
    )
}

private val PlausibleMah = 300.0..50_000.0

private var cachedDesignCapacity: Double? = null
private var designCapacityRead = false

/**
 * The rated capacity from the framework's power profile. There is no public API for it, so this
 * goes through the hidden PowerProfile class by reflection, best effort: anything that goes wrong,
 * or an implausible value (some ROMs ship the AOSP placeholder of 1000 mAh), means "unknown".
 */
private fun designCapacityMah(context: Context): Double? {
    if (designCapacityRead) return cachedDesignCapacity
    designCapacityRead = true
    cachedDesignCapacity = runCatching {
        val cls = Class.forName("com.android.internal.os.PowerProfile")
        val profile = cls.getConstructor(Context::class.java).newInstance(context.applicationContext)
        cls.getMethod("getBatteryCapacity").invoke(profile) as Double
    }.getOrNull()?.takeIf { it in PlausibleMah && it != 1000.0 }
    return cachedDesignCapacity
}
