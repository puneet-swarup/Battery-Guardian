package com.puneet.batteryguardian.ui

import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.core.BatteryHistoryEntry
import com.puneet.batteryguardian.data.BatteryHistoryStore
import java.time.Instant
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

        labels.forEach { text ->
            assertTrue("a bar's row does not say how long it was: '$text'", text.contains("m"))
            assertTrue("a bar's row does not say what share of the time it is: '$text'", text.contains("% of the time"))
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
    fun theThreeBarsAreDifferentlyColoured() {
        seed(6)

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val tints = listOf(R.id.reportIdealBar, R.id.reportAboveBar, R.id.reportBelowBar)
            .mapNotNull { activity.findViewById<android.widget.ProgressBar>(it).progressTintList?.defaultColor }

        assertTrue("the three bars are not distinguished by colour: $tints", tints.toSet().size >= 2)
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
    fun theReportDrawsAStripWhenThereIsHistory() {
        seed(6)

        val activity = Robolectric.buildActivity(ReportActivity::class.java).setup().get()

        val strip = activity.findViewById<LinearLayout>(R.id.reportStrip)
        assertNotNull("reportStrip is missing from the layout", strip)
        assertTrue("the seven-day strip is empty", strip.childCount > 0)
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
