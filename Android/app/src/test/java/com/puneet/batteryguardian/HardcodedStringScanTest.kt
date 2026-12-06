package com.puneet.batteryguardian

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rule 1 of docs/localisation.md: no user-visible string in a layout, because no
 * translation can reach one written there.
 *
 * The remaining offenders are listed in `Android/hardcoded-strings.txt`, which a
 * reviewer can read. The list may only shrink: a new literal fails, and so does a
 * list that has grown.
 */
class HardcodedStringScanTest {

    private val resDir: File by lazy {
        File("src/main/res").takeIf { it.exists() } ?: File("app/src/main/res")
    }

    private fun allowlistFile(): File =
        File("hardcoded-strings.txt").takeIf { it.exists() }
            ?: File("../hardcoded-strings.txt")

    private fun allowlist(): Set<String> =
        allowlistFile().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.substringAfter('|') }
            .toSet()

    private fun literalsInLayouts(): List<Pair<String, String>> {
        val pattern = Regex("""android:(text|hint|title|summary)="([^"]+)"""")
        val fromLayouts = (File(resDir, "layout").listFiles { f -> f.name.endsWith(".xml") } ?: emptyArray())
            .flatMap { file ->
                pattern.findAll(file.readText())
                    .map { it.groupValues[2] }
                    .filter { it.isNotBlank() && !it.startsWith("@") && !it.startsWith("?") }
                    .map { file.name to it }
                    .toList()
            }

        val prefs = File(resDir, "xml/settings_preferences.xml")
        val fromPrefs = if (!prefs.exists()) emptyList() else {
            Regex("""app:(title|summary)="([^"]+)"""")
                .findAll(prefs.readText())
                .map { it.groupValues[2] }
                .filter { it.isNotBlank() && !it.startsWith("@") }
                .map { "settings_preferences.xml" to it }
                .toList()
        }

        return fromLayouts + fromPrefs
    }

    @Test
    fun noNewHardcodedTextAppearsInALayout() {
        val known = allowlist()
        val offenders = literalsInLayouts()
            .filter { (_, value) -> value !in known }
            .map { (file, value) -> "$file: \"${value.take(60)}\"" }

        assertTrue(
            "a user-visible string was written into a layout, where no translation can " +
                "reach it. Move it to res/values/strings.xml:\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun theManifestHasNoLiteralLabels() {
        val manifest = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml not found", manifest.exists())

        val offenders = Regex("""android:label="([^"@?][^"]*)"""")
            .findAll(manifest.readText())
            .map { it.groupValues[1] }
            .filter { it.isNotBlank() }
            .toList()

        assertTrue(
            "an activity label is a literal, so Recents shows it in English: $offenders",
            offenders.isEmpty(),
        )
    }

    @Test
    fun theDebtListOnlyShrinks() {
        val known = allowlist()
        val present = literalsInLayouts().map { it.second }.toSet()

        val stale = known - present
        assertTrue(
            "these strings are listed as hardcoded but are no longer in a layout - " +
                "delete the lines from Android/hardcoded-strings.txt so the list keeps " +
                "shrinking: $stale",
            stale.isEmpty(),
        )

        assertTrue(
            "the hardcoded-string list has grown; it may only shrink (now ${known.size})",
            known.size <= 2,
        )
    }
}
