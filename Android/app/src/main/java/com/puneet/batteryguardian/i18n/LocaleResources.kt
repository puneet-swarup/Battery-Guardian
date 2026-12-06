package com.puneet.batteryguardian.i18n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale
import androidx.appcompat.app.AppCompatDelegate

/**
 * Resources in the language the user chose, for everything that is not an Activity.
 *
 * `AppCompatDelegate.setApplicationLocales` reaches `AppCompatActivity` contexts only
 * below API 33. Notifications, the widget and broadcast receivers are built from a
 * service or application context, so without this they resolve English on API 28-32
 * whatever the user picked.
 *
 * On API 33+ the framework applies the per-app locale process-wide, and this returns
 * the context's own resources unchanged.
 */
object LocaleResources {

    fun forContext(context: Context): Resources {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return context.resources

        val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (tags.isBlank()) return context.resources

        return try {
            val configuration = Configuration(context.resources.configuration)
            configuration.setLocales(LocaleList.forLanguageTags(tags))
            context.createConfigurationContext(configuration).resources
        } catch (t: Throwable) {
            // A bad tag must never stop a notification being posted.
            context.resources
        }
    }

    /**
     * The chosen locale, or null when the app is on English.
     *
     * Never indexes the list: getApplicationLocales() is empty on the default path,
     * and `[0]` on an empty LocaleListCompat is exactly the crash this replaces.
     */
    fun chosenLocale(): Locale? = AppCompatDelegate.getApplicationLocales().get(0)

    fun string(context: Context, resId: Int): String = forContext(context).getString(resId)

    fun string(context: Context, resId: Int, vararg args: Any): String =
        forContext(context).getString(resId, *args)
}
