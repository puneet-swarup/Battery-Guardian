package com.puneet.batteryguardian.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A bundle arrives from a server, so it is untrusted input. Anything wrong with it
 * must mean "not offered", never "crash" and never "half-translated screen".
 *
 * Robolectric is required here: org.json is part of the Android framework, and in a
 * plain JVM test the stub returns nulls, which would make these pass for the wrong
 * reason - or, as it happened, fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TranslationBundleTest {

    private fun bundle(strings: String = """{"settings_title":"सेटिंग्स"}""") = """
        {"locale":"hi-IN","displayName":"हिन्दी","formatVersion":1,"strings":$strings}
    """.trimIndent()

    @Test
    fun aWellFormedBundleIsAccepted() {
        val parsed = TranslationBundle.parse(bundle())
        assertNotNull(parsed)
        assertEquals("hi-IN", parsed!!.locale)
        assertEquals("हिन्दी", parsed.displayName)
        assertEquals("सेटिंग्स", parsed.strings["settings_title"])
    }

    @Test
    fun aBundleFromANewerAppVersionIsRefused() {
        val json = """{"locale":"hi-IN","displayName":"हिन्दी","formatVersion":99,"strings":{"a":"b"}}"""
        assertNull("a bundle built for another format must not be used", TranslationBundle.parse(json))
    }

    @Test
    fun aBundleWithoutLocaleIsRefused() {
        assertNull(TranslationBundle.parse("""{"displayName":"x","formatVersion":1,"strings":{"a":"b"}}"""))
    }

    @Test
    fun aBundleWithNoStringsIsRefused() {
        assertNull(TranslationBundle.parse("""{"locale":"hi-IN","displayName":"x","formatVersion":1,"strings":{}}"""))
    }

    @Test
    fun brokenJsonIsRefusedRatherThanThrown() {
        assertNull(TranslationBundle.parse("{ this is not json"))
        assertNull(TranslationBundle.parse(""))
    }

    @Test
    fun blankEntriesAreDroppedRatherThanShownEmpty() {
        val parsed = TranslationBundle.parse(
            """{"locale":"hi-IN","displayName":"x","formatVersion":1,"strings":{"a":"","b":"ok","c":"   "}}"""
        )
        assertNotNull(parsed)
        assertEquals(setOf("b"), parsed!!.strings.keys)
    }
}
