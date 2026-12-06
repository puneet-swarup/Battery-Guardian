package com.puneet.batteryguardian.domain.smartplug

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A snooze means "stop telling me, keep protecting me". That promise is only
 * worth anything if a failed switch is still reported, once, without shouting.
 */
class SmartPlugFailurePolicyTest {

    @Test
    fun reportsAFailureThatHappenedDuringASnooze() {
        assertTrue(SmartPlugFailurePolicy.shouldNotify("plug did not answer", snoozed = true, alreadyNotified = false))
    }

    @Test
    fun reportsEachOutageOnlyOnce() {
        assertFalse(SmartPlugFailurePolicy.shouldNotify("plug did not answer", snoozed = true, alreadyNotified = true))
    }

    @Test
    fun reportsAFailureOutsideASnooze() {
        // This is the ordinary case, and it used to be the silent one: the charger
        // stayed unswitched and nothing was said.
        assertTrue(SmartPlugFailurePolicy.shouldNotify("plug did not answer", snoozed = false, alreadyNotified = false))
    }

    @Test
    fun reportsAFailureInsideASnooze() {
        // A snooze means "stop the reminders", not "stop protecting me".
        assertTrue(SmartPlugFailurePolicy.shouldNotify("plug did not answer", snoozed = true, alreadyNotified = false))
    }

    @Test
    fun staysQuietWhenTheSwitchWorked() {
        assertFalse(SmartPlugFailurePolicy.shouldNotify(null, snoozed = true, alreadyNotified = false))
    }
}
