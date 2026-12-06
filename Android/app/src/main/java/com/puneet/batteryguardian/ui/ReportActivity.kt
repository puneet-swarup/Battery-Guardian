package com.puneet.batteryguardian.ui

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.core.BatteryHistoryAnalyzer
import com.puneet.batteryguardian.core.BatteryHistoryStats
import com.puneet.batteryguardian.data.BatteryHistoryStore
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.SettingsRepository
import java.time.Duration

/**
 * The battery report: where the time went, what it is costing, and the last seven
 * days. Mirror of ReportWindow on Windows.
 *
 * Presentation only - every number comes from [BatteryHistoryAnalyzer], which is
 * where the arithmetic is tested.
 */
class ReportActivity : AppCompatActivity() {

    private val log by lazy { DiagnosticLog.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_report)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = "Battery report"

        findViewById<View>(R.id.reportClose).setOnClickListener { finish() }
        findViewById<View>(R.id.reportClear).setOnClickListener { confirmClearHistory() }

        render()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun render() {
        try {
            val settings = SettingsRepository(this).load()
            val stats = BatteryHistoryAnalyzer.analyze(
                BatteryHistoryStore(this).getAll(),
                highZoneThreshold = settings.idealZoneHighPercent,
                lowZoneThreshold = settings.idealZoneLowPercent
            )
            render(stats, settings.idealZoneLowPercent, settings.idealZoneHighPercent)
            findViewById<TextView>(R.id.reportLevels).text =
                "Levels: ideal zone $settings.idealZoneLowPercent–${settings.idealZoneHighPercent}% " +
                    "(from Settings). Above ${settings.idealZoneHighPercent}% the battery sits full; " +
                    "below ${settings.idealZoneLowPercent}% it is running out."
        } catch (t: Throwable) {
            log.writeException("ReportActivity.render", t)
            findViewById<TextView>(R.id.reportSummary).text = "The report could not be read."
        }
    }

    private fun render(stats: BatteryHistoryStats, lowZone: Int, highZone: Int) {
        val summary = findViewById<TextView>(R.id.reportSummary)
        val drain = findViewById<TextView>(R.id.reportDrain)
        val wear = findViewById<TextView>(R.id.reportWear)

        if (stats.totalEntries == 0) {
            summary.text = "No readings yet."
            drain.text = "Leave the app running and the report fills in over a day or two."
            findViewById<TextView>(R.id.reportIdealLabel).text = "In the ideal zone"
            findViewById<TextView>(R.id.reportAboveLabel).text = "Above $highZone%"
            findViewById<TextView>(R.id.reportBelowLabel).text = "Below $lowZone%"
            wear.text = ""
            findViewById<TextView>(R.id.reportLevels).text =
                "Levels: ideal zone $lowZone–$highZone% (from Settings). " +
                    "Once there are readings, each zone shows how much time went into it."
            return
        }

        val days = if (stats.daysCovered == 1) "day" else "days"
        summary.text = "${stats.totalEntries} readings over ${stats.daysCovered} $days · " +
            "average ${stats.averagePercent}% · range ${stats.minPercent}–${stats.maxPercent}%"

        val rate = stats.drainRatePerHour
        val left = stats.estimatedTimeToEmpty
        drain.text = if (rate != null) {
            "Draining about ${formatRate(rate)}% per hour" +
                if (left != null) ", so roughly ${formatDuration(left)} until $lowZone%." else "."
        } else {
            "No drain rate yet — the battery has not been discharging long enough to measure one."
        }

        val totalMillis = (stats.timeInIdealZone + stats.timeAboveHighZone + stats.timeBelowLowZone)
            .toMillis().toDouble()

        // Each row states the duration and the share of recorded time. There is no
        // bar: a length in pixels told the user nothing they could read.
        findViewById<TextView>(R.id.reportIdealLabel).text =
            "In the ideal zone ($lowZone–$highZone%)\n" +
                "${formatDuration(stats.timeInIdealZone)} · ${shareOf(stats.timeInIdealZone, totalMillis)} of the time"
        findViewById<TextView>(R.id.reportAboveLabel).text =
            "Above $highZone% — the battery is full and being held there\n" +
                "${formatDuration(stats.timeAboveHighZone)} · ${shareOf(stats.timeAboveHighZone, totalMillis)} of the time"
        findViewById<TextView>(R.id.reportBelowLabel).text =
            "Below $lowZone% — the battery is running out\n" +
                "${formatDuration(stats.timeBelowLowZone)} · ${shareOf(stats.timeBelowLowZone, totalMillis)} of the time"

        wear.text = if (stats.estimatedAnnualWearPercent > 0) {
            "At these habits, roughly ${formatWear(stats.estimatedAnnualWearPercent)}% of capacity " +
                "per year. A rough guide, not a measurement."
        } else {
            "No wear to report — the battery has stayed inside the ideal zone."
        }

        renderDays(stats)
    }

    /** "62%" of the recorded time, or "0%" when nothing was recorded. */
    private fun shareOf(span: Duration, totalMillis: Double): String {
        if (totalMillis <= 0 || span.isZero) return "0%"
        val share = Math.round(span.toMillis() / totalMillis * 100.0)
        return "$share%"
    }

    /**
     * One line per day. Text, not a chart: a column of colour told the user nothing
     * they could read, and this says the numbers. lowZone and highZone are not
     * needed any more - they only chose the column's colour.
     */
    private fun renderDays(stats: BatteryHistoryStats) {
        val list = findViewById<LinearLayout>(R.id.reportDays)
        list.removeAllViews()

        val recent = stats.days.takeLast(7)
        if (recent.isEmpty()) return

        recent.forEach { day ->
            val line = TextView(this).apply {
                // A formatter, not enum .name: that is always UPPERCASE and always
                // English, so the line read "MON 1 dec".
                val when_ = day.date.format(
                    java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.getDefault())
                )
                text = "$when_ — " +
                    "average ${day.averagePercent}%, " +
                    "lowest ${day.minPercent}%, highest ${day.maxPercent}%"
                textSize = 13f
                setPadding(0, dp(4), 0, dp(4))
            }
            list.addView(line)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("Clear history?")
            .setMessage("The recorded readings are deleted. The report starts again from empty.")
            .setPositiveButton("Clear") { _, _ ->
                try {
                    BatteryHistoryStore(this).clear()
                    render()
                } catch (t: Throwable) {
                    log.writeException("ReportActivity.clear", t)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun formatDuration(span: Duration): String {
        val hours = span.toHours()
        val minutes = span.toMinutesPart()
        return if (hours >= 1) "${hours}h ${minutes}m" else "${minutes}m"
    }

    // Locale.ROOT on purpose: a device set to a comma-decimal language would
    // otherwise print "3,5% per hour" beside an integer branch printing "4".
    private fun formatRate(rate: Double): String =
        if (rate == rate.toLong().toDouble()) {
            rate.toLong().toString()
        } else {
            String.format(java.util.Locale.ROOT, "%.1f", rate)
        }

    private fun formatWear(wear: Double): String =
        String.format(java.util.Locale.ROOT, "%.2f", wear)
}
