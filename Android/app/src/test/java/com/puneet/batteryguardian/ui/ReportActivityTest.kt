package com.puneet.batteryguardian.ui

import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.core.BatteryHistoryEntry
import com.puneet.batteryguardian.data.BatteryHistoryStore
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Proves the report screen inflates and fills itself in.
 *
 * The settings screen taught the lesson: a layout that compiles can still be dead
 * at runtime - a missing id, a wrong inflation. This drives the activity and reads
 * what it actually rendered.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ReportActivityTest {

    /**
     * Seeds readings in all three zones, so the above and below rows are not
     * trivially "0m" and the share arithmetic is actually exercised.
     */
    private fun seedAllZones() {
        val store = BatteryHistoryStore(ApplicationProvider.getApplicationContext())
        store.clear()
        val base = Instant.parse("2026-12-01T09:00:00Z")
        // above 80, inside 20..80, below 20, one reading apart each half hour
        listOf(95, 95, 50, 50, 10, 10).forEachIndexed { i, percent ->
            store.append(BatteryHistoryEntry(base.plusSeconds(i * 1800L), percent, false))
        }
    }

    @Test
    fun everyZoneHasItsOwnDuration() {
        seedAllZones()

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val texts = listOf(R.id.reportIdealLabel, R.id.reportAboveLabel, R.id.reportBelowLabel)
            .map { activity.findViewById<TextView>(it).text.toString() }

        // All three zones were visited, so none of the rows may report zero time.
        texts.forEach { text ->
            // The old check was !contains(": 0m"), and the label contains no ": "
            // at all - it could never fail. This asserts the real zero pattern.
            assertTrue("a zone that was visited reports no time: '$text'", !text.contains("0m · 0% of the time"))
        }
    }

    private fun seed(count: Int) {
        val store = BatteryHistoryStore(
            ApplicationProvider.getApplicationContext()
        )
        store.clear()
        val base = Instant.parse("2026-12-01T09:00:00Z")
        repeat(count) { i ->
            store.append(
                BatteryHistoryEntry(
                    utc = base.plusSeconds(i * 1800L),
                    percent = 80 - i,
                    isOnAcPower = false
                )
            )
        }
    }

    @Test
    fun everyBarSaysHowMuchTimeAndWhatShare() {
        seed(6)

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val labels = listOf(R.id.reportIdealLabel, R.id.reportAboveLabel, R.id.reportBelowLabel)
            .map { activity.findViewById<TextView>(it).text.toString() }

        // A regex, not contains("m"): "time" contains an "m", so the old assertion
        // passed even with the duration deleted.
        // Matches both "5h 10m · 62% of the time" and "0m · 0% of the time":
        // durations under an hour carry no hour part.
        val pattern = Regex("""(\d+h )?\d+m · \d+% of the time""")
        labels.forEach { text ->
            assertTrue("a bar's row does not say how long it was and what share: '$text'", pattern.containsMatchIn(text))
        }
    }

    @Test
    fun theLevelsAreExplainedAndSayWhereTheyComeFrom() {
        seed(6)

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val levels = activity.findViewById<TextView>(R.id.reportLevels).text.toString()
        assertTrue("the levels are never explained: '$levels'", levels.contains("ideal zone"))
        assertTrue("the screen does not say the levels are configurable: '$levels'", levels.contains("Settings"))
    }

    @Test
    fun theDaysAreReadableText() {
        seedAllZones()

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val days = activity.findViewById<LinearLayout>(R.id.reportDays)
        assertTrue("no day lines were rendered", days.childCount > 0)

        val first = (days.getChildAt(0) as TextView).text.toString()

        // The date prefix was the part that was wrong ("MON 1 dec"), and nothing
        // asserted it: three letters, the day number, three letters, then the dash.
        assertTrue(
            "a day line does not start with a date: '$first'",
            Regex("""^\p{L}{3} \d{1,2} \p{L}{3} — """).containsMatchIn(first),
        )
        assertTrue("a day line does not give the average: '$first'", first.contains("average"))
        assertTrue("a day line does not give the range: '$first'", first.contains("lowest"))
        assertTrue("a day line does not give the range: '$first'", first.contains("highest"))
        assertTrue("a day line carries no percentage: '$first'", first.contains("%"))
    }

    @Test
    fun theReportRendersItsSummary() {
        seed(6)

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val summary = activity.findViewById<TextView>(R.id.reportSummary)
        assertNotNull("reportSummary is missing from the layout", summary)
        assertTrue("the summary was never filled in: '${summary.text}'", summary.text.isNotBlank())
    }

    @Test
    fun thereIsOneLineForEachDayOfHistory() {
        seed(6)

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val days = activity.findViewById<LinearLayout>(R.id.reportDays)
        assertNotNull("reportDays is missing from the layout", days)
        // Six readings half an hour apart all fall on one day, so one line.
        assertEquals("one line per calendar day", 1, days.childCount)
    }

    @Test
    fun anEmptyHistoryStillRenders() {
        BatteryHistoryStore(ApplicationProvider.getApplicationContext()).clear()

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val summary = activity.findViewById<TextView>(R.id.reportSummary)
        assertTrue(
            "an empty history should say so: '${summary.text}'",
            summary.text.contains("No readings", ignoreCase = true)
        )
    }
}
