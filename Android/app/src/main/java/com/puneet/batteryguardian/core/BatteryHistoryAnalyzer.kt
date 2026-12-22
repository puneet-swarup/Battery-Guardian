package com.puneet.batteryguardian.core

import java.time.Duration
import java.time.LocalDate

/**
 * Aggregated statistics derived from a set of battery history entries.
 * Pure data object produced by [BatteryHistoryAnalyzer].
 */
data class BatteryHistoryStats(
    val totalEntries: Int = 0,
    val daysCovered: Int = 0,
    val averagePercent: Int = 0,
    val minPercent: Int = 0,
    val maxPercent: Int = 0,
    val timeAboveHighZone: Duration = Duration.ZERO,
    val timeBelowLowZone: Duration = Duration.ZERO,
    val timeInIdealZone: Duration = Duration.ZERO,
    val estimatedAnnualWearPercent: Double = 0.0,

    /** One entry per calendar day, oldest first. The report lists these as lines. */
    val days: List<DailyStat> = emptyList(),

    /**
     * Percent lost per hour while on battery, over the recent readings only. Null
     * when the battery was not discharging - a phone on charge has no drain rate,
     * and an invented one is worse than none.
     */
    val drainRatePerHour: Double? = null,

    /**
     * How long until the low threshold is reached at that rate. Null when
     * charging, when the rate is unknown, or when the battery is already low.
     */
    val estimatedTimeToEmpty: Duration? = null
)

/** One calendar day of readings. */
data class DailyStat(
    val date: java.time.LocalDate,
    val averagePercent: Int,
    val minPercent: Int,
    val maxPercent: Int,
    val entryCount: Int
)

/**
 * Turns a sequence of readings into summary statistics.
 *
 * The arithmetic is not here: it is the shared core's, the same code Windows runs.
 * This object maps our types to the core and back, which is why the two platforms
 * can no longer disagree about rounding or about how many days a history covers.
 */
object BatteryHistoryAnalyzer {

    /**
     * Analyse the given readings. Entries are sorted by timestamp internally.
     * The zone thresholds default to the ideal-window edges (e.g. 80/20).
     */
    fun analyze(
        entries: List<BatteryHistoryEntry>?,
        highZoneThreshold: Int = 80,
        lowZoneThreshold: Int = 20
    ): BatteryHistoryStats {
        val ordered = (entries ?: emptyList()).sortedBy { it.utc }
        if (ordered.isEmpty()) return BatteryHistoryStats()

        // The arithmetic is the shared core's, the same code Windows runs. This
        // function maps our types to it and back; it does not compute anything.
        val stats = BatteryCore.analyze(
            readings = ordered.map {
                BatteryCore.Reading(it.utc.toEpochMilli(), it.percent, it.isOnAcPower)
            },
            highZone = highZoneThreshold,
            lowZone = lowZoneThreshold,
        )

        return BatteryHistoryStats(
            totalEntries = stats.total,
            daysCovered = stats.days,
            averagePercent = stats.average,
            minPercent = stats.min,
            maxPercent = stats.max,
            timeAboveHighZone = Duration.ofSeconds(stats.aboveSeconds),
            timeBelowLowZone = Duration.ofSeconds(stats.belowSeconds),
            timeInIdealZone = Duration.ofSeconds(stats.idealSeconds),
            estimatedAnnualWearPercent = stats.annualWear,
            days = stats.daily.map { day ->
                DailyStat(
                    date = LocalDate.ofEpochDay(day.dayIndex),
                    averagePercent = day.average,
                    minPercent = day.min,
                    maxPercent = day.max,
                    entryCount = day.count,
                )
            },
            drainRatePerHour = stats.drainPerHour,
            estimatedTimeToEmpty = stats.timeToEmptySeconds?.let { Duration.ofSeconds(it) },
        )
    }
}
