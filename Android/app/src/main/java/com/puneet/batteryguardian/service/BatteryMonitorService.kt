package com.puneet.batteryguardian.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.puneet.batteryguardian.battery.BatteryReader
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.Settings
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.notify.AlertNotifier
import com.puneet.batteryguardian.core.BatteryHistoryEntry
import com.puneet.batteryguardian.core.QuietHoursEvaluator
import com.puneet.batteryguardian.data.BatteryHistoryStore
import com.puneet.batteryguardian.data.NotificationDndDetector
import com.puneet.batteryguardian.data.SettingsQuietHoursProvider
import com.puneet.batteryguardian.notify.NotificationChannels
import com.puneet.batteryguardian.widget.BatteryWidgetProvider
import com.puneet.batteryguardian.domain.signals.BatteryBand
import com.puneet.batteryguardian.domain.signals.ThresholdMonitor
import com.puneet.batteryguardian.domain.signals.ThresholdPair
import com.puneet.batteryguardian.domain.smartplug.SmartPlugFailurePolicy
import com.puneet.batteryguardian.domain.smartplug.SmartPlugManager
import com.puneet.batteryguardian.update.UpdateCheckPolicy
import com.puneet.batteryguardian.update.UpdateCheckReceiver
import java.time.Instant
import kotlin.concurrent.thread

/**
 * Foreground service that keeps battery monitoring alive under Android's
 * background execution limits. It registers the battery receiver, evaluates
 * alerts on every change and mirrors the current level into the ongoing
 * notification.
 *
 * This is the Android replacement for the Windows app's always-running tray
 * process and DispatcherTimer.
 */
class BatteryMonitorService : Service() {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var notifier: AlertNotifier
    private lateinit var coordinator: AlertCoordinator
    private lateinit var batteryReader: BatteryReader
    private lateinit var log: DiagnosticLog
    private lateinit var historyStore: BatteryHistoryStore
    private lateinit var quietHoursEvaluator: QuietHoursEvaluator
 private lateinit var smartPlugManager: SmartPlugManager

 private val plugEvaluationInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
 private var lastUpdateCheckAttempt: Instant? = null

 @Volatile
 private var plugFailureNotified = false

 /** The band the plug levels were in last time. */
 @Volatile
 private var plugBand: BatteryBand = BatteryBand.UNKNOWN
    private var lastHistoryWriteMillis: Long = 0L

    private var receiver: BatteryStateReceiver? = null
    private var started = false

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        notifier = AlertNotifier(this)
        batteryReader = BatteryReader(this)
        historyStore = BatteryHistoryStore(this)

        // Quiet-hours evaluation is composed from injected abstractions so it
        // stays pure and testable. The schedule provider reads settings lazily.
        quietHoursEvaluator = QuietHoursEvaluator(
            scheduleProvider = SettingsQuietHoursProvider { settingsRepository.load() },
            dndDetector = NotificationDndDetector(this)
        )

        coordinator = AlertCoordinator(
            context = this,
            settingsRepository = settingsRepository,
            notifier = notifier,
            isAudibleSuppressed = {
                val settings = settingsRepository.load()
                if (settings.respectDoNotDisturb) {
                    quietHoursEvaluator.isAudibleAlertSuppressed()
                } else {
                    quietHoursEvaluator.isWithinQuietHours()
                }
            }
        )
        log = DiagnosticLog.get(this)
        NotificationChannels.ensureCreated(this)
 smartPlugManager = SmartPlugManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rawSnooze = intent?.getIntExtra(EXTRA_SNOOZE_MINUTES, ServiceActionPlan.DEFAULT_SNOOZE_MINUTES)
            ?: ServiceActionPlan.DEFAULT_SNOOZE_MINUTES
        val plan = ServiceActionPlan.resolve(intent?.action, rawSnooze)

