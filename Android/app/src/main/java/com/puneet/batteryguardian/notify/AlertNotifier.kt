package com.puneet.batteryguardian.notify

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import androidx.appcompat.app.AppCompatDelegate
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.voice.VoiceGender
import com.puneet.batteryguardian.voice.VoiceSelector
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.Settings
import com.puneet.batteryguardian.ui.MainActivity
import java.util.Locale
import com.puneet.batteryguardian.i18n.LocaleResources

/**
 * Delivers an alert through every channel the user has enabled: notification,
 * sound, speech and vibration. Mirrors the combined ToastService + beep + speech
 * behaviour of the Windows application.
 */
class AlertNotifier(private val context: Context) : AlertSink {

    private val log = DiagnosticLog.get(context)

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    /**
     * The most recent alert that arrived before the TTS engine finished
     * initialising. Speaking is asynchronous, so on a cold start the very first
     * alert can arrive while [ttsReady] is still false; without this we would
     * silently drop it. It is flushed once the engine reports ready.
     */
    @Volatile
    private var pendingUtterance: String? = null

    init {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                val ok = status == TextToSpeech.SUCCESS
                ttsReady = ok
                if (ok) {
                    // The language and voice the user chose in Settings, not the
                    // device default: a Hindi user who picked Hindi must not get an
                    // English alert. Language comes first, then the voice that
                    // matches it, then pitch and speed.
                    val settings = SettingsRepository(context).load()
                    // The app locale, which is what the picker sets. Settings.languageTag
                    // is a leftover from the removed bundle system and nothing writes it,
                    // so reading it here meant a Hindi user was spoken to in English.
                    val chosen = AppCompatDelegate.getApplicationLocales()[0]
                    val locale = chosen ?: Locale.getDefault()

                    val result = tts?.setLanguage(locale)
                    val effectiveLocale = if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        // The engine has no voice for the chosen language: fall back
                        // to US English rather than speaking nothing at all.
                        tts?.language = Locale.US
                        Locale.US
                    } else {
                        locale
                    }

                    tts?.let { engine ->
                        val chosen = VoiceSelector.apply(
                            engine,
                            effectiveLocale,
                            VoiceGender.of(settings.voiceGender),
                            settings.voicePitch,
                            settings.voiceRate,
                        )
                        log.write("TTS ready, voice: $chosen")
                    }
                    pendingUtterance?.let { queued ->
                        pendingUtterance = null
                        speakNow(queued)
                    }
                } else {
                    log.write("TTS init failed (status=$status); voice alerts disabled")
                }
            }
        } catch (t: Throwable) {
            log.writeException("AlertNotifier.init", t)
        }
    }

    /**
     * Raises an alert using the supplied settings. Never throws - alerting
     * failures must not take down the monitoring service.
     */
    override fun notify(message: String, settings: Settings, suppressAudible: Boolean) {
        if (message.isBlank()) return

        if (settings.showNotification) postNotification(message)

        // Audible channels are skipped during quiet hours / Do Not Disturb, but
        // the visual notification above is always shown so nothing is missed.
        if (suppressAudible) {
            log.write("Audible alert suppressed (quiet hours / DND)")
            return
        }

        if (settings.playSound) playBeep()
        if (settings.vibrate) vibrate()
        if (settings.speakAlert) speak(message)
    }

    override fun release() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        } finally {
            tts = null
            ttsReady = false
        }
    }

    private fun postNotification(message: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                log.write("Notification permission not granted; skipping notification")
                return
            }

            val tapIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                REQ_CONTENT,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, NotificationChannels.ALERTS)
                .setSmallIcon(R.drawable.ic_battery_alert)
                .setContentTitle(LocaleResources.string(context, R.string.notification_title))
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .build()

            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIF_ID_ALERT, notification)
        } catch (t: Throwable) {
            log.writeException("AlertNotifier.postNotification", t)
        }
    }

    private fun playBeep() {
        var tone: ToneGenerator? = null
        try {
            tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, VOLUME)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, BEEP_MS)
        } catch (t: Throwable) {
            log.write("Beep failed: ${t.message}")
        } finally {
            // ToneGenerator releases asynchronously; schedule a delayed release.
            tone?.let { generator ->
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    try {
                        generator.release()
                    } catch (_: Throwable) {
                    }
                }, BEEP_MS + 200L)
            }
        }
    }

    private fun vibrate() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(VibratorManager::class.java)
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            } ?: return

            val pattern = longArrayOf(0, 250, 150, 250)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (t: Throwable) {
            log.write("Vibrate failed: ${t.message}")
        }
    }

    private fun speak(message: String) {
        if (!ttsReady) {
            // The engine has not finished initialising yet. Remember the most
            // recent alert so it can be spoken once TTS reports ready.
            pendingUtterance = message
            log.write("TTS not ready; queued speech for later")
            return
        }
        speakNow(message)
    }

    private fun speakNow(message: String) {
        try {
            val engine = tts ?: return
            val result = engine.speak(message, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
            if (result == TextToSpeech.ERROR) {
                log.write("TTS speak returned ERROR")
            }
        } catch (t: Throwable) {
            log.write("Speak failed: ${t.message}")
        }
    }

    companion object {
        private const val NOTIF_ID_ALERT = 1001
        private const val REQ_CONTENT = 2001
        private const val VOLUME = 90
        private const val BEEP_MS = 400
        private const val UTTERANCE_ID = "bg-alert"
    }
}
