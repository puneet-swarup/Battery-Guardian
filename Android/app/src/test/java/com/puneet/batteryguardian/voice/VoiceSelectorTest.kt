package com.puneet.batteryguardian.voice

import android.speech.tts.Voice
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Voice gender is read from the voice name, because Android does not expose it as
 * a field. These pin what happens when the engine has no matching voice: it must
 * leave the engine alone rather than fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VoiceSelectorTest {

    private fun voice(
        name: String,
        locale: String,
        quality: Int = Voice.QUALITY_NORMAL,
        network: Boolean = false
    ) = Voice(name, Locale.forLanguageTag(locale), quality, Voice.LATENCY_NORMAL, network, emptySet())

    private val voices = listOf(
        voice("en-in-x-ene#female_1-local", "en-IN"),
        voice("en-in-x-ene#male_1-local", "en-IN"),
        voice("en-us-x-sfg#female_2-local", "en-US"),
        voice("hi-in-x-hie#female_1-local", "hi-IN"),
    )

    @Test
    fun aFemaleVoiceIsChosenWhenAsked() {
        val chosen = VoiceSelector.choose(voices, Locale.forLanguageTag("en-IN"), VoiceGender.FEMALE)
        assertTrue(chosen!!.name.contains("female"))
        assertEquals("en-IN", chosen.locale.toLanguageTag())
    }

    @Test
    fun aMaleVoiceIsChosenWhenAsked() {
        val chosen = VoiceSelector.choose(voices, Locale.forLanguageTag("en-IN"), VoiceGender.MALE)

        // "female" contains "male": a contains() check would answer this request
        // with the female voice, which is the bug this pins.
        assertTrue("chose a female voice when asked for a male one: ${chosen!!.name}", !chosen.name.contains("female"))
        assertTrue("did not choose a male voice: ${chosen.name}", chosen.name.contains("male"))
    }

    @Test
    fun theLanguageMattersMoreThanTheGender() {
        val chosen = VoiceSelector.choose(voices, Locale.forLanguageTag("hi-IN"), VoiceGender.MALE)
        // There is no Hindi male voice here, so the Hindi voice is used rather than
        // an English male one: speaking English to a Hindi user would be worse.
        assertEquals("hi-IN", chosen!!.locale.toLanguageTag())
    }

    @Test
    fun anUnknownLocaleLeavesTheEngineAlone() {
        assertNull(VoiceSelector.choose(voices, Locale.forLanguageTag("fr-FR"), VoiceGender.FEMALE))
    }

    @Test
    fun noVoicesAtAllIsNotACrash() {
        assertNull(VoiceSelector.choose(null, Locale.ENGLISH, VoiceGender.FEMALE))
        assertNull(VoiceSelector.choose(emptyList(), Locale.ENGLISH, VoiceGender.FEMALE))
    }

    @Test
    fun anOfflineVoiceIsPreferredOverANetworkOne() {
        val network = voice("en-in-x-ene#female_1-network", "en-IN", Voice.QUALITY_HIGH, network = true)
        val local = voice("en-in-x-ene#female_1-local", "en-IN", Voice.QUALITY_NORMAL, network = false)

        val chosen = VoiceSelector.choose(listOf(network, local), Locale.forLanguageTag("en-IN"), VoiceGender.FEMALE)
        assertEquals(local.name, chosen!!.name)
    }

    @Test
    fun pitchAndRateAreClampedToWhatTheEngineAccepts() {
        assertEquals(0.5f, VoiceSelector.clampPitch(0.1f))
        assertEquals(2.0f, VoiceSelector.clampPitch(9f))
        assertEquals(1.0f, VoiceSelector.clampPitch(1.0f))
        assertEquals(0.5f, VoiceSelector.clampRate(0.1f))
        assertEquals(2.0f, VoiceSelector.clampRate(9f))
    }

    @Test
    fun genderNamesRoundTripAndUnknownFallsBackToAny() {
        assertEquals(VoiceGender.FEMALE, VoiceGender.of("female"))
        assertEquals(VoiceGender.MALE, VoiceGender.of("MALE"))
        assertEquals(VoiceGender.ANY, VoiceGender.of("robot"))
        assertEquals(VoiceGender.ANY, VoiceGender.of(null))
    }
}
