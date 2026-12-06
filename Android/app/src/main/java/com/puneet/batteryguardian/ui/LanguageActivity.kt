package com.puneet.batteryguardian.ui

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.voice.VoiceGender
import com.puneet.batteryguardian.voice.VoiceSelector
import java.util.Locale
import kotlin.concurrent.thread
import com.puneet.batteryguardian.i18n.LocaleResources

/**
 * Language and voice.
 *
 * Translations are part of the app, resolved by the platform from
 * `res/values-<lang>/`. The picker lists only languages this build contains, and the
 * choice is handed to AppCompat, which also makes it appear in the system's own App
 * Languages screen on Android 13+.
 */
class LanguageActivity : AppCompatActivity() {

    /** The platform's representation of a choice; English is the absence of one. */
    internal fun localesFor(tag: String): LocaleListCompat =
        if (tag.isBlank()) LocaleListCompat.getEmptyLocaleList()
        else LocaleListCompat.forLanguageTags(tag)

    internal data class LanguageOption(val locale: String, val displayName: String, val englishName: String)

    internal companion object {
        /**
         * The languages a translation file exists for. Adding a language means adding
         * `res/values-<lang>/strings.xml` and a row here - nothing else.
         */
        val LANGUAGE_OPTIONS = listOf(
            LanguageOption("hi", "\u0939\u093f\u0928\u094d\u0926\u0940", "Hindi"),
        )
    }


