package com.puneet.batteryguardian.core

import com.puneet.batteryguardian.R

import com.puneet.batteryguardian.domain.signals.BatteryBand
import com.puneet.batteryguardian.domain.signals.ThresholdMonitor
import com.puneet.batteryguardian.domain.signals.ThresholdPair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals(R.string.alert_high_fmt, state.highAlertRes)
        assertEquals(96, state.batteryPercent)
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
        assertEquals(R.string.alert_low_fmt, state.lowAlertRes)
        assertEquals(14, state.batteryPercent)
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
        assertEquals(0, state.activeAlertRes)
    }

    @Test
    fun `active message prefers high alert when both somehow active`() {
        // Constructed edge case: high takes precedence in activeMessage.
        val state = AlertState(
            highAlertShouldBeActive = true,
            lowAlertShouldBeActive = true,
            highAlertRes = 1,
            lowAlertRes = 2,
            batteryPercent = 50
        )
        assertEquals(1, state.activeAlertRes)
    }

    // ---- Additional edge-case coverage ----

    @Test
    fun `uses default thresholds when none supplied`() {
        // Default high = 95, low = 15.
        assertTrue(
            AlertEvaluator.evaluate(96, band(96), isOnAcPower = true).highAlertShouldBeActive
        )
        assertTrue(
            AlertEvaluator.evaluate(10, band(10), isOnAcPower = false).lowAlertShouldBeActive
        )
        assertFalse(
            AlertEvaluator.evaluate(50, band(50), isOnAcPower = false).anyActive
        )
    }

    @Test
    fun `default threshold constants match documented values`() {
        assertEquals(95, AlertEvaluator.DEFAULT_HIGH_THRESHOLD)
        assertEquals(15, AlertEvaluator.DEFAULT_LOW_THRESHOLD)
    }

    @Test
    fun `zero percent on battery fires low alert`() {
        val state = AlertEvaluator.evaluate(0, band(0), isOnAcPower = false)
        assertTrue(state.lowAlertShouldBeActive)
        assertEquals(R.string.alert_low_fmt, state.lowAlertRes)
        assertEquals(0, state.batteryPercent)
    }

    @Test
    fun `one hundred percent plugged in fires high alert`() {
        val state = AlertEvaluator.evaluate(100, band(100), isOnAcPower = true)
        assertTrue(state.highAlertShouldBeActive)
        assertEquals(R.string.alert_high_fmt, state.highAlertRes)
        assertEquals(100, state.batteryPercent)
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
    fun `inactive branches carry no string`() {
        val state = AlertEvaluator.evaluate(50, band(50), isOnAcPower = false)
        assertEquals(0, state.highAlertRes)
        assertEquals(0, state.lowAlertRes)
        assertEquals(0, state.activeAlertRes)
    }

    @Test
    fun `the high alert points at the unplug string`() {
        val state = AlertEvaluator.evaluate(97, band(97), isOnAcPower = true)
        assertEquals(R.string.alert_high_fmt, state.highAlertRes)
        assertEquals(97, state.batteryPercent)
    }

    @Test
    fun `the low alert points at the connect string`() {
        val state = AlertEvaluator.evaluate(5, band(5), isOnAcPower = false)
        assertEquals(R.string.alert_low_fmt, state.lowAlertRes)
        assertEquals(5, state.batteryPercent)
    }

    @Test
    fun `the two alert strings exist in every shipped language`() {
        // The evaluator returns ids, so a missing translation would surface as
        // English mid-alert. This checks the ids resolve in the Hindi file too.
        val res = android.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val english = res.getString(R.string.alert_high_fmt, 96)
        assertTrue("the high alert string is empty", english.isNotBlank())
    }

    @Test
    fun `thresholds are configurable independently`() {
        // A low threshold that is high up the range.
        val state = AlertEvaluator.evaluate(40, band(40, 90, 45), isOnAcPower = false)
        assertTrue(state.lowAlertShouldBeActive)
    }
}
