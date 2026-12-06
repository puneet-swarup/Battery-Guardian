package com.puneet.batteryguardian.data

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The mapping between the stored settings and the quiet-hours rule. If this drifts,
 * the app goes silent at the wrong time - or never.
 */
class SettingsQuietHoursProviderTest {

    private fun provider(settings: Settings) = SettingsQuietHoursProvider { settings }

    @Test
    fun theStoredMinutesBecomeLocalTimes() {
        val schedule = provider(
            Settings(quietHoursEnabled = true, quietHoursStartMinutes = 22 * 60, quietHoursEndMinutes = 7 * 60)
        ).getSchedule()

        assertTrue(schedule.enabled)
        assertEquals(LocalTime.of(22, 0), schedule.start)
        assertEquals(LocalTime.of(7, 0), schedule.end)
    }

    @Test
    fun aWindowAcrossMidnightSpansIt() {
        val schedule = provider(
            Settings(quietHoursEnabled = true, quietHoursStartMinutes = 22 * 60, quietHoursEndMinutes = 7 * 60)
        ).getSchedule()

        assertTrue("22:00 to 07:00 must be recognised as spanning midnight", schedule.spansMidnight)
    }

    @Test
    fun aDisabledScheduleIsNeverQuiet() {
        val schedule = provider(
            Settings(quietHoursEnabled = false, quietHoursStartMinutes = 0, quietHoursEndMinutes = 23 * 60)
        ).getSchedule()

        assertFalse(schedule.isQuietAt(LocalTime.NOON))
    }

    @Test
    fun midnightIsExpressedAsZeroMinutesNotTwentyFourHours() {
        val schedule = provider(
            Settings(quietHoursEnabled = true, quietHoursStartMinutes = 0, quietHoursEndMinutes = 6 * 60)
        ).getSchedule()

        assertEquals(LocalTime.MIDNIGHT, schedule.start)
    }

    @Test
    fun theProviderReadsTheLatestSettingsEachTime() {
        var current = Settings(quietHoursEnabled = true, quietHoursStartMinutes = 60, quietHoursEndMinutes = 120)
        val provider = SettingsQuietHoursProvider { current }

        assertEquals(LocalTime.of(1, 0), provider.getSchedule().start)

        current = current.copy(quietHoursStartMinutes = 180)
        assertEquals("the schedule must reflect the current settings", LocalTime.of(3, 0), provider.getSchedule().start)
    }
}
