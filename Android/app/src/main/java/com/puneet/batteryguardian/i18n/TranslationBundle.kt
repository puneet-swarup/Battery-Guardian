package com.puneet.batteryguardian.i18n

import org.json.JSONObject

/**
 * A translation downloaded at runtime, keyed by the English resource name.
 *
 * Nothing here is packaged: the app ships English only, and a bundle adds a
 * language the user picked. Every lookup falls back to the packaged English
 * string, so a missing or partial bundle can never leave a blank screen.
 */
data class TranslationBundle(
    /** BCP-47 tag, e.g. "hi-IN" or "ta-IN". */
    val locale: String,
    /** Human name for the picker, in the language itself, e.g. "हिन्दी". */
    val displayName: String,
    /** Bundle format version; a bundle built for a newer app is ignored. */
    val formatVersion: Int,
    /** English resource name -> translated text. */
    val strings: Map<String, String>,
) {
    companion object {
        const val SUPPORTED_FORMAT = 1

        /**
         * Parses a bundle, or returns null when it is not usable.
         *
         * Rejecting rather than throwing is deliberate: a bad bundle on a server
         * must not crash the app, it must simply not be offered.
         */
        fun parse(json: String): TranslationBundle? = try {
            val root = JSONObject(json)

            val locale = root.optString("locale").trim()
            val name = root.optString("displayName").trim()
            val version = root.optInt("formatVersion", 0)
            val stringsJson = root.optJSONObject("strings")

            if (locale.isEmpty() || name.isEmpty() || version != SUPPORTED_FORMAT || stringsJson == null) {
                null
            } else {
                val map = buildMap {
                    stringsJson.keys().forEach { key ->
                        // optString turns a JSON null into the literal "null", which
                        // would be shown to the user. Only real strings are taken.
                        val value = stringsJson.opt(key) as? String
                        if (key.isNotBlank() && !value.isNullOrBlank()) put(key, value)
                    }
                }
                if (map.isEmpty()) null else TranslationBundle(locale, name, version, map)
            }
        } catch (t: Throwable) {
            null
        }
    }
}
