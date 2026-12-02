package com.puneet.batteryguardian.ui

import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.core.BatteryHistoryAnalyzer
import com.puneet.batteryguardian.core.BatteryHistoryStats
import com.puneet.batteryguardian.core.DailyStat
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
                    "Once there are readings, each bar shows how much time went into it."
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

        val total = (stats.timeInIdealZone + stats.timeAboveHighZone + stats.timeBelowLowZone)
            .toMillis().toDouble()

        // A bar without its number is decoration: the length means nothing unless
        // the row says how much time it is and what share of the total that is.
        findViewById<TextView>(R.id.reportIdealLabel).text =
            "In the ideal zone ($lowZone–$highZone%)\n" +
                "${formatDuration(stats.timeInIdealZone)} · ${shareOf(stats.timeInIdealZone, total)} of the time"
        findViewById<TextView>(R.id.reportAboveLabel).text =
            "Above $highZone% — the battery is full and being held there\n" +
                "${formatDuration(stats.timeAboveHighZone)} · ${shareOf(stats.timeAboveHighZone, total)} of the time"
        findViewById<TextView>(R.id.reportBelowLabel).text =
            "Below $lowZone% — the battery is running out\n" +
                "${formatDuration(stats.timeBelowLowZone)} · ${shareOf(stats.timeBelowLowZone, total)} of the time"

        tintBar(R.id.reportIdealBar, "#4CAF50")
        tintBar(R.id.reportAboveBar, "#E67E22")
        tintBar(R.id.reportBelowBar, "#C0392B")

        setBar(R.id.reportIdealBar, stats.timeInIdealZone, total)
        setBar(R.id.reportAboveBar, stats.timeAboveHighZone, total)
        setBar(R.id.reportBelowBar, stats.timeBelowLowZone, total)

        wear.text = if (stats.estimatedAnnualWearPercent > 0) {
            "At these habits, roughly ${formatWear(stats.estimatedAnnualWearPercent)}% of capacity " +
                "per year. A rough guide, not a measurement."
        } else {
            "No wear to report — the battery has stayed inside the ideal zone."
        }

        renderStrip(stats, lowZone, highZone)
    }

    /** "62%" of the recorded time, or "0%" when nothing was recorded. */
    private fun shareOf(span: Duration, totalMillis: Double): String {
        if (totalMillis <= 0 || span.isZero) return "0%"
        val share = Math.round(span.toMillis() / totalMillis * 100.0)
        return "$share%"
    }

    /** The three bars are different things; they must not look identical. */
    private fun tintBar(id: Int, colour: String) {
        val bar = findViewById<ProgressBar>(id)
        val tint = android.content.res.ColorStateList.valueOf(Color.parseColor(colour))
        bar.progressTintList = tint
        bar.indeterminateTintList = tint
    }

    private fun setBar(id: Int, span: Duration, totalMillis: Double) {
        val bar = findViewById<ProgressBar>(id)
        val share = if (totalMillis <= 0 || span.isZero) 0.0 else span.toMillis() / totalMillis
        bar.progress = (share * bar.max).toInt()
    }

    private fun renderStrip(stats: BatteryHistoryStats, lowZone: Int, highZone: Int) {
        val strip = findViewById<LinearLayout>(R.id.reportStrip)
        strip.removeAllViews()

        val recent = stats.days.takeLast(7)
        if (recent.isEmpty()) return

        val density = resources.displayMetrics.density
        val trackHeight = (84 * density).toInt()

        recent.forEach { day ->
            strip.addView(buildDayColumn(day, lowZone, highZone, density, trackHeight))
        }
    }

    private fun buildDayColumn(
        day: DailyStat,
        lowZone: Int,
        highZone: Int,
        density: Float,
        trackHeight: Int
    ): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams((56 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
            setPadding(0, 0, (8 * density).toInt(), 0)
        }

        val track = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                trackHeight
            )
            setBackgroundColor(Color.parseColor("#E8E8E8"))
        }

        val fill = View(this).apply {
            val height = (trackHeight * (day.averagePercent / 100.0)).toInt().coerceAtLeast((3 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height)
            setBackgroundColor(
                when {
                    day.averagePercent > highZone -> Color.parseColor("#E67E22")  // above the ideal zone
                    day.averagePercent < lowZone -> Color.parseColor("#C0392B")   // below it
                    else -> Color.parseColor("#4CAF50")
                }
            )
        }

        track.addView(fill)
        column.addView(track)
        column.addView(label(day.date.dayOfWeek.name.take(3), density, bold = false))
        column.addView(label("${day.averagePercent}%", density, bold = false))
        return column
    }

    private fun label(text: String, density: Float, bold: Boolean): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 11f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (4 * density).toInt(), 0, 0)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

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
