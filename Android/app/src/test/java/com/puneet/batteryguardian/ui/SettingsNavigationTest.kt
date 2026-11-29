package com.puneet.batteryguardian.ui

import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.puneet.batteryguardian.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /**
     * Taps a row the way the list does.
     *
     * A tap ends in `Preference.performClick()`, which calls `onClick()`, which
     * asks the navigate-to-screen listener. Driving that is closer to the real
     * path than calling the fragment's handler directly, and it is what fails
     * when the heading is dead. Reflection only because the method is not public
     * in every version of androidx.preference.
     */
    private fun tap(fragment: SettingsFragment, key: String) {
        val preference = fragment.findPreference<Preference>(key)
        assertNotNull("$key is not in the tree", preference)

        val performClick = Preference::class.java.getDeclaredMethod("performClick")
        performClick.isAccessible = true
        performClick.invoke(preference)
    }

    @Test
    fun tappingASectionOpensIt() {
        val fragment = openSettings()

        tap(fragment, "screen_alerts")

        assertEquals(
            "tapping a section did not move the screen - it still shows the root",
            "screen_alerts",
            fragment.preferenceScreen?.key,
        )
    }

    @Test
    fun backReturnsToTheSectionList() {
        val fragment = openSettings()
        tap(fragment, "screen_history")
        assertEquals("screen_history", fragment.preferenceScreen?.key)

        assertTrue("back did not return to the list", fragment.navigateBackToRoot())
        assertNull(fragment.preferenceScreen?.key)
    }

    @Test
    fun everySectionOpens() {
        val keys = listOf(
            "screen_alerts", "screen_notifications", "screen_quiet_hours",
            "screen_history", "screen_advanced", "screen_smart_plug",
        )

        keys.forEach { key ->
            val fragment = openSettings()
            tap(fragment, key)
            assertEquals("tapping $key did not open it", key, fragment.preferenceScreen?.key)
        }
    }
}
