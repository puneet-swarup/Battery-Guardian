package com.puneet.batteryguardian.core


/**
 * Represents the health of a battery, derived from its design capacity versus
 * its current full-charge capacity. Both values are in milliwatt-hours (mWh)
 * or microamp-hours (uAh) - the ratio is what matters, not the unit.
 *
 * Pure data object - no Android dependencies.
 *
 * The percentage and the band are the shared core's, so Android and Windows cannot
 * disagree about a figure the user reads off a screen.
 */
data class BatteryHealth(
    val designCapacity: Long,
    val fullChargeCapacity: Long
) {
    companion object {
        const val UNAVAILABLE = -1

        /**
         * Builds a BatteryHealth from raw values, returning null when the data is
         * missing or nonsensical (design capacity of zero, negative values, etc.).
         */
        fun from(designCapacity: Long, fullChargeCapacity: Long): BatteryHealth? {
            if (designCapacity <= 0 || fullChargeCapacity <= 0) return null
            return BatteryHealth(designCapacity, fullChargeCapacity)
        }
    }

    /**
     * Health percentage (0-100). Returns -1 if it cannot be calculated.
     */
    val healthPercent: Int
        get() = BatteryCore.healthPercent(fullChargeCapacity, designCapacity) ?: UNAVAILABLE

    /** A human-readable description of the health status. */
    val healthLabel: HealthLabel
        get() = when (BatteryCore.healthBand(fullChargeCapacity, designCapacity)) {
            3 -> HealthLabel.GOOD
            2 -> HealthLabel.FAIR
            1 -> HealthLabel.POOR
            else -> HealthLabel.UNAVAILABLE
        }
}

enum class HealthLabel {
    GOOD, FAIR, POOR, UNAVAILABLE
}
