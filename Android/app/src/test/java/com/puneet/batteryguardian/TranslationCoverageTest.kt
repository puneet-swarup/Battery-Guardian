package com.puneet.batteryguardian

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Every language the app ships must cover every string it shows.
 *
 * 2.7.0 offered ten languages, shipped two, and translated sixteen of a hundred and
 * twenty-two keys - so a user who chose Hindi got an app that was 87% English. This
 * is the check that makes that impossible rather than merely discouraged.
 */
class TranslationCoverageTest {

    private fun resourceDir(language: String?): File {
        val name = if (language == null) "values" else "values-$language"
        val candidates = listOf(File("src/main/res/$name"), File("app/src/main/res/$name"))
        return candidates.firstOrNull { it.exists() }
            ?: error("$name not found from ${File(".").absolutePath}")
    }

    private fun keysIn(dir: File): Set<String> {
        val file = File(dir, "strings.xml")
        if (!file.exists()) return emptySet()

        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val root = factory.newDocumentBuilder().parse(file).documentElement

        val nodes = root.getElementsByTagName("string")
        return (0 until nodes.length)
            .map { nodes.item(it) as Element }
            // A string marked translatable="false" is the same in every language and
            // must not be required of a translation file.
            .filter { it.getAttribute("translatable") != "false" }
            .map { it.getAttribute("name") }
            .toSet()
    }

    private fun languageDirs(): List<File> =
        (resourceDir(null).parentFile ?: error("no res directory"))
            .listFiles { f -> f.isDirectory && f.name.startsWith("values-") && f.name != "values-night" }
            ?.sortedBy { it.name }
            ?: emptyList()

    @Test
    fun everyLanguageCoversEveryString() {
        val english = keysIn(resourceDir(null))
        assertTrue("the English strings could not be read", english.isNotEmpty())

        val failures = mutableListOf<String>()
        languageDirs().forEach { dir ->
            val language = dir.name.removePrefix("values-")
            val translated = keysIn(dir)
            if (translated.isEmpty()) {
                // A language directory with no strings.xml translates nothing, so it
                // must fail rather than be skipped.
                failures += "$language has a directory but no readable strings.xml"
                return@forEach
            }

            val missing = english - translated
            if (missing.isNotEmpty()) {
                failures += "$language is missing ${missing.size} of ${english.size}: ${missing.sorted().take(5)}"
            }
        }

        assertTrue(
            "a language file is behind the English one, so that language would show " +
                "English mid-sentence:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun noLanguageHasKeysEnglishDoesNot() {
        val english = keysIn(resourceDir(null))

        languageDirs().forEach { dir ->
            val extra = keysIn(dir) - english
            assertTrue(
                "${dir.name} has keys that do not exist in English: ${extra.sorted()}",
                extra.isEmpty(),
            )
        }
    }
}
