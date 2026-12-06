package com.puneet.batteryguardian.ui

import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ApplicationProvider
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.data.SettingsRepository
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The picker offers only languages the build actually contains, and the choice goes
 * to the platform rather than into an app-specific setting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LanguageActivityTest {

    @After
    fun resetLocale() {
        AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.getEmptyLocaleList())
    }

    private fun launch() = Robolectric.buildActivity(LanguageActivity::class.java).setup().get()

    private fun shippedLanguages(): Int = LanguageActivity.LANGUAGE_OPTIONS.size

    @Test
    fun englishAndEveryShippedLanguageAreListed() {
        val activity = launch()
        val list = activity.findViewById<LinearLayout>(R.id.languageList)

        assertEquals(
            "one row for English plus one per language that ships",
            shippedLanguages() + 1,
            list.childCount,
        )
    }

    @Test
    fun aLanguageWithNoFileIsNeverOffered() {
        val activity = launch()
        val list = activity.findViewById<LinearLayout>(R.id.languageList)

        val names = (0 until list.childCount).map { index ->
            val row = list.getChildAt(index) as LinearLayout
            ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text.toString()
        }

        // Tamil was offered in 2.7.0 with no complete file behind it. It must not
        // appear until values-ta exists.
        val tamilShipped = File("src/main/res/values-ta").exists() || File("app/src/main/res/values-ta").exists()
        assertEquals(
            "Tamil is offered without a translation file",
            tamilShipped,
            names.any { it.contains("தமிழ்") },
        )
    }

    @Test
    fun theChoiceIsExpressedAsAPlatformLocaleList() {
        val activity = launch()

        // Robolectric does not round-trip setApplicationLocales, so the conversion is
        // tested directly: a blank tag means English, which is an empty list.
        assertEquals("", activity.localesFor("").toLanguageTags())

        val hindi = activity.localesFor("hi")
        assertEquals("hi", hindi.toLanguageTags())
        assertEquals("Hindi", hindi[0]?.displayLanguage)
    }

    @Test
    fun everyOfferedLanguageHasAResourceDirectory() {
        val res = File("src/main/res").takeIf { it.exists() } ?: File("app/src/main/res")
        val dirs = res.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && f.name != "values-night" }
            ?.map { it.name.removePrefix("values-") }
            ?.toSet()
            ?: emptySet()

        val offered = LanguageActivity.LANGUAGE_OPTIONS.map { it.locale }.toSet()

        assertEquals(
            "the picker and the translation files disagree - a language offered without " +
                "a file is the 2.7.0 bug, and a file without a row is dead weight",
            dirs,
            offered,
        )
    }

    @Test
    fun theVoiceControlsReflectTheSavedSettings() {
        SettingsRepository(ApplicationProvider.getApplicationContext())
            .update { it.copy(voiceGender = "FEMALE", voicePitch = 1.2f, voiceRate = 0.9f) }

        val activity = launch()

        assertTrue(
            "the saved gender is not shown",
            activity.findViewById<RadioButton>(R.id.voiceFemale).isChecked,
        )
        assertEquals(
            "pitch 1.2 must sit at 70 on a 0..150 slider",
            70,
            activity.findViewById<SeekBar>(R.id.pitchBar).progress,
        )
        assertEquals(
            "rate 0.9 must sit at 40 on a 0..150 slider",
            40,
            activity.findViewById<SeekBar>(R.id.rateBar).progress,
        )
    }
}
