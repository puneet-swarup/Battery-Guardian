package com.puneet.batteryguardian.core

import com.puneet.batteryguardian.domain.signals.BatteryBand
import com.puneet.batteryguardian.domain.signals.ThresholdMonitor
import com.puneet.batteryguardian.domain.signals.ThresholdPair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.puneet.batteryguardian.data.Settings

/**
 * Unit tests for the pure alert logic. Ported from BatteryAlertEvaluatorTests.cs
 * and extended with edge-case coverage.
 */
class AlertEvaluatorTest {

    /** The band the monitor would produce for this reading. */
    private fun band(percent: Int, high: Int = 95, low: Int = 15) =
        ThresholdMonitor.evaluate(percent, true, ThresholdPair(high, low), BatteryBand.UNKNOWN).band

    @Test
    fun `high alert fires when plugged in at or above threshold`() {
        val state = AlertEvaluator.evaluate(96, band(96, 95, 15), isOnAcPower = true)
        assertTrue(state.highAlertShouldBeActive)
        assertFalse(state.lowAlertShouldBeActive)
        assertTrue(state.highAlertMessage.contains("96%"))
    }

    @Test
    fun `high alert fires exactly at threshold`() {
        val state = AlertEvaluator.evaluate(95, band(95, 95, 15), isOnAcPower = true)
        assertTrue(state.highAlertShouldBeActive)
    }

    @Test
    fun `high alert does not fire below threshold`() {
        val state = AlertEvaluator.evaluate(94, band(94, 95, 15), isOnAcPower = true)
        assertFalse(state.highAlertShouldBeActive)
    }

    @Test
    fun `high alert does not fire when on battery`() {
        val state = AlertEvaluator.evaluate(99, band(99, 95, 15), isOnAcPower = false)
        assertFalse(state.highAlertShouldBeActive)
    }

    @Test
    fun `low alert fires when on battery at or below threshold`() {
        val state = AlertEvaluator.evaluate(14, band(14, 95, 15), isOnAcPower = false)
        assertFalse(state.highAlertShouldBeActive)
        assertTrue(state.lowAlertShouldBeActive)
        assertTrue(state.lowAlertMessage.contains("14%"))
    }

    @Test
    fun `low alert fires exactly at threshold`() {
        val state = AlertEvaluator.evaluate(15, band(15, 95, 15), isOnAcPower = false)
        assertTrue(state.lowAlertShouldBeActive)
    }

    @Test
    fun `low alert does not fire above threshold`() {
        val state = AlertEvaluator.evaluate(16, band(16, 95, 15), isOnAcPower = false)
        assertFalse(state.lowAlertShouldBeActive)
    }

    @Test
    fun `low alert does not fire when plugged in`() {
        val state = AlertEvaluator.evaluate(5, band(5, 95, 15), isOnAcPower = true)
        assertFalse(state.lowAlertShouldBeActive)
    }

    @Test
    fun `no alert in the safe middle band`() {
        val state = AlertEvaluator.evaluate(50, band(50, 95, 15), isOnAcPower = false)
        assertFalse(state.anyActive)
        assertEquals("", state.activeMessage)
    }

    @Test
    fun `active message prefers high alert when both somehow active`() {
        // Constructed edge case: high takes precedence in activeMessage.
        val state = AlertState(
            highAlertShouldBeActive = true,
            lowAlertShouldBeActive = true,
            highAlertMessage = "HIGH",
            lowAlertMessage = "LOW"
        )
        assertEquals("HIGH", state.activeMessage)
    }

    // ---- Additional edge-case coverage ----

    @Test
    fun `the settings the app ships with use the documented thresholds`() {
        // The previous version of this test asserted 95/15 against a helper it had
        // supplied itself, so deleting the constants changed nothing. These are the
        // defaults a fresh install actually gets.
        val fresh = Settings()
        assertEquals(95, fresh.highBatteryThreshold)
        assertEquals(15, fresh.lowBatteryThreshold)
    }

    @Test
    fun `a fresh install alerts at the high level when charging`() {
        val fresh = Settings()
        val atDefaultHigh = AlertEvaluator.evaluate(
            fresh.highBatteryThreshold,
            band(fresh.highBatteryThreshold),
            isOnAcPower = true
        )
        assertTrue(
            "a reading at the shipped high threshold must alert",
            atDefaultHigh.highAlertShouldBeActive
        )
    }

    @Test
    fun `a fresh install alerts at the low level on battery`() {
        val fresh = Settings()
        val atDefaultLow = AlertEvaluator.evaluate(
            fresh.lowBatteryThreshold,
            band(fresh.lowBatteryThreshold),
            isOnAcPower = false
        )
        assertTrue(
            "a reading at the shipped low threshold must alert",
            atDefaultLow.lowAlertShouldBeActive
        )
    }

    @Test
    fun `a reading between the thresholds is quiet`() {
        assertFalse(AlertEvaluator.evaluate(50, band(50), isOnAcPower = false).anyActive)
    }

    @Test
    fun `zero percent on battery fires low alert`() {
        val state = AlertEvaluator.evaluate(0, band(0), isOnAcPower = false)
        assertTrue(state.lowAlertShouldBeActive)
        assertTrue(state.lowAlertMessage.contains("0%"))
    }

    @Test
    fun `one hundred percent plugged in fires high alert`() {
        val state = AlertEvaluator.evaluate(100, band(100), isOnAcPower = true)
        assertTrue(state.highAlertShouldBeActive)
        assertTrue(state.highAlertMessage.contains("100%"))
    }

    @Test
    fun `an unusable pair fires nothing`() {
        // high == low cannot be configured - the settings screen rejects it - and
        // the monitor reports the reading as unknown rather than guessing which
        // alert should win. Silence is the safe answer for a broken configuration.
        val plugged = AlertEvaluator.evaluate(50, band(50, 50, 50), isOnAcPower = true)
        assertFalse(plugged.highAlertShouldBeActive)
        assertFalse(plugged.lowAlertShouldBeActive)

        val unplugged = AlertEvaluator.evaluate(50, band(50, 50, 50), isOnAcPower = false)
        assertFalse(unplugged.highAlertShouldBeActive)
        assertFalse(unplugged.lowAlertShouldBeActive)
    }

    @Test
    fun `inactive branches produce empty messages`() {
        val state = AlertEvaluator.evaluate(50, band(50), isOnAcPower = false)
        assertEquals("", state.highAlertMessage)
        assertEquals("", state.lowAlertMessage)
    }

    @Test
    fun `high alert message contains actionable guidance`() {
        val state = AlertEvaluator.evaluate(97, band(97), isOnAcPower = true)
        assertTrue(state.highAlertMessage.contains("unplugging", ignoreCase = true))
    }

    @Test
    fun `low alert message contains actionable guidance`() {
        val state = AlertEvaluator.evaluate(5, band(5), isOnAcPower = false)
        assertTrue(state.lowAlertMessage.contains("connect", ignoreCase = true))
    }

    @Test
    fun `thresholds are configurable independently`() {
        // A low threshold that is high up the range.
        val state = AlertEvaluator.evaluate(40, band(40, 90, 45), isOnAcPower = false)
        assertTrue(state.lowAlertShouldBeActive)
    }
}
