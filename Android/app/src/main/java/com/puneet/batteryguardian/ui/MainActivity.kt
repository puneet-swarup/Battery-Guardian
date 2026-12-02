package com.puneet.batteryguardian.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.puneet.batteryguardian.BuildConfig
import com.puneet.batteryguardian.R
import com.puneet.batteryguardian.battery.BatteryReader
import com.puneet.batteryguardian.battery.BatterySnapshot
import com.puneet.batteryguardian.battery.BatteryStatus
import com.puneet.batteryguardian.core.BatteryHealth
import com.puneet.batteryguardian.core.BatteryHistoryAnalyzer
import com.puneet.batteryguardian.i18n.BundleRepository
import com.puneet.batteryguardian.i18n.Translator
import com.puneet.batteryguardian.core.BatteryHistoryFormatter
import com.puneet.batteryguardian.core.ChargeLimitResolver
import com.puneet.batteryguardian.core.HealthLabel
import com.puneet.batteryguardian.data.BatteryHistoryStore
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.notify.NotificationChannels
import com.puneet.batteryguardian.notify.NotificationHealthChecker
import com.puneet.batteryguardian.service.ServiceWatchdog
import com.puneet.batteryguardian.service.WatchdogAction
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.databinding.ActivityMainBinding
import com.puneet.batteryguardian.service.BatteryMonitorService
import com.puneet.batteryguardian.update.ApkInstaller
import com.puneet.batteryguardian.update.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Main screen: shows live battery state and health, and exposes the monitoring
 * controls. Analogous to MainWindow.xaml.cs in the Windows application.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var batteryReader: BatteryReader
    private lateinit var log: DiagnosticLog

    private var batteryReceiver: BroadcastReceiver? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsRepository = SettingsRepository(this)
        batteryReader = BatteryReader(this)
        log = DiagnosticLog.get(this)

        wireButtons()
        ensureNotificationPermission()
        applyTranslations()
    }

    /**
     * Applies the downloaded language to this screen.
     *
     * Only the screens that have been converted look their text up this way; the
     * rest still show the packaged English, which is why the language screen says
     * so instead of implying the whole app has changed.
     */
    private fun applyTranslations() {
        try {
            val settings = settingsRepository.load()
            val bundle = if (settings.languageTag.isBlank()) {
                null
            } else {
                BundleRepository(this).find(settings.languageTag)
            }
            val translator = Translator(this, bundle)

            binding.mainTitle.text = translator.text(R.string.main_title)
            binding.mainSubtitle.text = translator.text(R.string.main_subtitle)
            binding.settingsButton.text = translator.text(R.string.settings_button)
            binding.snoozeButton.text = translator.text(R.string.snooze_button)
            binding.exemptBatteryButton.text = translator.text(R.string.exempt_battery_button)
        } catch (t: Throwable) {
            // A missing or broken bundle must never stop the main screen opening.
            log.writeException("MainActivity.applyTranslations", t)
        }
    }

    override fun onResume() {
        super.onResume()
        applyTranslations()
        registerBatteryReceiver()
        refreshUi(batteryReader.read())
        refreshHealthBanner()
        runWatchdog()
    }

    override fun onPause() {
        unregisterBatteryReceiver()
        super.onPause()
    }

    private fun wireButtons() {
        binding.monitorToggleButton.setOnClickListener {
            val settings = settingsRepository.load()
            if (settings.monitoringEnabled) {
                BatteryMonitorService.stop(this)
                settingsRepository.setMonitoringEnabled(false)
            } else {
                BatteryMonitorService.start(this)
                settingsRepository.setMonitoringEnabled(true)
            }
            // Give the service a moment to reflect the change, then refresh.
            binding.root.postDelayed({ refreshUi(batteryReader.read()) }, 300)
        }

        binding.snoozeButton.setOnClickListener { showSnoozeDialog() }
        binding.exemptBatteryButton.setOnClickListener { requestBatteryExemption() }
        binding.settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.aboutButton.setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        binding.checkUpdateButton.setOnClickListener { checkForUpdateManually() }
        binding.historyButton.setOnClickListener {
            startActivity(android.content.Intent(this, ReportActivity::class.java))
        }
        binding.chargeLimitButton.setOnClickListener { showChargeLimitDialog() }
        binding.healthBannerDismiss.setOnClickListener { binding.healthBanner.visibility = View.GONE }
        binding.healthBannerAction.setOnClickListener { onHealthBannerAction() }
    }

    /** Shows the aggregated battery history summary. */
    private fun showHistoryDialog() {
        try {
            val settings = settingsRepository.load()
            val entries = BatteryHistoryStore(this).getAll()
            val stats = BatteryHistoryAnalyzer.analyze(
                entries,
                highZoneThreshold = settings.idealZoneHighPercent,
                lowZoneThreshold = settings.idealZoneLowPercent
            )
            val message = BatteryHistoryFormatter.format(
                stats,
                settings.idealZoneLowPercent,
                settings.idealZoneHighPercent
            )

            AlertDialog.Builder(this)
                .setTitle(R.string.history_dialog_title)
                .setMessage(message)
                .setPositiveButton(R.string.ok, null)
                .setNeutralButton(R.string.history_clear_button) { _, _ -> clearHistory() }
                .show()
        } catch (t: Throwable) {
            log.writeException("showHistoryDialog", t)
        }
    }

    private fun clearHistory() {
        try {
            BatteryHistoryStore(this).clear()
            Toast.makeText(this, R.string.history_empty, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            log.writeException("clearHistory", t)
        }
    }

    /**
     * Explains the device's charge-limit capability and, where supported,
     * deep-links the user to the OEM battery settings screen. Android does not
     * let third-party apps set the limit directly, so guidance is the honest
     * implementation of this feature.
     */
    private fun showChargeLimitDialog() {
        try {
            val support = ChargeLimitResolver.resolve(Build.MANUFACTURER)

            AlertDialog.Builder(this)
                .setTitle(R.string.charge_limit_dialog_title)
                .setMessage(support.guidance)
                .setPositiveButton(R.string.ok, null)
                .apply {
                    if (support.settingsAction != null) {
                        setNeutralButton(R.string.charge_limit_open_settings) { _, _ ->
                            openBatterySettings()
                        }
                    }
                }
                .show()
        } catch (t: Throwable) {
            log.writeException("showChargeLimitDialog", t)
        }
    }

    private fun openBatterySettings() {
        val intents = listOf(
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
            Intent("android.settings.BATTERY_SAVER_SETTINGS"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
                // Try the next fallback.
            }
        }
        Toast.makeText(this, R.string.error_generic, Toast.LENGTH_SHORT).show()
    }

    private fun registerBatteryReceiver() {
        if (batteryReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                    refreshUi(batteryReader.read())
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }
            batteryReceiver = receiver
        } catch (t: Throwable) {
            log.writeException("registerBatteryReceiver", t)
        }
    }

    private fun unregisterBatteryReceiver() {
        batteryReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Throwable) {
            }
        }
        batteryReceiver = null
    }

    private fun refreshUi(snapshot: BatterySnapshot) {
        val settings = settingsRepository.load()

        // Monitoring status.
        binding.monitoringStatus.setText(
            if (settings.monitoringEnabled) R.string.monitoring_on else R.string.monitoring_off
        )
        binding.monitorToggleButton.setText(
            if (settings.monitoringEnabled) R.string.stop_monitoring else R.string.start_monitoring
        )

        // Battery level.
        if (snapshot.percent >= 0) {
            binding.batteryPercent.text = String.format(Locale.US, "%d%%", snapshot.percent)
            binding.batteryProgress.progress = snapshot.percent
        } else {
            binding.batteryPercent.text = "--%"
            binding.batteryProgress.progress = 0
        }

        binding.batteryStatus.text = getString(statusStringRes(snapshot.status))

        // Health.
        val health = snapshot.health?.let {
            BatteryHealth.from(
                designCapacity = it.designCapacity ?: 0L,
                fullChargeCapacity = it.fullChargeCapacity ?: 0L
            )
        }
        updateHealthUi(health)

        // Snooze visibility.
        binding.snoozeButton.isEnabled = settings.monitoringEnabled
    }

    private fun updateHealthUi(health: BatteryHealth?) {
        if (health == null) {
            binding.healthValue.setText(R.string.battery_health_unavailable)
            binding.healthDetail.visibility = View.GONE
            return
        }

        val pct = health.healthPercent
        if (pct < 0) {
            binding.healthValue.setText(R.string.battery_health_unavailable)
            binding.healthDetail.visibility = View.GONE
            return
        }

        val labelRes = when (health.healthLabel) {
            HealthLabel.GOOD -> R.string.health_good
            HealthLabel.FAIR -> R.string.health_fair
            HealthLabel.POOR -> R.string.health_poor
            HealthLabel.UNAVAILABLE -> R.string.health_unavailable
        }
        binding.healthValue.text = String.format(Locale.US, "%d%% \u00B7 %s", pct, getString(labelRes))
        binding.healthDetail.visibility = View.VISIBLE
        binding.healthDetail.text = String.format(
            Locale.US,
            "%s: %d / %s: %d",
            getString(R.string.design_capacity_label), health.designCapacity,
            getString(R.string.full_charge_capacity_label), health.fullChargeCapacity
        )
    }

    private fun statusStringRes(status: BatteryStatus): Int = when (status) {
        BatteryStatus.CHARGING -> R.string.status_charging
        BatteryStatus.DISCHARGING -> R.string.status_discharging
        BatteryStatus.FULL -> R.string.status_full
        BatteryStatus.NOT_CHARGING -> R.string.status_not_charging
        BatteryStatus.UNKNOWN -> R.string.status_unknown
    }

    private fun showSnoozeDialog() {
        val options = arrayOf("30 minutes", "1 hour", "2 hours")
        val minutes = intArrayOf(30, 60, 120)
        AlertDialog.Builder(this)
            .setTitle(R.string.snooze_button)
            .setItems(options) { _, which ->
                BatteryMonitorService.snooze(this, minutes[which])
                Toast.makeText(
                    this,
                    getString(R.string.alert_snoozed_fmt, minutes[which]),
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun requestBatteryExemption() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            Toast.makeText(this, R.string.error_generic, Toast.LENGTH_SHORT).show()
            return
        }
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, R.string.monitoring_on, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            @Suppress("BATTERY_LIFE")
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (t: Throwable) {
            log.writeException("requestBatteryExemption", t)
            // Fall back to the general battery optimisation settings screen.
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                Toast.makeText(this, R.string.error_generic, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun checkForUpdateManually() {
        Toast.makeText(this, R.string.check_update_button, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { UpdateChecker(this@MainActivity).checkForUpdate() }
            if (info == null) {
                Toast.makeText(this@MainActivity, R.string.update_up_to_date, Toast.LENGTH_LONG).show()
                return@launch
            }

            val message = buildString {
                append(getString(R.string.update_available_fmt, info.latestVersion))
                if (info.releaseNotes.isNotBlank()) {
                    append("\n\n")
                    append(info.releaseNotes.take(500))
                }
            }

            AlertDialog.Builder(this@MainActivity)
                .setTitle(R.string.update_available_title)
                .setMessage(message)
                .setPositiveButton(R.string.update_open_release_button) { _, _ ->
                    openUrl(info.releaseUrl)
                }
                .apply {
                    if (info.downloadUrl != null) {
                        setNeutralButton(R.string.update_download_button) { _, _ ->
                            downloadUpdate(info.downloadUrl)
                        }
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun downloadUpdate(url: String) {
        if (!ApkInstaller.canRequestInstalls(this)) {
            Toast.makeText(this, R.string.error_generic, Toast.LENGTH_LONG).show()
        }
        Toast.makeText(this, R.string.update_download_button, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                ApkInstaller(this@MainActivity).downloadAndInstall(url)
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            log.writeException("openUrl", t)
        }
    }

    // ---- Phase 2: notification-health banner ----

    // Inspects device health and shows the highest-priority banner. The banner is
    // purely advisory; it never blocks the normal ui.
    private fun refreshHealthBanner() {
        try {
            val issues = NotificationHealthChecker.detect(this)
            val banner = HealthBannerPresenter.present(this, issues)
            if (banner == null) {
                binding.healthBanner.visibility = View.GONE
                return
            }
            binding.healthBannerTitle.text = banner.title
            binding.healthBannerMessage.text = banner.message
            binding.healthBannerAction.text = banner.actionLabel
            binding.healthBannerAction.tag = banner
            binding.healthBanner.visibility = View.VISIBLE
        } catch (t: Throwable) {
            log.writeException("refreshHealthBanner", t)
        }
    }

    // Executes the fix-it action chosen by the presenter.
    private fun onHealthBannerAction() {
        val banner = binding.healthBannerAction.tag as? HealthBanner ?: return
        when (banner.action) {
            BannerAction.OPEN_APP_NOTIFICATION_SETTINGS -> openAppNotificationSettings()
            BannerAction.OPEN_CHANNEL_SETTINGS ->
                openChannelNotificationSettings(banner.channelId ?: NotificationChannels.ALERTS)
            BannerAction.REQUEST_BATTERY_EXEMPTION -> requestBatteryExemption()
            BannerAction.NONE -> Unit
        }
    }

    private fun openAppNotificationSettings() {
        try {
            val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            startActivity(intent)
        } catch (t: Throwable) {
            log.writeException("openAppNotificationSettings", t)
            // Fall back to the general notification settings screen.
            try {
                startActivity(Intent("android.settings.NOTIFICATION_SETTINGS"))
            } catch (_: Throwable) {
                Toast.makeText(this, R.string.error_generic, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openChannelNotificationSettings(channelId: String) {
        try {
            val intent = Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            intent.putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, channelId)
            startActivity(intent)
        } catch (t: Throwable) {
            log.writeException("openChannelNotificationSettings", t)
            // Fall back to the app-level notification settings.
            openAppNotificationSettings()
        }
    }

    // ---- Phase 2: service watchdog ----

    // Compares the user's desired monitoring state with the service's actual
    // running state and corrects any drift (for example, the service killed by
    // aggressive OEM battery management). Runs on every resume, so a return to
    // the app recovers a dead watchman.
    private fun runWatchdog() {
        try {
            val desired = settingsRepository.load().monitoringEnabled
            // iNRunning is set by the service itself on start/stop. A mismatch means
            // the OS terminated the service without our consent.
            val running = BatteryMonitorService.isRunning
            when (ServiceWatchdog.resolve(desired, running)) {
                WatchdogAction.RESTART_SERVICE -> {
                    BatteryMonitorService.start(this)
                    Toast.makeText(this, R.string.health_service_restarted, Toast.LENGTH_SHORT).show()
                }
                WatchdogAction.STOP_SERVICE -> BatteryMonitorService.stop(this)
                WatchdogAction.NONE -> Unit
            }
        } catch (t: Throwable) {
            log.writeException("runWatchdog", t)
        }
    }
}
