package com.puneet.batteryguardian.ui

import com.puneet.batteryguardian.domain.signals.ThresholdPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gap the settings screen must enforce.
 *
 * The engine refuses a pair closer than [ThresholdPair.MINIMUM_GAP] and reports
 * Unknown, which turns alerting and plug control off without telling anyone. The
 * screen used to allow exactly that, so the rule is pinned here rather than left to
 * the two implementations to remember.
 */
class ThresholdValidationTest {

    private fun accepts(high: Int, low: Int): Boolean =
        ThresholdPair(high = high, low = low).validationError() == null

    @Test
    fun theDefaultPairIsUsable() {
        assertNull(ThresholdPair.DEFAULT.validationError())
    }

    @Test
    fun aPairExactlyAtTheMinimumGapIsUsable() {
        assertEquals(5, ThresholdPair.MINIMUM_GAP)
        assertTrue(accepts(95, 90))
    }

    @Test
    fun aPairOneShortOfTheGapIsRefused() {
        assertNotNull("94/90 is 4 apart and must be refused", ThresholdPair(94, 90).validationError())
    }

    @Test
    fun thePairTheBugReportUsedIsRefused() {
        // 95/93 is what the settings screen accepted and the engine could not use.
        assertNotNull(ThresholdPair(95, 93).validationError())
    }

    @Test
    fun anInvertedOrEqualPairIsRefused() {
        assertNotNull(ThresholdPair(20, 90).validationError())
        assertNotNull(ThresholdPair(50, 50).validationError())
    }

    @Test
    fun thresholdsOutsideZeroToHundredAreRefused() {
        assertNotNull(ThresholdPair(120, 20).validationError())
        assertNotNull(ThresholdPair(80, -5).validationError())
    }

    @Test
    fun aUsablePairProducesNoErrorAndAnUnusableOneNamesTheReason() {
        assertNull(ThresholdPair(80, 20).validationError())
        val error = ThresholdPair(80, 78).validationError()
        assertNotNull(error)
        assertTrue("the message should mention the gap: $error", error!!.contains("5"))
    }
}
