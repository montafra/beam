package montafra.beam.ui

import android.content.SharedPreferences
import androidx.annotation.StringRes
import montafra.beam.BatteryData
import montafra.beam.R

/**
 * What the home hero card shows, picked in Home settings; the hero widget follows it too. [key] is
 * what the `heroUnit` preference stores, the same keys as the notification icon's
 * `notificationIndicator`, so it must never change. [extra] is the batteryDataResp extra that
 * carries the reading, unit included. Listed in the order of home's metric cards.
 */
enum class HeroUnit(val key: String, @StringRes val labelRes: Int, val extra: String) {
    Power("W", R.string.power, "power"),
    Current("A", R.string.current, "current"),
    Voltage("V", R.string.voltage, "voltage"),
    Temperature("C", R.string.temperature, "temperature"),
    EnergyWh("Wh", R.string.energy, "energyWh"),
    EnergyAh("Ah", R.string.energy, "energyAh"),
    Level("%", R.string.chargeLevel, "chargeLevel");

    /** The unit as shown; temperature's follows the Fahrenheit workaround. */
    fun symbol(fahrenheit: Boolean): String = when (this) {
        Temperature -> if (fahrenheit) "°F" else "°C"
        else -> key
    }

    /** This unit's reading in [data], as the service formatted it, unit included. */
    fun reading(data: BatteryData): String = when (this) {
        Power -> data.power
        Current -> data.current
        Voltage -> data.voltage
        Temperature -> data.temperature
        EnergyWh -> data.energyWh
        EnergyAh -> data.energyAh
        Level -> data.chargeLevel
    }

    /**
     * [reading] as the hero draws it: the number, and the unit beside it. The unit is taken from
     * the reading itself, so a °C/°F switch can never pair one unit with the other's number.
     */
    fun split(reading: String): Pair<String, String> {
        val unit = symbol(fahrenheit = reading.endsWith("°F"))
        return reading.removeSuffix(unit) to unit
    }

    companion object {
        /** Anything unset or no longer recognised means power, the hero's original reading. */
        fun forKey(key: String?): HeroUnit = entries.firstOrNull { it.key == key } ?: Power
    }
}

fun SharedPreferences.heroUnit(): HeroUnit = HeroUnit.forKey(getString("heroUnit", null))
