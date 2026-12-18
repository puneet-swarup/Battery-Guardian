package com.puneet.batteryguardian.domain.signals

import com.puneet.batteryguardian.core.BatteryCore

/** Which side of a pair of levels a battery reading falls on. */
enum class BatteryBand {
    UNKNOWN,
    LOW,
    IN_BAND,
    HIGH;

    companion object
}

/**
 * A pair of levels, with the rule that they must be usable together. Alerts and
 * the smart plug each hold their own pair.
 */
data class ThresholdPair(
    val high: Int,
    val low: Int,
    /**
     * How far the battery must move back past a level before the band changes
     * again. Without it a reading that wobbles across the level - 95, 94, 96 -
     * re-fires the alert each time and makes the relay click.
     */
    val margin: Int = DEFAULT_MARGIN
) {

    /**
     * Null when the pair can be used, otherwise what is wrong with it.
     *
     * The rule is the core's (`bg_validate_thresholds`), so Android and Windows
     * refuse exactly the same pairs. The wording stays here because it is
     * user-facing text.
     */
    fun validationError(): String? = when (BatteryCore.validateThresholds(high, low, margin)) {
        ERROR_OUT_OF_RANGE -> "Thresholds must be within 0-100."
        ERROR_LOW_NOT_BELOW_HIGH -> "Low threshold must be below high threshold."
        ERROR_GAP_TOO_SMALL -> "Thresholds must be at least $MINIMUM_GAP points apart."
        ERROR_NEGATIVE_MARGIN -> "The margin cannot be negative."
        else -> null
    }

    companion object {
        const val MINIMUM_GAP = 5

        /** Codes returned by the core, matching `ValidationError::as_u8`. */
        private const val ERROR_OUT_OF_RANGE = 1
        private const val ERROR_LOW_NOT_BELOW_HIGH = 2
        private const val ERROR_GAP_TOO_SMALL = 3
        private const val ERROR_NEGATIVE_MARGIN = 4
        const val DEFAULT_MARGIN = 3
        val DEFAULT = ThresholdPair(95, 15)
    }
}

/**
 * What one reading means, and whether that meaning is new.
 *
 * Both halves are needed. [band] is a level - "at or above the high level right
 * now" - which is what a switch wants, because a switch must be correct even if
 * it missed the moment of crossing. [changed] is an edge - "this is the reading
 * that crossed" - which is what an alert wants, because an alert fires once and
 * not every thirty seconds.
 */
data class ThresholdSignal(
    val band: BatteryBand,
    val previous: BatteryBand,
    val changed: Boolean
) {
    val crossedHigh: Boolean get() = band == BatteryBand.HIGH && changed
    val crossedLow: Boolean get() = band == BatteryBand.LOW && changed
    val returnedToBand: Boolean get() = band == BatteryBand.IN_BAND && changed

    companion object {
        fun unknown(previous: BatteryBand) =
            ThresholdSignal(BatteryBand.UNKNOWN, previous, previous != BatteryBand.UNKNOWN)
    }
}

/**
 * Turns a battery reading into a [ThresholdSignal] for one pair of levels. Pure,
 * stateless, and the only place in the application that compares a battery
 * percentage with a threshold.
 */
object ThresholdMonitor {

    /**
     * Classifies one reading. [previous] is the band the caller saw last time,
     * which is what makes the change flag meaningful.
     *
     * The rule itself lives in the shared Rust core (`core/src/threshold.rs`), the
     * same code Windows runs, so the two platforms cannot drift apart again. This
     * function is the Kotlin face of it: it maps the enum and the pair across the
     * boundary and maps the answer back.
     */
    fun evaluate(
        batteryPercent: Int,
        readingUsable: Boolean,
        pair: ThresholdPair?,
        previous: BatteryBand
    ): ThresholdSignal {
        val signal = BatteryCore.evaluateThreshold(
            batteryPercent = batteryPercent,
            readingUsable = readingUsable,
            hasPair = pair != null,
            high = pair?.high ?: 0,
            low = pair?.low ?: 0,
            margin = pair?.margin ?: 0,
            previous = previous.toCore(),
        )

        return ThresholdSignal(
            band = BatteryBand.fromCore(signal.band),
            previous = BatteryBand.fromCore(signal.previous),
            changed = signal.changed,
        )
    }
}

/** The band as the core numbers it: 0 unknown, 1 low, 2 in band, 3 high. */
internal fun BatteryBand.toCore(): Int = when (this) {
    BatteryBand.UNKNOWN -> BatteryCore.BAND_UNKNOWN
    BatteryBand.LOW -> BatteryCore.BAND_LOW
    BatteryBand.IN_BAND -> BatteryCore.BAND_IN_BAND
    BatteryBand.HIGH -> BatteryCore.BAND_HIGH
}

internal fun BatteryBand.Companion.fromCore(value: Int): BatteryBand = when (value) {
    BatteryCore.BAND_LOW -> BatteryBand.LOW
    BatteryCore.BAND_IN_BAND -> BatteryBand.IN_BAND
    BatteryCore.BAND_HIGH -> BatteryBand.HIGH
    else -> BatteryBand.UNKNOWN
}
