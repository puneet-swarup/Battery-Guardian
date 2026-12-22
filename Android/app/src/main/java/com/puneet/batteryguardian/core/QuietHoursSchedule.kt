package com.puneet.batteryguardian.core

import com.puneet.batteryguardian.core.BatteryCore
import java.time.LocalTime

/**
 * A daily quiet-hours window in local time. Supports windows that span midnight
 * (e.g. 22:00 to 07:00). Immutable value object with no Android dependencies.
 *
 * The window test is the shared core's; this maps a LocalTime to minutes for it.
 */
data class QuietHoursSchedule(
    val enabled: Boolean,
    val start: LocalTime,
    val end: LocalTime
) {
    /** True if the window spans midnight (start is later than end). */
    val spansMidnight: Boolean
        get() = start > end

    /**
     * Determines whether [time] falls inside the quiet window. A disabled
     * schedule is never quiet.
     */
    init {
        // The core compares whole minutes. Truncating silently would widen the window
        // by up to 59.999 seconds, so a value this type cannot honour is refused.
        require(start.second == 0 && start.nano == 0 && end.second == 0 && end.nano == 0) {
            "Quiet hours are compared in whole minutes; this schedule has a seconds " +
                "component that would be silently dropped."
        }
    }

    fun isQuietAt(time: LocalTime): Boolean = BatteryCore.isQuietAt(
        enabled = enabled,
        startMinute = start.hour * 60 + start.minute,
        endMinute = end.hour * 60 + end.minute,
        minute = time.hour * 60 + time.minute,
    )

    companion object {
        val DISABLED = QuietHoursSchedule(
            enabled = false,
            start = LocalTime.MIDNIGHT,
            end = LocalTime.MIDNIGHT
        )
    }
}
