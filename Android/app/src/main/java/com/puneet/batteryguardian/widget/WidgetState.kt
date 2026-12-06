package com.puneet.batteryguardian.widget

import androidx.annotation.StringRes
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.battery.BatterySnapshot
import com.puneet.batteryguardian.core.BatteryHealth

/**
 * The display-ready strings for the home-screen widget, derived purely from a
 * [BatterySnapshot]. Keeping this mapping separate from the AppWidgetProvider
 * means the widget's presentation logic is unit-testable without the Android
 * widget framework.
 */
data class WidgetState(
    val levelText: String,
    /** Which status string to show; resolved by the provider in the user's language. */
    @get:StringRes
    val statusRes: Int,
    val healthText: String?
) {
    companion object {
        const val LEVEL_UNKNOWN = "--"

        /**
         * Builds the widget state from a snapshot. Unknown readings render as a
         * neutral placeholder rather than a misleading number.
         */
        fun from(snapshot: BatterySnapshot): WidgetState {
            val level = if (snapshot.percent in 0..100) "${snapshot.percent}%" else LEVEL_UNKNOWN

            val status = when {
                snapshot.isCharging || snapshot.isFull -> R.string.widget_charging
                else -> R.string.widget_not_charging
            }

            val healthText = snapshot.health?.let { reading ->
                val health = BatteryHealth.from(
                    reading.designCapacity ?: 0L,
                    reading.fullChargeCapacity ?: 0L
                )
                health?.let { "Health: ${it.healthPercent}%" }
            }

            return WidgetState(levelText = level, statusRes = status, healthText = healthText)
        }
    }
}
