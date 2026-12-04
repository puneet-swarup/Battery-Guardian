package com.puneet.batteryguardian.core

import androidx.annotation.StringRes

/**
 * The desired state of alerts based on the current battery readings.
 * Pure data object - no Android dependencies, so it is trivially unit-testable.
 */
data class AlertState(
    val highAlertShouldBeActive: Boolean,
    val lowAlertShouldBeActive: Boolean,
    /** Which string to show; 0 when that alert is not active. */
    @StringRes val highAlertRes: Int,
    @StringRes val lowAlertRes: Int,
    /** The battery percentage the message should carry. */
    val batteryPercent: Int
) {
    /** True when any alert should currently be shown. */
    val anyActive: Boolean
        get() = highAlertShouldBeActive || lowAlertShouldBeActive

    /**
     * The string resource for whichever alert is active (high takes precedence),
     * or 0 when none is.
     *
     * This class deliberately carries an id rather than a sentence: it has no
     * Context, and building English here is how the alert - the one thing the user
     * actually reads and hears - stayed English in every language.
     */
    @get:StringRes
    val activeAlertRes: Int
        get() = when {
            highAlertShouldBeActive -> highAlertRes
            lowAlertShouldBeActive -> lowAlertRes
            else -> 0
        }
}
