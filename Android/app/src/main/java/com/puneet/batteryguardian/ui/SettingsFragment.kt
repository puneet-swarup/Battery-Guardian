package com.puneet.batteryguardian.ui

import android.os.Bundle
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.puneet.batteryguardian.BuildConfig
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.Settings
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.data.tuya.TuyaCredentialStore
import com.puneet.batteryguardian.ui.pref.SliderInputPreference
import com.puneet.batteryguardian.ui.pref.TimePickerPreference
import com.puneet.batteryguardian.domain.signals.ThresholdPair
import com.puneet.batteryguardian.core.BatteryCore

/**
 * Preference screen backed by [SettingsRepository]. Reads current values into
 * the UI and writes every change back to SharedPreferences.
 *
 * Keys match res/xml/settings_preferences.xml exactly.
 */
class SettingsFragment : PreferenceFragmentCompat() {

    private lateinit var repository: SettingsRepository

    /** The screen the user lands on, kept so Back can return to it. */
    private var rootScreen: PreferenceScreen? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_preferences, rootKey)
        rootScreen = preferenceScreen
        repository = SettingsRepository(requireContext())

        val current = repository.load()
        bindLanguageEntry()
        bindHighThreshold(current)
        bindLowThreshold(current)
        bindRepeatInterval(current)
        bindSwitch("play_sound", current.playSound) { v -> save { it.copy(playSound = v) } }
        bindSwitch("speak_alert", current.speakAlert) { v -> save { it.copy(speakAlert = v) } }
        bindSwitch("show_notification", current.showNotification) { v -> save { it.copy(showNotification = v) } }
        bindSwitch("vibrate", current.vibrate) { v -> save { it.copy(vibrate = v) } }
        bindSwitch("auto_update", current.checkForUpdatesAutomatically) { v ->
            save { it.copy(checkForUpdatesAutomatically = v) }
        }
        bindSwitch("diagnostic_logging", current.diagnosticLoggingEnabled) { v ->
            DiagnosticLog.get(requireContext()).enabled = v
            save { it.copy(diagnosticLoggingEnabled = v) }
        }

        // ---- Quiet hours (feature 5) ----
        bindSwitch("quiet_hours_enabled", current.quietHoursEnabled) { v ->
            save { it.copy(quietHoursEnabled = v) }
        }
        bindTimePicker("quiet_hours_start", current.quietHoursStartMinutes) { v ->
            save { it.copy(quietHoursStartMinutes = v) }
        }
        bindTimePicker("quiet_hours_end", current.quietHoursEndMinutes) { v ->
            save { it.copy(quietHoursEndMinutes = v) }
        }
        bindSwitch("respect_dnd", current.respectDoNotDisturb) { v ->
            save { it.copy(respectDoNotDisturb = v) }
        }

        // ---- Battery history (feature 1) ----
        bindSwitch("history_enabled", current.historyEnabled) { v ->
            save { it.copy(historyEnabled = v) }
        }
        bindIdealZoneLow(current)
        bindIdealZoneHigh(current)

        bindSmartPlug(current)
 bindVersion()
    }

    /**
     * Opens a section when its heading is tapped.
     *
     * [androidx.preference.PreferenceFragmentCompat] does not do this by itself -
     * its default implementation is empty, which is why the headings looked dead.
     * The whole tree is already inflated and every listener is already bound, so
     * the sub-screen is simply displayed: re-inflating here would create fresh
     * Preference objects and silently drop those listeners.
     */
    override fun onNavigateToScreen(preferenceScreen: PreferenceScreen) {
        setPreferenceScreen(preferenceScreen)
    }

    /** True when it moved back to the section list, so the activity can skip finishing. */
    fun navigateBackToRoot(): Boolean {
        val root = rootScreen ?: return false
        if (preferenceScreen === root) return false
        setPreferenceScreen(root)
        return true
    }

    private fun bindLanguageEntry() {
        findPreference<Preference>("language_entry")?.setOnPreferenceClickListener {
            startActivity(android.content.Intent(requireContext(), LanguageActivity::class.java))
            true
        }
    }

    private fun bindHighThreshold(settings: Settings) {
        findPreference<SliderInputPreference>("high_threshold")?.apply {
            setValue(settings.highBatteryThreshold)
            // Reject a value at or below the current low threshold.
            setOnPreferenceChangeListener { _, newValue ->
                val v = (newValue as? Int) ?: return@setOnPreferenceChangeListener false
                // The engine needs the pair to be usable, not merely ordered: closer
                // than the minimum gap it returns Unknown forever, which turns every
                // alert and every plug switch off without saying so.
                val low = repository.load().lowBatteryThreshold
                if (BatteryCore.validateThresholds(v, low, ThresholdPair.DEFAULT_MARGIN) != 0) {
                    toast(R.string.settings_threshold_gap)
                    return@setOnPreferenceChangeListener false
                }
                save { it.copy(highBatteryThreshold = v) }
                true
            }
        }
    }

    private fun bindLowThreshold(settings: Settings) {
        findPreference<SliderInputPreference>("low_threshold")?.apply {
            setValue(settings.lowBatteryThreshold)
            setOnPreferenceChangeListener { _, newValue ->
                val v = (newValue as? Int) ?: return@setOnPreferenceChangeListener false
                val high = repository.load().highBatteryThreshold
                if (BatteryCore.validateThresholds(high, v, ThresholdPair.DEFAULT_MARGIN) != 0) {
                    toast(R.string.settings_threshold_gap)
                    return@setOnPreferenceChangeListener false
                }
                save { it.copy(lowBatteryThreshold = v) }
                true
            }
        }
    }

    private fun bindRepeatInterval(settings: Settings) {
        findPreference<EditTextPreference>("repeat_interval")?.apply {
            text = settings.alertRepeatIntervalSeconds.toString()
            summary = settings.alertRepeatIntervalSeconds.toString()
            setOnBindEditTextListener { editText ->
                // Ensure the typed value is clearly visible against the dark dialog.
                editText.setSelectAllOnFocus(true)
            }
            setOnPreferenceChangeListener { pref, newValue ->
                val v = (newValue as? String)?.trim()?.toIntOrNull()
                    ?: return@setOnPreferenceChangeListener false
                if (v < 30 || v > 7200) return@setOnPreferenceChangeListener false
                (pref as EditTextPreference).summary = v.toString()
                save { it.copy(alertRepeatIntervalSeconds = v) }
                true
            }
        }
    }

    /**
     * Binds a [TimePickerPreference] backed by minutes-since-midnight. The user
     * interacts with a native clock dialog ("HH:mm"); the stored value stays in
     * minutes so the rest of the app is unchanged. Rejects a selection that would
     * make the quiet-hours window start and end at the same time.
     */
    private fun bindTimePicker(key: String, currentMinutes: Int, onChange: (Int) -> Unit) {
        findPreference<TimePickerPreference>(key)?.apply {
            setValue(currentMinutes)
            setOnPreferenceChangeListener { _, newValue ->
                val v = (newValue as? Int) ?: return@setOnPreferenceChangeListener false
                val settings = repository.load()
                val conflict = when (key) {
                    "quiet_hours_start" -> v == settings.quietHoursEndMinutes
                    "quiet_hours_end" -> v == settings.quietHoursStartMinutes
                    else -> false
                }
                if (conflict) return@setOnPreferenceChangeListener false
                onChange(v)
                true
            }
        }
    }

    private fun bindIdealZoneLow(settings: Settings) {
        findPreference<SliderInputPreference>("ideal_zone_low")?.apply {
            setValue(settings.idealZoneLowPercent)
            setOnPreferenceChangeListener { _, newValue ->
                val v = (newValue as? Int) ?: return@setOnPreferenceChangeListener false
                if (v >= repository.load().idealZoneHighPercent) {
                    return@setOnPreferenceChangeListener false
                }
                save { it.copy(idealZoneLowPercent = v) }
                true
            }
        }
    }

    private fun bindIdealZoneHigh(settings: Settings) {
        findPreference<SliderInputPreference>("ideal_zone_high")?.apply {
            setValue(settings.idealZoneHighPercent)
            setOnPreferenceChangeListener { _, newValue ->
                val v = (newValue as? Int) ?: return@setOnPreferenceChangeListener false
                if (v <= repository.load().idealZoneLowPercent) {
                    return@setOnPreferenceChangeListener false
                }
                save { it.copy(idealZoneHighPercent = v) }
                true
            }
        }
    }

    private fun bindSwitch(key: String, current: Boolean, onChange: (Boolean) -> Unit) {
        findPreference<SwitchPreferenceCompat>(key)?.apply {
            isChecked = current
            setOnPreferenceChangeListener { _, newValue ->
                onChange(newValue as Boolean)
                true
            }
        }
    }

    private fun bindVersion() {
        findPreference<Preference>("version")?.apply {
            summary = getString(
                R.string.about_version_fmt,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE
            )
            isSelectable = false
        }
    }

    private fun bindSmartPlug(current: Settings) {
 bindSwitch("sp_enabled", current.smartPlugEnabled) { v -> save { it.copy(smartPlugEnabled = v) } }
 bindText("sp_device_id", current.smartPlugDeviceId) { v -> save { it.copy(smartPlugDeviceId = v) } }
 bindText("sp_host", current.smartPlugHost) { v -> save { it.copy(smartPlugHost = v) } }
 bindInt("sp_port", current.smartPlugPort) { v -> save { it.copy(smartPlugPort = v) } }
 bindInt("sp_dp", current.smartPlugRelayDp) { v -> save { it.copy(smartPlugRelayDp = v) } }
 // The plug follows the High and Low levels above; it no longer has its own.
 val credStore = TuyaCredentialStore(requireContext())
 findPreference<EditTextPreference>("sp_local_key")?.apply {
 summary = if (credStore.hasKey()) getString(R.string.settings_plug_key_stored)
  else getString(R.string.settings_plug_key_not_set)
 setOnPreferenceChangeListener { pref, newValue ->
 val v = (newValue as? String)?.trim().orEmpty()
 // The Keystore can throw on a device whose keystore was reset or
 // whose vendor implementation is broken. Unguarded, that escaped the
 // preference listener and crashed the settings screen.
 val failure = runCatching {
  if (v.isEmpty()) credStore.clear() else credStore.save(v)
 }.exceptionOrNull()
 if (failure != null) {
  DiagnosticLog.get(requireContext()).writeException("settings.saveLocalKey", failure)
  toast(R.string.settings_plug_key_failed)
 }
 (pref as EditTextPreference).summary = when {
  failure != null -> getString(R.string.settings_plug_key_failed)
  credStore.hasKey() -> getString(R.string.settings_plug_key_stored)
  else -> getString(R.string.settings_plug_key_not_set)
 }
 false
 }
 }
 }

 private fun bindText(key: String, current: String, onChange: (String) -> Unit) {
 findPreference<EditTextPreference>(key)?.apply {
 text = current
 summary = current
 setOnPreferenceChangeListener { pref, newValue ->
 val v = (newValue as? String)?.trim().orEmpty()
 (pref as EditTextPreference).summary = v
 onChange(v)
 true
 }
 }
 }

 private fun bindInt(key: String, current: Int, onChange: (Int) -> Unit) {
 findPreference<EditTextPreference>(key)?.apply {
 text = current.toString()
 summary = current.toString()
 setOnPreferenceChangeListener { pref, newValue ->
 val v = (newValue as? String)?.trim()?.toIntOrNull() ?: return@setOnPreferenceChangeListener false
 (pref as EditTextPreference).summary = v.toString()
 onChange(v)
 true
 }
 }
 }

 private fun bindSlider(key: String, current: Int, onChange: (Int) -> Unit) {
 findPreference<SliderInputPreference>(key)?.apply {
 setValue(current)
 setOnPreferenceChangeListener { _, newValue ->
 val v = (newValue as? Int) ?: return@setOnPreferenceChangeListener false
 onChange(v)
 true
 }
 }
 }

 /**
  * Tells the user why a value was refused. A slider that silently springs back
  * looks broken.
  */
 private fun toast(resId: Int) {
  android.widget.Toast.makeText(requireContext(), resId, android.widget.Toast.LENGTH_SHORT).show()
 }

 private fun save(transform: (Settings) -> Settings) {
        try {
            repository.update(transform)
        } catch (t: Throwable) {
            DiagnosticLog.get(requireContext()).writeException("SettingsFragment.save", t)
        }
    }

}
