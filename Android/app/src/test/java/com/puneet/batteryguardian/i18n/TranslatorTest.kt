package com.puneet.batteryguardian.i18n

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.puneet.batteryguardian.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The fallback is the whole safety net: a bundle that covers half the screen must
 * leave the other half readable in English, never blank.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TranslatorTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun bundle(strings: Map<String, String>) =
        TranslationBundle("hi-IN", "हिन्दी", TranslationBundle.SUPPORTED_FORMAT, strings)

    @Test
    fun aTranslatedKeyIsUsed() {
        val key = context.resources.getResourceEntryName(R.string.settings_title)
        val translator = Translator(context, bundle(mapOf(key to "सेटिंग्स")))

        assertEquals("सेटिंग्स", translator.text(R.string.settings_title))
    }

    @Test
    fun aMissingKeyFallsBackToEnglish() {
        val translator = Translator(context, bundle(emptyMap()))
        assertEquals(context.getString(R.string.settings_title), translator.text(R.string.settings_title))
    }

    @Test
    fun noBundleAtAllShowsEnglish() {
        val translator = Translator(context, null)
        assertEquals(context.getString(R.string.settings_title), translator.text(R.string.settings_title))
    }

    @Test
    fun aTranslationWithTheWrongPlaceholdersFallsBackRatherThanThrowing() {
        // about_version_fmt takes two arguments. A translator that drops one would
        // make String.format throw, and a crash in a settings screen is worse than
        // an English sentence.
        val key = context.resources.getResourceEntryName(R.string.about_version_fmt)
        val translator = Translator(context, bundle(mapOf(key to "संस्करण %1\$s")))

        val text = translator.text(R.string.about_version_fmt, "2.6.1", 42)

        assertEquals(context.getString(R.string.about_version_fmt, "2.6.1", 42), text)
    }

    @Test
    fun aTranslationWithTheRightPlaceholdersIsUsed() {
        val key = context.resources.getResourceEntryName(R.string.alert_low_fmt)
        val translator = Translator(context, bundle(mapOf(key to "बैटरी %1\$d%% पर कम है।")))

        val text = translator.text(R.string.alert_low_fmt, 15)

        assertEquals("बैटरी 15% पर कम है।", text)
    }
}
