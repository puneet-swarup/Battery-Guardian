package com.puneet.batteryguardian.core

import com.puneet.batteryguardian.data.tuya.RelayState
import com.puneet.batteryguardian.domain.signals.BatteryBand
import com.puneet.batteryguardian.domain.signals.ThresholdMonitor
import com.puneet.batteryguardian.domain.signals.ThresholdPair
import com.puneet.batteryguardian.domain.smartplug.SmartPlugConfig
import com.puneet.batteryguardian.domain.smartplug.SmartPlugDecision
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

/**
 * The shared rule vectors, run through the Kotlin binding.
 *
 * `core/vectors/core_vectors.json` is the single description of what the rules do.
 * The Rust suite reads it, and so does this - so a binding that maps a field, an enum
 * or a unit wrongly fails here rather than in a release. Until this test existed the
 * file had one consumer and could not catch a platform drifting.
 *
 * Robolectric because it supplies a real `org.json`; the plain unit-test stub returns
 * defaults, which would make every assertion here pass against nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreVectorTest {

    private fun vectors(): JSONObject {
        // Gradle runs the test with the module directory as the working directory, and
        // the depth differs between a local run and CI, so walk up until the file is
        // found rather than hard-coding a number of "..".
        var directory: File? = File(".").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "core/vectors/core_vectors.json")
            if (candidate.exists()) return JSONObject(candidate.readText())
            directory = directory.parentFile
        }
        error("core/vectors/core_vectors.json not found; the vectors are the point of this test")
    }

    private fun band(name: String): BatteryBand = when (name) {
        "Low" -> BatteryBand.LOW
        "InBand" -> BatteryBand.IN_BAND
        "High" -> BatteryBand.HIGH
        else -> BatteryBand.UNKNOWN
    }

    private fun relay(name: String): RelayState = when (name) {
        "On" -> RelayState.ON
        "Off" -> RelayState.OFF
        else -> RelayState.UNKNOWN
    }

    @Test
    fun theLibraryIsTheOneThisBindingExpects() {
        // A handshake: the Kotlin here indexes fields the Rust defines, so a library
        // built from a different revision would answer plausibly and wrongly. If the
        // core's version moves, this fails and the bindings get re-checked.
        assertEquals(0x0200, BatteryCore.version())
    }

    @Test
    fun thresholdVectors() {
        val cases = vectors().getJSONArray("threshold")
        assertTrue("no threshold vectors", cases.length() > 0)

        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val signal = ThresholdMonitor.evaluate(
                batteryPercent = case.getInt("percent"),
                readingUsable = case.getBoolean("usable"),
                pair = ThresholdPair(
                    high = case.getInt("high"),
                    low = case.getInt("low"),
                    margin = case.getInt("margin"),
                ),
                previous = band(case.getString("previous")),
            )

            assertEquals("band for $case", band(case.getString("band")), signal.band)
            assertEquals("changed for $case", case.getBoolean("changed"), signal.changed)
        }
    }

    @Test
    fun alertVectors() {
        val cases = vectors().getJSONArray("alert")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val state = AlertEvaluator.evaluate(
                batteryPercent = 50,
                band = band(case.getString("band")),
                isOnAcPower = case.getBoolean("on_ac"),
            )
            assertEquals("high for $case", case.getBoolean("high"), state.highAlertShouldBeActive)
            assertEquals("low for $case", case.getBoolean("low"), state.lowAlertShouldBeActive)
        }
    }

    @Test
    fun plugVectors() {
        val cases = vectors().getJSONArray("plug")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val decision = SmartPlugDecision.evaluate(
                band = band(case.getString("band")),
                relay = relay(case.getString("relay")),
                config = SmartPlugConfig(enabled = case.getBoolean("enabled")),
            )
            val expected = when (case.getString("action")) {
                "TurnOn" -> "TURN_ON"
                "TurnOff" -> "TURN_OFF"
                else -> "NONE"
            }
            assertEquals("action for $case", expected, decision.action.name)
        }
    }

    @Test
    fun historyVectors() {
        val cases = vectors().getJSONArray("history")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val rows = case.getJSONArray("readings")
            val entries = (0 until rows.length()).map { index ->
                val row = rows.getJSONArray(index)
                BatteryHistoryEntry(
                    utc = Instant.ofEpochMilli(row.getLong(0)),
                    percent = row.getInt(1),
                    isOnAcPower = row.getBoolean(2),
                )
            }

            val stats = BatteryHistoryAnalyzer.analyze(
                entries,
                highZoneThreshold = case.getInt("high_zone"),
                lowZoneThreshold = case.getInt("low_zone"),
            )
            val expect = case.getJSONObject("expect")
            val name = case.optString("name", "case $i")

            assertEquals("$name: total", expect.getInt("total"), stats.totalEntries)
            assertEquals("$name: average", expect.getInt("average"), stats.averagePercent)
            assertEquals("$name: min", expect.getInt("min"), stats.minPercent)
            assertEquals("$name: max", expect.getInt("max"), stats.maxPercent)
            assertEquals("$name: above", expect.getLong("above_secs"), stats.timeAboveHighZone.seconds)
            assertEquals("$name: below", expect.getLong("below_secs"), stats.timeBelowLowZone.seconds)
            assertEquals("$name: ideal", expect.getLong("ideal_secs"), stats.timeInIdealZone.seconds)
            assertEquals("$name: days", expect.getInt("days"), stats.daysCovered)

            if (expect.isNull("drain_per_hour")) {
                assertEquals("$name: drain should be unknown", null, stats.drainRatePerHour)
            } else {
                assertEquals(
                    "$name: drain",
                    expect.getDouble("drain_per_hour"),
                    stats.drainRatePerHour ?: -1.0,
                    1e-9,
                )
            }

            if (expect.isNull("time_to_empty_secs")) {
                assertEquals("$name: time to empty should be unknown", null, stats.estimatedTimeToEmpty)
            } else {
                assertEquals(
                    "$name: time to empty",
                    expect.getLong("time_to_empty_secs"),
                    stats.estimatedTimeToEmpty?.seconds,
                )
            }

            assertEquals(
                "$name: wear",
                expect.getDouble("annual_wear"),
                stats.estimatedAnnualWearPercent,
                1e-9,
            )
        }
    }
}
