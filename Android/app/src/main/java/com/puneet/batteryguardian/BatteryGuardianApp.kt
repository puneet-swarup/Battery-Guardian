package com.puneet.batteryguardian

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.Settings
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.notify.NotificationChannels

/**
 * Application entry point. Sets up notification channels and mirrors the
 * diagnostic-logging flag from settings, equivalent to App.xaml.cs startup work.
 */
class BatteryGuardianApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // Catch uncaught exceptions in the diagnostic log when enabled.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                DiagnosticLog.get(this).writeException("Uncaught[$thread]", throwable)
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }

        NotificationChannels.ensureCreated(this)

        val settings = SettingsRepository(this).load()
        DiagnosticLog.get(this).enabled = settings.diagnosticLoggingEnabled

        migrateChosenLanguage(settings)
    }

    /**
     * Carries a 2.7.x user's choice across the switch to platform resources.
     *
     * Before 2.8.0 the language lived in `Settings.languageTag`, written by the
     * removed download system. Nothing writes it now, so without this a user who had
     * chosen Hindi would silently revert to English on upgrade.
     */
    private fun migrateChosenLanguage(settings: Settings) {
        val legacyTag = settings.languageTag
        if (legacyTag.isBlank()) return

        // Applied once, then the field is cleared. Leaving it set meant a user who
        // went back to English had the old tag re-applied on the next start, and
        // could never stay on English.
        runCatching {
            if (AppCompatDelegate.getApplicationLocales().isEmpty) {
                AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags(legacyTag)
                )
            }
        }

        runCatching { SettingsRepository(this).clearLegacyLanguageTag() }
    }
}