    private val log by lazy { DiagnosticLog.get(this) }
    private val settingsRepo by lazy { SettingsRepository(this) }

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_language)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = "Language and voice"

        renderLanguages()
        wireVoice()

        tts = TextToSpeech(this) { status ->
            if (isFinishing || isDestroyed) return@TextToSpeech
            ttsReady = status == TextToSpeech.SUCCESS
            // Apply what was saved, rather than waiting for the user to touch a
            // control: otherwise the panel says "engine default" while a voice is
            // saved, and the saved one is never used.
            if (ttsReady) applyVoice() else updateVoiceStatus()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    // ---------------- language ----------------

    /**
     * The languages this build actually contains.
     *
     * Derived from the resource directories rather than a hand-written list: a
     * language is offered only if the app can speak it. 2.7.0 offered ten and had
     * two, which is how a user ended up with an English app set to Hindi.
     */
    /**
     * The languages this build contains.
     *
     * A plain list, not a resource lookup: getIdentifier with a language qualifier is
     * unreliable across build tools, and a wrong answer here means offering a
     * language the app cannot speak - the 2.7.0 bug. The list is kept honest by a
     * test that fails if it disagrees with the `values-*` directories.
     */
    private fun availableLanguages(): List<LanguageOption> = LANGUAGE_OPTIONS

    /**
     * The language code in force, without a region.
     *
     * A device set to hi-IN reports "hi-IN", which never equals the "hi" in the list,
     * so no row looked selected and Hindi was offered as if it were not in use.
     */
    private fun currentLanguage(): String {
        val tag = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',')
        if (tag.isBlank()) return ""
        return runCatching { Locale.forLanguageTag(tag).language }.getOrDefault(tag)
    }

    private fun renderLanguages() {
        val list = findViewById<LinearLayout>(R.id.languageList)
        list.removeAllViews()

        val current = currentLanguage()

        list.addView(languageRow(
            tag = "",
            primary = "English",
            secondary = "Always available",
            selected = current.isBlank(),
        ))

        availableLanguages().forEach { option ->
            list.addView(languageRow(
                tag = option.locale,
                primary = option.displayName,
                secondary = option.englishName,
                selected = current.equals(option.locale, ignoreCase = true),
            ))
        }

        val count = availableLanguages().size
        findViewById<TextView>(R.id.languageStatus).text =
            resources.getQuantityString(R.plurals.language_available_count, count, count)
    }

    /**
     * One row: the language and a single action. No download: the translations are
     * part of the app, which is what lets every screen use them.
     */
    private fun languageRow(
        tag: String,
        primary: String,
        secondary: String,
        selected: Boolean,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
        }

        val text = TextView(this).apply {
            this.text = if (selected) "$primary  \u2713" else primary
            textSize = 15f
        }

        val sub = TextView(this).apply {
            this.text = secondary
            textSize = 11f
            setTextColor(0xFF666666.toInt())
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(text)
            addView(sub)
        }

        val action = Button(this).apply {
            this.text = if (selected) getString(R.string.language_in_use) else getString(R.string.language_use)
            isEnabled = !selected
            setOnClickListener { applyLanguage(tag) }
        }

        row.addView(column)
        row.addView(action)
        return row
    }

    /**
     * Hands the choice to the platform. `autoStoreLocales` in the manifest makes it
     * survive a restart, and on Android 13+ the same choice appears in the system's
     * App Languages screen, so it is not buried only here.
     */
    private fun applyLanguage(tag: String) {
        AppCompatDelegate.setApplicationLocales(localesFor(tag))

        // The system copies a channel's name when the channel is created and does not
        // update it on re-create, so a language change leaves the old name in Settings
        // until the channel is deleted - which would also discard the user's sound and
        // importance choices. Left alone deliberately rather than pretending otherwise.
        renderLanguages()
    }

    // ---------------- voice ----------------

    private fun wireVoice() {
        val settings = settingsRepo.load()

        when (VoiceGender.of(settings.voiceGender)) {
            VoiceGender.FEMALE -> findViewById<RadioButton>(R.id.voiceFemale).isChecked = true
            VoiceGender.MALE -> findViewById<RadioButton>(R.id.voiceMale).isChecked = true
            VoiceGender.ANY -> findViewById<RadioButton>(R.id.voiceAny).isChecked = true
        }

        findViewById<android.widget.RadioGroup>(R.id.voiceGenderGroup).setOnCheckedChangeListener { _, id ->
            val gender = when (id) {
                R.id.voiceFemale -> VoiceGender.FEMALE
                R.id.voiceMale -> VoiceGender.MALE
                else -> VoiceGender.ANY
            }
            settingsRepo.update { it.copy(voiceGender = gender.name) }
            applyVoice()
        }

        // The sliders run 0..150 and map to the engine's 0.5..2.0.
        findViewById<SeekBar>(R.id.pitchBar).apply {
            progress = Math.round((settings.voicePitch - 0.5f) * 100).coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SimpleSeekListener() {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    val pitch = 0.5f + value / 100f
                    findViewById<TextView>(R.id.pitchLabel).text =
                        "Pitch: " + String.format(Locale.ROOT, "%.2f", pitch)
                    applyVoice(pitchOverride = pitch)
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    // Saved once the finger lifts. Writing on every tick rewrote all
                    // thirty settings dozens of times per drag, and could overwrite a
                    // snooze the monitoring service had just set.
                    val pitch = 0.5f + bar.progress / 100f
                    settingsRepo.update { it.copy(voicePitch = pitch) }
                }
            })
        }

        findViewById<SeekBar>(R.id.rateBar).apply {
            // Rounded, not truncated: 0.9f - 0.5f is 0.39999998, which truncates to
            // 39 and puts the thumb one step left of the value actually saved.
            progress = Math.round((settings.voiceRate - 0.5f) * 100).coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SimpleSeekListener() {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    val rate = 0.5f + value / 100f
                    findViewById<TextView>(R.id.rateLabel).text =
                        "Speed: " + String.format(Locale.ROOT, "%.2f", rate)
                    applyVoice(rateOverride = rate)
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    val rate = 0.5f + bar.progress / 100f
                    settingsRepo.update { it.copy(voiceRate = rate) }
                }
            })
        }

        findViewById<TextView>(R.id.pitchLabel).text = "Pitch: ${"%.2f".format(settings.voicePitch)}"
        findViewById<TextView>(R.id.rateLabel).text = "Speed: ${"%.2f".format(settings.voiceRate)}"

        findViewById<Button>(R.id.testVoiceButton).setOnClickListener { speakSample() }
    }

    /** The locale the app is actually showing, for the voice preview. */
    private fun currentLocale(): Locale =
        LocaleResources.chosenLocale() ?: Locale.getDefault()

    private fun applyVoice(pitchOverride: Float? = null, rateOverride: Float? = null) {
        val engine = tts ?: return
        if (!ttsReady) return

        val settings = settingsRepo.load()
        val chosen = VoiceSelector.apply(
            engine,
            currentLocale(),
            VoiceGender.of(settings.voiceGender),
            pitchOverride ?: settings.voicePitch,
            rateOverride ?: settings.voiceRate,
        )
        log.write("VOICE: using $chosen")
        updateVoiceStatus(chosen)
    }

    private fun updateVoiceStatus(chosen: String? = null) {
        val view = findViewById<TextView>(R.id.voiceStatus) ?: return
        view.text = when {
            !ttsReady -> "The speech engine is not ready; the default voice will be used."
            chosen != null -> "Voice: $chosen"
            else -> "Voice: engine default"
        }
    }

    private fun speakSample() {
        val engine = tts ?: return
        if (!ttsReady) {
            findViewById<TextView>(R.id.languageStatus).text = "The speech engine is not ready yet."
            return
        }
        val settings = settingsRepo.load()
        VoiceSelector.apply(
            engine,
            currentLocale(),
            VoiceGender.of(settings.voiceGender),
            settings.voicePitch,
            settings.voiceRate,
        )
        val sample = getString(R.string.voice_sample)
        engine.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "language-test")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** SeekBar's listener has three methods; the two that are not used stay empty. */
    private open class SimpleSeekListener : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) = Unit
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) = Unit
    }
}
