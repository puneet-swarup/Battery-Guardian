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
            } else {
                File(dir, "${bundle.locale}.json").writeText(text)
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
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
