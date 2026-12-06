package com.puneet.batteryguardian.voice

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Which text-to-speech voice the alert speech should use.
 *
 * Android does not expose voice gender as a field: it is implied by the voice's
 * name, which looks like "en-in-x-ene#female_2-local". So the name is what gets
 * read, and when no voice matches, the engine's default is left alone rather
 * than forced into a voice that may not exist.
 */
enum class VoiceGender {
    /** Whatever the engine picks; the user has not asked for one. */
    ANY,
    FEMALE,
    MALE,
    ;

    companion object {
        fun fromName(name: String?): VoiceGender = when (name?.lowercase()) {
            "female" -> FEMALE
            "male" -> MALE
            else -> ANY
        }

        fun of(value: String?): VoiceGender = entries.firstOrNull {
            it.name.equals(value, ignoreCase = true)
        } ?: ANY
    }
}

/** Picks a voice for a locale and a gender, or null to leave the engine alone. */
object VoiceSelector {

    fun choose(voices: Collection<Voice>?, locale: Locale, gender: VoiceGender): Voice? {
        if (voices == null || voices.isEmpty()) return null

        val forLocale = voices.filter { it.locale.language.equals(locale.language, ignoreCase = true) }
        if (forLocale.isEmpty()) return null

        // Prefer a network-free, high-quality voice: a downloaded voice can be
        // slow to start on the first alert, which is the moment it matters.
        val ordered = forLocale.sortedWith(
            compareBy<Voice> { it.isNetworkConnectionRequired }   // offline first
                .thenByDescending { it.quality }
                .thenBy { it.name }
        )

        if (gender == VoiceGender.ANY) return ordered.firstOrNull()

        // "female" contains "male", so a plain contains() check answers a request
        // for a male voice with the female one. The female check comes first for
        // that reason, and a male match must exclude it.
        val match = ordered.firstOrNull { voice ->
            val name = voice.name.lowercase()
            when (gender) {
                VoiceGender.FEMALE -> name.contains("female")
                VoiceGender.MALE -> name.contains("male") && !name.contains("female")
                VoiceGender.ANY -> true
            }
        }

        return match ?: ordered.firstOrNull()
    }

    /** The engine's name for a voice, used to confirm what was chosen. */
    fun describe(voice: Voice?): String =
        voice?.let { "${it.name} (${it.locale.toLanguageTag()})" } ?: "engine default"

    /** Clamps pitch and rate to the ranges the engine accepts. */
    fun clampPitch(pitch: Float): Float = pitch.coerceIn(0.5f, 2.0f)

    fun clampRate(rate: Float): Float = rate.coerceIn(0.5f, 2.0f)

    /** Applies the choice, tolerating an engine that refuses a voice. */
    fun apply(tts: TextToSpeech, locale: Locale, gender: VoiceGender, pitch: Float, rate: Float): String {
        val voice = choose(tts.voices, locale, gender)
        if (voice != null) {
            runCatching { tts.voice = voice }
        }
        runCatching { tts.setPitch(clampPitch(pitch)) }
        runCatching { tts.setSpeechRate(clampRate(rate)) }
        return describe(voice)
    }
}
