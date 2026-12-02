package com.puneet.batteryguardian.i18n

import android.content.Context
import androidx.annotation.StringRes

/**
 * Looks a string up in the active bundle, then in the packaged English resources.
 *
 * The app's English strings stay in `strings.xml` - they are the source of truth
 * and the fallback. A bundle only ever overrides them, so an incomplete
 * translation shows English for the parts it has not covered instead of a blank.
 */
class Translator(
    private val context: Context,
    private val bundle: TranslationBundle?,
) {
    /** The bundle in use, or null when the app is showing English. */
    val activeBundle: TranslationBundle? get() = bundle

    @StringRes
    fun text(@StringRes id: Int): String {
        val english = context.getString(id)
        val key = runCatching { context.resources.getResourceEntryName(id) }.getOrNull()
            ?: return english
        return bundle?.strings?.get(key) ?: english
    }

    fun text(@StringRes id: Int, vararg args: Any): String {
        val english = context.getString(id, *args)
        val key = runCatching { context.resources.getResourceEntryName(id) }.getOrNull()
            ?: return english
        val translated = bundle?.strings?.get(key) ?: return english
        // A translation with the wrong number of placeholders would throw, and a
        // crash is worse than an English sentence.
        return runCatching { String.format(translated, *args) }.getOrDefault(english)
    }
}