        when (plan.action) {
            ServiceAction.STOP -> {
                // Arrived via PendingIntent.getForegroundService() from the
                // notification shade. Android requires startForeground() to be
                // called promptly even for a stop request, otherwise it raises
                // RemoteServiceException and kills the process. Post the
                // notification first, then tear everything down.
                ensureForeground()
                stopMonitoring()
                return START_NOT_STICKY
            }
            ServiceAction.SNOOZE -> {
                // Honour the duration chosen in the UI; fall back to the default
                // when the extra is missing or nonsensical.
                // Same foreground-contract requirement as STOP.
                ensureForeground()
                snooze(plan.snoozeMinutes)
                return START_STICKY
            }
            ServiceAction.START -> {
                startMonitoring()
                return START_STICKY
            }
        }
    }

    /**
     * Guarantees the service is in the foreground state. Called on the action
     * paths because a start initiated by PendingIntent.getForegroundService()
     * obliges the service to call startForeground() within a few seconds, or
     * the OS raises RemoteServiceException and kills the process.
     *
     * Safe to call repeatedly: re-posting the same notification id simply
     * updates the existing foreground notification. Never throws.
     */
    private fun ensureForeground() {
        try {
            // The type must be passed explicitly on API 29+: a service declared
            // specialUse that calls the two-argument overload is started as the
            // wrong type and is rejected on 34+.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    OngoingNotification.NOTIF_ID_SERVICE,
                    OngoingNotification.build(this, batteryReader.read()),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(
                    OngoingNotification.NOTIF_ID_SERVICE,
                    OngoingNotification.build(this, batteryReader.read())
                )
            }
        } catch (t: Throwable) {
            log.writeException("ensureForeground", t)
        }
    }

    private fun startMonitoring() {
        if (!started) {
            try {
                // Must post the foreground notification promptly or the OS kills us.
                startForeground(OngoingNotification.NOTIF_ID_SERVICE, OngoingNotification.build(this, batteryReader.read()))
            } catch (t: Throwable) {
                log.writeException("startForeground", t)
                stopSelf()
                return
            }

            receiver = BatteryStateReceiver { snapshot ->
                recordHistory(snapshot)
                val result = coordinator.onBatterySnapshot(snapshot)
                OngoingNotification.update(this, result.snapshot)
                BatteryWidgetProvider.refreshAll(this)
 evaluateSmartPlug(snapshot)
 maybeCheckForUpdates()
            }

            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    registerReceiver(receiver, filter)
                }
            } catch (t: Throwable) {
                log.writeException("registerReceiver", t)
            }

            settingsRepository.setMonitoringEnabled(true)
            started = true
            isRunning = true
            log.write("Monitoring started")
        }

        // Immediate first evaluation against the sticky battery intent.
        evaluateNow()
    }

    /**
     * Records a battery reading into the history store at most once per five
     * minutes, keeping the file small while still capturing trends. Honors the
     * user's historyEnabled setting and ignores unknown readings.
     */
    private fun recordHistory(snapshot: com.puneet.batteryguardian.battery.BatterySnapshot) {
        try {
            if (snapshot.percent < 0) return
            if (!settingsRepository.load().historyEnabled) return

            val now = System.currentTimeMillis()
            if (now - lastHistoryWriteMillis < HISTORY_WRITE_INTERVAL_MILLIS) return
            lastHistoryWriteMillis = now

            historyStore.append(
                BatteryHistoryEntry(
                    utc = Instant.ofEpochMilli(now),
                    percent = snapshot.percent,
                    isOnAcPower = snapshot.isOnAcPower
                )
            )
        } catch (t: Throwable) {
            log.writeException("recordHistory", t)
        }
    }

    private fun evaluateNow() {
        try {
            val snapshot = batteryReader.read()
            val result = coordinator.onBatterySnapshot(snapshot)
            OngoingNotification.update(this, result.snapshot)
        } catch (t: Throwable) {
            log.writeException("evaluateNow", t)
        }
    }

    private fun snooze(minutes: Int) {
        val until = Instant.now().plusSeconds(minutes * 60L)
        settingsRepository.setSnoozedUntil(until)
        log.write("Snoozed until $until")
        evaluateNow()
    }

    private fun stopMonitoring() {
        try {
            receiver?.let {
                try {
                    unregisterReceiver(it)
                } catch (_: Throwable) {
                }
            }
        } finally {
            receiver = null
        }
        coordinator.reset()
        settingsRepository.setMonitoringEnabled(false)
        started = false
        isRunning = false
        log.write("Monitoring stopped")
 smartPlugManager.close()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Android 15+ stops a `dataSync` foreground service after 6 hours in 24, and
     * kills the process if it does not stop itself. An always-on monitor runs into
     * this on its first full day; stopping cleanly and letting the watchdog restart
     * it is the only behaviour that does not crash.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        // log is lateinit; the timeout could in principle arrive before onCreate.
        if (::log.isInitialized) log.writeAlways("MONITOR: foreground service timeout, stopping cleanly")
        stopMonitoring()
        stopSelf()
    }

    override fun onDestroy() {
        // The watchdog asks isRunning. If the system destroys the service and the
        // process survives, leaving this true means nothing ever restarts it.
        isRunning = false
        try {
            receiver?.let {
                try {
                    unregisterReceiver(it)
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
        notifier.release()
 smartPlugManager.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * The update check used to be unreachable: UpdateCheckReceiver was declared
     * in the manifest and nothing ever sent it the broadcast, so the automatic
     * check never ran. Trigger it from the battery broadcast, gated by the
     * policy so it fires at most once a day.
     */
    private fun maybeCheckForUpdates() {
        try {
            val now = Instant.now()
            val settings = settingsRepository.load()
            if (!UpdateCheckPolicy.isDue(settings, now)) return

            // Battery broadcasts keep arriving between firing the check and the
            // receiver writing its timestamp. Do not fire twice in that gap.
            val lastAttempt = lastUpdateCheckAttempt
            if (lastAttempt != null && java.time.Duration.between(lastAttempt, now).toMinutes() < 10) return

            lastUpdateCheckAttempt = now
            sendBroadcast(android.content.Intent(this, UpdateCheckReceiver::class.java))
        } catch (t: Throwable) {
            log.writeException("maybeCheckForUpdates", t)
        }
    }

    /**
     * A snooze silences the reminders, not the protection, so a command that did
     * not reach the plug is reported once - quietly, without sound - even while
     * a snooze is running. One notice per outage, not one per reading.
     */
    private fun reportPlugFailure(error: String?, settings: Settings) {
        try {
            if (SmartPlugFailurePolicy.shouldNotify(error, settings.isSnoozed(), plugFailureNotified)) {
                plugFailureNotified = true
                notifier.notify(
                    "The smart plug did not respond, so the charger was not switched.",
                    settings,
                    suppressAudible = true
                )
            } else if (error.isNullOrBlank()) {
                plugFailureNotified = false
            }
        } catch (t: Throwable) {
            log.writeException("reportPlugFailure", t)
        }
    }

    /**
     * Runs the smart-plug decision for one battery reading.
     *
     * Snooze is deliberately not consulted here. A snooze means "stop telling
     * me", not "stop protecting me": the reminders go quiet and the plug carries
     * on switching the charger. Checking the snooze here would quietly turn it
     * into a way to disable the protection.
     */
    private fun evaluateSmartPlug(snapshot: com.puneet.batteryguardian.battery.BatterySnapshot) {
 val settings = settingsRepository.load()
 // A key that cannot be parsed throws, and this runs inside a broadcast: the
 // exception would escape onReceive and crash the app on every battery change.
 // A bad key means "no plug", not "no app".
 val controller = runCatching { smartPlugManager.controllerFor(settings) }
  .onFailure { log.writeException("evaluateSmartPlug.controller", it) }
  .getOrNull()

 if (controller == null) {
  // No plug configured. The band is dropped rather than kept: re-enabling the plug
  // later would otherwise apply hysteresis to a reading from an arbitrary earlier
  // time - a HIGH held from 96% would switch the charger off at 92%.
  plugBand = BatteryBand.UNKNOWN
  return
 }

 // One reading, classified once, against the plug's own levels.
 val signal = ThresholdMonitor.evaluate(
  batteryPercent = snapshot.percent,
  readingUsable = snapshot.percent >= 0,
  pair = ThresholdPair(settings.highBatteryThreshold, settings.lowBatteryThreshold),
  previous = plugBand
 )
 plugBand = signal.band
 val band = signal.band

 // One evaluation at a time, and drop the rest. Spawning a thread per reading
 // let them pile up behind a plug that was slow or unreachable, so the app
 // acted on readings that were minutes old.
 if (!plugEvaluationInFlight.compareAndSet(false, true)) return

 thread(name = "smartplug-eval") {
  try {
   controller.evaluate(band)
   reportPlugFailure(controller.lastError, settings)
  } catch (t: Throwable) {
   log.writeException("evaluateSmartPlug", t)
  } finally {
   plugEvaluationInFlight.set(false)
  }
 }
 }

 companion object {
        const val ACTION_START = "com.puneet.batteryguardian.action.START"
        const val ACTION_STOP = "com.puneet.batteryguardian.action.STOP"
        const val ACTION_SNOOZE = "com.puneet.batteryguardian.action.SNOOZE"
        const val EXTRA_SNOOZE_MINUTES = "minutes"
        private const val HISTORY_WRITE_INTERVAL_MILLIS = 5 * 60 * 1000L

        // Live running flag observable by the activity watchdog. True while the
        // foreground monitor is active in this process. Used to detect a service
        // killed by aggressive OEM battery management while the app was in
        // the background.
        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, BatteryMonitorService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            // Start via startForegroundService so the service may legally call
            // startForeground() from a background context (e.g. after the
            // process was reclaimed while monitoring was active).
            val intent = Intent(context, BatteryMonitorService::class.java).setAction(ACTION_STOP)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Throwable) {
            }
        }

        fun snooze(context: Context, minutes: Int) {
            val intent = Intent(context, BatteryMonitorService::class.java).setAction(ACTION_SNOOZE)
            intent.putExtra(EXTRA_SNOOZE_MINUTES, minutes)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Throwable) {
            }
        }
    }
}
