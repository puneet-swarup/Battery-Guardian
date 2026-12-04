package com.puneet.batteryguardian.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive unit tests for the pure [AlertState] data object, covering every
 * branch of [AlertState.anyActive] and [AlertState.activeAlertRes].
 */
class AlertStateTest {

    private fun state(high: Boolean, low: Boolean) = AlertState(
        highAlertShouldBeActive = high,
        lowAlertShouldBeActive = low,
        highAlertRes = HIGH_RES,
        lowAlertRes = LOW_RES,
        batteryPercent = 50
    )

    private companion object {
        const val HIGH_RES = 101
        const val LOW_RES = 202
    }

    @Test
    fun `anyActive is false when no alerts are active`() {
        assertFalse(state(high = false, low = false).anyActive)
    }

    @Test
    fun `anyActive is true when only high is active`() {
        assertTrue(state(high = true, low = false).anyActive)
    }

    @Test
    fun `anyActive is true when only low is active`() {
        assertTrue(state(high = true, low = true).anyActive)
    }

    @Test
    fun `activeAlertRes is zero when nothing is active`() {
        assertEquals(0, state(high = false, low = false).activeAlertRes)
    }

    @Test
    fun `activeAlertRes returns high message when only high is active`() {
        assertEquals(HIGH_RES, state(high = true, low = false).activeAlertRes)
    }

    @Test
    fun `activeAlertRes returns low message when only low is active`() {
        assertEquals(LOW_RES, state(high = false, low = true).activeAlertRes)
    }

    @Test
    fun `activeAlertRes prefers high when both are active`() {
        assertEquals(HIGH_RES, state(high = true, low = true).activeAlertRes)
    }

    @Test
    fun `data class equality and copy work as expected`() {
        val a = state(high = true, low = false)
        val b = a.copy()
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertFalse(a == a.copy(lowAlertShouldBeActive = true))
    }
}
