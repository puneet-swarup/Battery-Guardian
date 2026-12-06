package com.puneet.batteryguardian.ui

import android.widget.RadioButton
import android.widget.SeekBar
import androidx.test.core.app.ApplicationProvider
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The voice screen. It used to carry a language picker as well; that was removed in
 * 2.8.1 because it did not work on either platform, so what is left is the voice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LanguageActivityTest {

    private fun launch() = Robolectric.buildActivity(LanguageActivity::class.java).setup().get()

    @Test
    fun theScreenOpensWithoutALanguagePicker() {
        val activity = launch()

        // The picker is gone: its list and status views no longer exist.
        assertEquals(0, activity.resources.getIdentifier("languageList", "id", activity.packageName))
        assertEquals(0, activity.resources.getIdentifier("languageStatus", "id", activity.packageName))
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
