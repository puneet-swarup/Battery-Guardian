package com.puneet.batteryguardian.ui

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.i18n.BundleCatalogue
import com.puneet.batteryguardian.i18n.BundleRepository
import com.puneet.batteryguardian.i18n.OfferedLanguage
import com.puneet.batteryguardian.i18n.VoiceGender
import com.puneet.batteryguardian.i18n.VoiceSelector
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Language and voice.
 *
 * Languages are not packaged: English is in the app, everything else is a small
 * file downloaded on request and kept on the device. The picker shows what is
 * installed and what can be fetched, and never blocks on the network.
 */
class LanguageActivity : AppCompatActivity() {

    private val log by lazy { DiagnosticLog.get(this) }
    private val settingsRepo by lazy { SettingsRepository(this) }
    private val bundles by lazy { BundleRepository(this) }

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

    private fun renderLanguages() {
        val list = findViewById<LinearLayout>(R.id.languageList)
        list.removeAllViews()

        val settings = settingsRepo.load()
        val installed = bundles.installed().associateBy { it.locale.lowercase() }

        list.addView(languageRow(
            tag = "",
            primary = "English",
            secondary = "Always available",
            installed = true,
            selected = settings.languageTag.isBlank(),
        ))

        BundleCatalogue.languages.forEach { offered ->
            val isInstalled = installed.containsKey(offered.locale.lowercase())
            list.addView(languageRow(
                tag = offered.locale,
                primary = offered.displayName,
                secondary = offered.englishName + if (isInstalled) " · downloaded" else " · not downloaded",
                installed = isInstalled,
                selected = settings.languageTag.equals(offered.locale, ignoreCase = true),
            ))
        }

        val downloaded = installed.size
        findViewById<TextView>(R.id.languageStatus).text =
            if (downloaded == 0) "No languages downloaded yet."
            else "$downloaded language${if (downloaded == 1) "" else "s"} downloaded."
    }

    /**
     * One row: the language, what it is, and one button whose meaning depends on
     * whether the file is here - use it, or fetch it and then use it.
     */
    private fun languageRow(
        tag: String,
        primary: String,
        secondary: String,
        installed: Boolean,
        selected: Boolean,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
        }

        val text = TextView(this).apply {
            this.text = if (selected) "$primary  ✓" else primary
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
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
            this.text = when {
                selected -> "In use"
                installed -> "Use"
                else -> "Download"
            }
            isEnabled = !selected
            setOnClickListener {
                if (installed || tag.isEmpty()) {
                    applyLanguage(tag)
                } else {
                    download(tag)
                }
            }
        }

        row.addView(column)
        row.addView(action)
        return row
    }

    private fun download(locale: String) {
        val offered = BundleCatalogue.find(locale) ?: return
        setStatus("Downloading ${offered.englishName}…")

        thread(name = "language-download") {
            val bundle = bundles.installFromUrl(offered.locale, offered.url)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (bundle == null) {
                    setStatus("Could not download ${offered.englishName}: ${bundles.lastError}")
                } else {
                    applyLanguage(offered.locale)
                }
            }
        }
    }

    private fun applyLanguage(tag: String) {
        settingsRepo.update { it.copy(languageTag = tag) }
        renderLanguages()
        setStatus(
            if (tag.isEmpty()) {
                "English in use."
            } else {
                "Language set. The main screen is translated; the other screens are still being converted."
            }
        )
    }

    private fun setStatus(message: String) {
        findViewById<TextView>(R.id.languageStatus).text = message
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

    private fun currentLocale(): Locale {
        val tag = settingsRepo.load().languageTag
        return if (tag.isBlank()) Locale.getDefault() else Locale.forLanguageTag(tag)
    }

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
            setStatus("The speech engine is not ready yet.")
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
