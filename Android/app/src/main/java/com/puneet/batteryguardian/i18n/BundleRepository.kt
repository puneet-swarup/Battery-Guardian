package com.puneet.batteryguardian.i18n

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keeps downloaded translation bundles in the app's own storage.
 *
 * A bundle is a small JSON file, one per language. Nothing is fetched unless the
 * user asks for it, and a download that fails leaves whatever was already there.
 */
class BundleRepository(private val context: Context) {

    private companion object {
        val LOCALE_TAG = Regex("^[a-z]{2}-[A-Z]{2}$")
        const val MAX_BUNDLE_CHARS = 512 * 1024
    }

    private val dir: File
        get() = File(context.filesDir, "translations").apply { mkdirs() }

    /** Bundles currently installed, readable and valid. Sorted by display name. */
    fun installed(): List<TranslationBundle> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { file -> TranslationBundle.parse(file.readText()) }
            ?.sortedBy { it.displayName.lowercase() }
            ?: emptyList()

    fun find(locale: String): TranslationBundle? =
        installed().firstOrNull { it.locale.equals(locale, ignoreCase = true) }

    /**
     * Downloads a bundle and installs it only if it parses.
     *
     * Returns the installed bundle, or null with the reason in [lastError] - a
     * failed download is a message, not an exception, because the caller is a
     * settings screen.
     */
    var lastError: String? = null
        private set

    fun installFromUrl(locale: String, url: String): TranslationBundle? {
        lastError = null
        return try {
            val text = fetch(url)
            val bundle = TranslationBundle.parse(text)
            if (bundle == null) {
                lastError = "The file for $locale is not a translation bundle this version understands."
                null
            } else if (!LOCALE_TAG.matches(locale) || !bundle.locale.equals(locale, ignoreCase = true)) {
                // The locale names a file, so it is validated rather than trusted:
                // a value like "../../shared_prefs/x" would otherwise write outside
                // this directory, and a bundle claiming a different language would
                // install under a name the picker never looks for.
                lastError = "The file for $locale declares a different language (${bundle.locale})."
                null
            } else {
                // Written via a temporary file so a process death mid-write cannot
                // leave a truncated bundle that every later launch ignores.
                val target = File(dir, "$locale.json")
                val temp = File(dir, "$locale.json.tmp")
                temp.writeText(text)
                if (!temp.renameTo(target)) {
                    temp.delete()
                    lastError = "The file for $locale could not be saved."
                    return null
                }
                bundle
            }
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            null
        }
    }

    fun remove(locale: String): Boolean =
        File(dir, "$locale.json").delete()

    private fun fetch(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "GET"
            instanceFollowRedirects = true
        }
        return try {
            if (connection.responseCode != 200) {
                error("The server answered ${connection.responseCode}.")
            }
            // A translation is a few kilobytes. A cap means a wrong URL or a
            // hostile response cannot exhaust memory on the download thread.
            connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8 * 1024)
                val out = StringBuilder()
                while (true) {
                    val read = reader.read(buffer)
                    if (read <= 0) break
                    out.append(buffer, 0, read)
                    if (out.length > MAX_BUNDLE_CHARS) error("The file is too large to be a translation.")
                }
                out.toString()
            }
        } finally {
            connection.disconnect()
        }
    }
}
