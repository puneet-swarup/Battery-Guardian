package com.puneet.batteryguardian.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Guards the settings screen's structure without needing an Android runtime.
 *
 * The bug this exists for: the section headings were nested `PreferenceScreen`
 * elements with no `android:key`. AndroidX passes the screen's key to the
 * fragment as the new `rootKey`; a null key re-shows the root, so every heading
 * looked dead - the page opened and nothing happened when you tapped one.
 */
class SettingsPreferencesXmlTest {

    private val xml: File by lazy {
        // Unit tests run with the module directory as the working directory.
        val candidates = listOf(
            File("src/main/res/xml/settings_preferences.xml"),
            File("app/src/main/res/xml/settings_preferences.xml"),
        )
        candidates.firstOrNull { it.exists() }
            ?: error("settings_preferences.xml not found from ${File(".").absolutePath}")
    }

    private fun root(): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(xml).documentElement
    }

    // AndroidX preferences read `app:key` (the res-auto namespace), not the
    // framework's android:key. Getting this wrong is exactly how the headings
    // ended up dead while looking correct in the XML.
    private val appNs = "http://schemas.android.com/apk/res-auto"

    /**
     * Reads `android:key` whichever way the DOM exposes it. A namespace-aware
     * parser may answer getAttributeNS and not getAttribute, and vice versa;
     * getting this wrong would make the test pass for the wrong reason.
     */
    private fun keyOf(element: Element): String {
        val byNs = element.getAttributeNS(appNs, "key")
        if (!byNs.isNullOrBlank()) return byNs
        val prefixed = element.getAttribute("app:key")
        if (!prefixed.isNullOrBlank()) return prefixed
        // A key on the framework namespace is not what AndroidX reads, but if one
        // is present the setting is at least half-wired; report it as missing so
        // the mismatch is visible.
        return ""
    }

    private fun titleOf(element: Element): String {
        val byNs = element.getAttributeNS(appNs, "title")
        if (!byNs.isNullOrBlank()) return byNs
        val app = element.getAttribute("app:title")
        if (!app.isNullOrBlank()) return app
        val android = element.getAttributeNS("http://schemas.android.com/apk/res/android", "title")
        if (!android.isNullOrBlank()) return android
        return element.getAttribute("title").orEmpty()
    }

    private fun children(element: Element): List<Element> {
        val nodes = element.childNodes
        return (0 until nodes.length)
            .map { nodes.item(it) }
            .filterIsInstance<Element>()
    }

    @Test
    fun everyNestedScreenHasAKey() {
        val screens = children(root()).filter { it.tagName == "PreferenceScreen" }
        assertTrue("expected the settings screen to have sections", screens.isNotEmpty())

        val missing = screens
            .filter { keyOf(it).isBlank() }
            .map { titleOf(it).ifBlank { "(untitled)" } }

        assertTrue(
            "these section headings have no android:key, so tapping them does nothing: $missing",
            missing.isEmpty(),
        )
    }

    @Test
    fun sectionKeysAreUnique() {
        val keys = children(root())
            .filter { it.tagName == "PreferenceScreen" }
            .map { keyOf(it) }
            .filter { it.isNotBlank() }

        assertEquals("two sections share a key, so one of them opens the wrong screen", keys.size, keys.toSet().size)
    }

    @Test
    fun everySettingHasAKey() {
        // A preference without a key cannot be found by findPreference, so its
        // value would never be read or written.
        val missing = mutableListOf<String>()
        fun walk(element: Element) {
            children(element).forEach { child ->
                if (child.tagName != "PreferenceScreen" &&
                    child.tagName != "PreferenceCategory" &&
                    keyOf(child).isBlank()
                ) {
                    missing.add(child.tagName)
                }
                walk(child)
            }
        }
        walk(root())
        assertFalse("preferences without a key: $missing", missing.isNotEmpty())
    }
}
