package com.puneet.batteryguardian.ui

import androidx.preference.PreferenceScreen
import com.puneet.batteryguardian.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Drives the settings screen the way a thumb does, instead of reasoning about
 * what AndroidX ought to do.
 *
 * The reported bug: tapping a section heading did nothing. A structural test on
 * the XML said the headings had keys; it could not say whether a tap actually
 * moved the screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsNavigationTest {

    private fun openSettings(): SettingsFragment {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val fragment = activity.supportFragmentManager.findFragmentById(R.id.settingsContainer)
        assertNotNull("the settings fragment was never added to the activity", fragment)
        return fragment as SettingsFragment
    }

    @Test
    fun theRootScreenListsTheSections() {
        val fragment = openSettings()
        val root = fragment.preferenceScreen
        assertNotNull(root)
        assertNull("the root screen should have no key of its own", root!!.key)

        val sectionKeys = (0 until root.preferenceCount)
            .map { root.getPreference(it) }
            .filterIsInstance<PreferenceScreen>()
            .map { it.key }

        assertEquals(
            listOf(
                "screen_alerts", "screen_notifications", "screen_quiet_hours",
                "screen_history", "screen_advanced", "screen_smart_plug",
            ),
            sectionKeys,
        )
    }

    @Test
    fun tappingASectionOpensIt() {
        val fragment = openSettings()
        val alerts = fragment.findPreference<PreferenceScreen>("screen_alerts")
        assertNotNull("screen_alerts is not in the tree at all", alerts)

        fragment.onPreferenceTreeClick(alerts!!)

        assertEquals(
            "tapping a section did not move the screen - it still shows the root",
            "screen_alerts",
            fragment.preferenceScreen?.key,
        )
    }

    @Test
    fun everySectionOpens() {
        val keys = listOf(
            "screen_alerts", "screen_notifications", "screen_quiet_hours",
            "screen_history", "screen_advanced", "screen_smart_plug",
        )

        keys.forEach { key ->
            val fragment = openSettings()
            val screen = fragment.findPreference<PreferenceScreen>(key)
            assertNotNull("$key is not in the tree", screen)

            fragment.onPreferenceTreeClick(screen!!)

            assertEquals("tapping $key did not open it", key, fragment.preferenceScreen?.key)
        }
    }
}
