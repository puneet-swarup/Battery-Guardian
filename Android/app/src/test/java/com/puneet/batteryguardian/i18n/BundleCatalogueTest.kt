package com.puneet.batteryguardian.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalogue is what the picker shows. A duplicate locale would offer the same
 * language twice, and a malformed tag would never match the device.
 */
class BundleCatalogueTest {

    @Test
    fun everyOfferedLanguageHasATagANameAndAUrl() {
        assertTrue(BundleCatalogue.languages.isNotEmpty())

        BundleCatalogue.languages.forEach { language ->
            assertTrue("bad tag: ${language.locale}", Regex("^[a-z]{2}-[A-Z]{2}$").matches(language.locale))
            assertTrue("no display name for ${language.locale}", language.displayName.isNotBlank())
            assertTrue("no English name for ${language.locale}", language.englishName.isNotBlank())
            assertTrue("no url for ${language.locale}", language.url.startsWith("https://"))
            assertTrue("url must point at a json file: ${language.url}", language.url.endsWith(".json"))
        }
    }

    @Test
    fun noLanguageIsOfferedTwice() {
        val tags = BundleCatalogue.languages.map { it.locale }
        assertEquals("duplicate locale in the catalogue", tags.size, tags.toSet().size)
    }

    @Test
    fun lookupIsCaseInsensitiveAndReturnsNullWhenUnknown() {
        assertNotNull(BundleCatalogue.find("hi-IN"))
        assertNotNull(BundleCatalogue.find("HI-in"))
        assertNull(BundleCatalogue.find("fr-FR"))
    }
}
