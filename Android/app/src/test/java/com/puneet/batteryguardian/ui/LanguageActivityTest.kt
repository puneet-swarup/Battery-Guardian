package com.puneet.batteryguardian.ui

import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.i18n.BundleCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The picker must be usable before anything is downloaded: English plus every
 * offered language, each with an action, and no network needed to render.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LanguageActivityTest {

    private fun launch() = Robolectric.buildActivity(LanguageActivity::class.java).setup().get()

    @Test
    fun englishAndEveryOfferedLanguageAreListed() {
        val activity = launch()
        val list = activity.findViewById<LinearLayout>(R.id.languageList)

        assertEquals(
            "one row for English plus one per offered language",
            BundleCatalogue.languages.size + 1,
            list.childCount,
        )
    }

    @Test
    fun eachRowShowsItsLanguageNameAndAnAction() {
        val activity = launch()
        val list = activity.findViewById<LinearLayout>(R.id.languageList)

        repeat(list.childCount) { index ->
            val row = list.getChildAt(index) as LinearLayout
            assertEquals("a row has no action button", 2, row.childCount)

            val text = ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text.toString()
            val action = (row.getChildAt(1) as android.widget.Button).text.toString()

            assertTrue("a row has no language name", text.isNotBlank())
            assertTrue("unexpected action '$action' in row $index", action in setOf("In use", "Use", "Download"))
        }
    }

    @Test
    fun englishIsSelectedByDefaultAndSaysSo() {
        val activity = launch()
        val list = activity.findViewById<LinearLayout>(R.id.languageList)
        val firstRow = list.getChildAt(0) as LinearLayout

        val name = ((firstRow.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text.toString()
        val action = (firstRow.getChildAt(1) as android.widget.Button).text.toString()

        assertTrue("English should be marked as in use: '$name' / '$action'", name.contains("English"))
        assertEquals("In use", action)
    }

    @Test
    fun choosingEnglishClearsTheLanguageSetting() {
        val activity = launch()
        SettingsRepository(ApplicationProvider.getApplicationContext())
            .update { it.copy(languageTag = "hi-IN") }

        // Re-launch so the screen reads the changed setting.
        val reopened = launch()
        val list = reopened.findViewById<LinearLayout>(R.id.languageList)
        val englishRow = list.getChildAt(0) as LinearLayout
        val action = englishRow.getChildAt(1) as android.widget.Button

        action.performClick()

        val saved = SettingsRepository(ApplicationProvider.getApplicationContext()).load()
        assertEquals("English is the absence of a bundle", "", saved.languageTag)
    }

    @Test
    fun theVoiceControlsReflectTheSavedSettings() {
        SettingsRepository(ApplicationProvider.getApplicationContext())
            .update { it.copy(voiceGender = "FEMALE", voicePitch = 1.2f, voiceRate = 0.9f) }

        val activity = launch()

        assertTrue(
            "the saved gender is not shown",
            activity.findViewById<android.widget.RadioButton>(R.id.voiceFemale).isChecked,
        )
        // Literals, not the production formula: re-deriving it here would pass even
        // if the mapping changed.
        assertEquals(
            "pitch 1.2 must sit at 70 on a 0..150 slider",
            70,
            activity.findViewById<android.widget.SeekBar>(R.id.pitchBar).progress,
        )
        assertEquals(
            "rate 0.9 must sit at 40 on a 0..150 slider",
            40,
            activity.findViewById<android.widget.SeekBar>(R.id.rateBar).progress,
        )
    }
}
