package com.puneet.batteryguardian.core

import java.time.Duration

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

    /** One entry per calendar day, oldest first. The report draws a strip from these. */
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
 * Pure analytics over battery history. No I/O, no Android APIs, no timers — fully
 * unit testable. Single responsibility: turn a sequence of readings into summary
 * statistics.
 *
 * Direct port of BatteryHistoryAnalyzer.cs from the Windows application.
 */
object BatteryHistoryAnalyzer {

    // Heuristic wear coefficients (% capacity lost per hour spent in each zone).
    private const val WEAR_PER_HOUR_ABOVE_HIGH = 0.0040
    private const val WEAR_PER_HOUR_BELOW_LOW = 0.0030

    // Drain is measured over the last few hours, not the whole history: what
    // happened last week says nothing about now.
    private val DRAIN_WINDOW: Duration = Duration.ofHours(6)

    // Two readings further apart than this were separated by a sleep or a
    // shutdown, so the gap is not a drain and must not be counted as one.
    private val MAX_READING_GAP: Duration = Duration.ofMinutes(90)

    /**
     * Analyse the given readings. Entries are sorted by timestamp internally.
     * The zone thresholds default to the ideal-window edges (e.g. 80/20).
     */
    fun analyze(
        entries: List<BatteryHistoryEntry>?,
        highZoneThreshold: Int = 80,
        lowZoneThreshold: Int = 20
    ): BatteryHistoryStats {
        val ordered = (entries ?: emptyList())
            .sortedBy { it.utc }

        if (ordered.isEmpty()) return BatteryHistoryStats()

        val min = ordered.minOf { it.percent }
        val max = ordered.maxOf { it.percent }
        val avg = Math.round(ordered.map { it.percent }.average()).toInt()

        var aboveMillis = 0L
        var belowMillis = 0L
        var idealMillis = 0L

        // Each entry (except the last) contributes the duration until the next
        // reading, classified by the percentage observed at that entry.
        for (i in 0 until ordered.size - 1) {
            val current = ordered[i]
            val next = ordered[i + 1]
            val spanMillis = Duration.between(current.utc, next.utc).toMillis().coerceAtLeast(0L)

            when {
                current.percent > highZoneThreshold -> aboveMillis += spanMillis
                current.percent < lowZoneThreshold -> belowMillis += spanMillis
                else -> idealMillis += spanMillis
            }
        }

        // Per calendar day, oldest first. UTC is what the entries record, so that
        // is what a "day" means here - the report says so rather than pretending
        // to know the user's time zone.
        val daily = ordered
            .groupBy { it.utc.atZone(java.time.ZoneOffset.UTC).toLocalDate() }
            .toSortedMap()
            .map { (date, group) ->
                DailyStat(
                    date = date,
                    averagePercent = Math.round(group.map { it.percent }.average()).toInt(),
                    minPercent = group.minOf { it.percent },
                    maxPercent = group.maxOf { it.percent },
                    entryCount = group.size
                )
            }

        // Drain rate over the last few hours of discharging readings only.
        var drainPerHour: Double? = null
        var timeToEmpty: Duration? = null

        val windowStart = ordered.last().utc.minus(DRAIN_WINDOW)
        val recent = ordered.filter { !it.utc.isBefore(windowStart) }

        var drop = 0.0
        var hours = 0.0
        for (i in 0 until recent.size - 1) {
            val current = recent[i]
            val next = recent[i + 1]
            if (current.isOnAcPower) continue                 // plugged in: not a drain
            if (next.percent >= current.percent) continue      // not falling

            val span = Duration.between(current.utc, next.utc)
            if (span.isZero || span.isNegative || span > MAX_READING_GAP) continue // a sleep gap

            drop += (current.percent - next.percent).toDouble()
            hours += span.toMillis() / 3_600_000.0
        }

        if (hours > 0.0 && drop > 0.0) {
            drainPerHour = Math.round((drop / hours) * 100.0) / 100.0

            val last = ordered.last()
            if (!last.isOnAcPower && drainPerHour!! > 0.0 && last.percent > lowZoneThreshold) {
                val remaining = (last.percent - lowZoneThreshold).toDouble()
                timeToEmpty = Duration.ofMillis((remaining / drainPerHour!! * 3_600_000.0).toLong())
            }
        }

        // toDays() truncates, so ceil() of it was a no-op: a 1.6-day history became
        // "1 day" here and "2 days" on Windows, and the annual wear is scaled by it.
        // Measured in fractional days and rounded up, which is what the Windows
        // analyser does.
        val totalSpanDays =
            Duration.between(ordered.first().utc, ordered.last().utc).toMillis() / 86_400_000.0
        val days = maxOf(1, Math.ceil(totalSpanDays).toInt())

        val aboveHours = aboveMillis / 3_600_000.0
        val belowHours = belowMillis / 3_600_000.0
        val wear = aboveHours * WEAR_PER_HOUR_ABOVE_HIGH + belowHours * WEAR_PER_HOUR_BELOW_LOW
        val annualWear = wear * (365.0 / days)

        return BatteryHistoryStats(
            totalEntries = ordered.size,
            daysCovered = days,
            averagePercent = avg,
            minPercent = min,
            maxPercent = max,
            timeAboveHighZone = Duration.ofMillis(aboveMillis),
            timeBelowLowZone = Duration.ofMillis(belowMillis),
            timeInIdealZone = Duration.ofMillis(idealMillis),
            estimatedAnnualWearPercent = Math.round(annualWear * 100.0) / 100.0,
            days = daily,
            drainRatePerHour = drainPerHour,
            estimatedTimeToEmpty = timeToEmpty
        )
    }
}
