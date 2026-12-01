package com.puneet.batteryguardian.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The report's two new numbers: a per-day summary and a drain rate. Both are easy
 * to get subtly wrong - a charging reading counted as drain, a sleep gap read as a
 * fast discharge - so they are pinned here.
 *
 * Mirror of BatteryReportStatsTests in the Windows application.
 */
class BatteryReportStatsTest {

    private val base: Instant = Instant.parse("2026-12-01T09:00:00Z")

    private fun at(hourOffset: Long, percent: Int, onAc: Boolean = false) =
        BatteryHistoryEntry(base.plus(Duration.ofHours(hourOffset)), percent, onAc)

    @Test
    fun readingsAreGroupedByCalendarDay() {
        val stats = BatteryHistoryAnalyzer.analyze(
            listOf(at(0, 80), at(2, 70), at(4, 60), at(24, 50), at(26, 40))
        )

        assertEquals(2, stats.days.size)
        assertEquals(LocalDate.of(2026, 12, 1), stats.days[0].date)
        assertEquals(70, stats.days[0].averagePercent)
        assertEquals(60, stats.days[0].minPercent)
        assertEquals(80, stats.days[0].maxPercent)
        assertEquals(3, stats.days[0].entryCount)
        assertEquals(2, stats.days[1].entryCount)
    }

    @Test
    fun daysAreOldestFirst() {
        val stats = BatteryHistoryAnalyzer.analyze(listOf(at(24, 50), at(0, 80)))
        assertTrue(stats.days[0].date < stats.days[1].date)
    }

    @Test
    fun drainRateIsPercentPerHourWhileOnBattery() {
        val stats = BatteryHistoryAnalyzer.analyze(listOf(at(0, 80), at(1, 70)))
        assertEquals(10.0, stats.drainRatePerHour!!, 0.001)
    }

    @Test
    fun chargingReadingsAreNotADrainRate() {
        val stats = BatteryHistoryAnalyzer.analyze(
            listOf(at(0, 80, onAc = true), at(1, 70, onAc = true))
        )

        assertNull(stats.drainRatePerHour)
        assertNull(stats.estimatedTimeToEmpty)
    }

    @Test
    fun aSleepGapIsNotADrainRate() {
        val stats = BatteryHistoryAnalyzer.analyze(listOf(at(0, 80), at(5, 60)))
        assertNull(stats.drainRatePerHour)
    }

    @Test
    fun risingReadingsAreNotADrainRate() {
        val stats = BatteryHistoryAnalyzer.analyze(listOf(at(0, 60), at(1, 70)))
        assertNull(stats.drainRatePerHour)
    }

    @Test
    fun timeToEmptyUsesTheLowThreshold() {
        // 40% now, 10%/hour, low threshold 20% -> two hours.
        val stats = BatteryHistoryAnalyzer.analyze(
            listOf(at(0, 50), at(1, 40)), lowZoneThreshold = 20
        )

        assertEquals(Duration.ofHours(2), stats.estimatedTimeToEmpty)
    }

    @Test
    fun timeToEmptyIsNullWhenAlreadyAtOrBelowTheThreshold() {
        val stats = BatteryHistoryAnalyzer.analyze(
            listOf(at(0, 30), at(1, 20)), lowZoneThreshold = 20
        )

        assertNull(stats.estimatedTimeToEmpty)
    }

    @Test
    fun timeToEmptyIsNullWhileCharging() {
        val stats = BatteryHistoryAnalyzer.analyze(
            listOf(at(0, 80), at(1, 70), at(2, 72, onAc = true))
        )

        assertNotNull(stats.drainRatePerHour)
        assertNull(stats.estimatedTimeToEmpty)
    }

    @Test
    fun anEmptyHistoryProducesNoDaysAndNoRate() {
        val stats = BatteryHistoryAnalyzer.analyze(emptyList())

        assertTrue(stats.days.isEmpty())
        assertNull(stats.drainRatePerHour)
        assertNull(stats.estimatedTimeToEmpty)
    }
}
