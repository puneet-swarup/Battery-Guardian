package com.puneet.batteryguardian.service

import android.content.Context
import com.puneet.batteryguardian.battery.BatterySnapshot
import com.puneet.batteryguardian.core.AlertEvaluator
import com.puneet.batteryguardian.domain.signals.BatteryBand
import com.puneet.batteryguardian.domain.signals.ThresholdMonitor
import com.puneet.batteryguardian.domain.signals.ThresholdPair
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.notify.AlertSink
import java.time.Instant

/**
 * Central alert state machine. It receives battery snapshots, decides whether an
 * alert should be active (via the pure [AlertEvaluator]) and applies repeat and
 * snooze rules before delegating to [AlertNotifier].
 *
 * This is the Android analogue of MainWindow.EvaluateAlerts + the alarm timer
 * in the Windows app. It is deliberately free of Android UI types so it can be
 * unit tested with a fake notifier and a fixed clock.
 */
class AlertCoordinator(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val notifier: AlertSink,
    private val clock: () -> Instant = { Instant.now() },
    /**
     * Returns true when audible channels (sound, speech, vibration) should be
     * suppressed for the current moment (quiet hours / Do Not Disturb). Injected
     * so the coordinator stays free of Android APIs and fully testable.
     */
    private val isAudibleSuppressed: () -> Boolean = { false }
) {

    private val log = DiagnosticLog.get(context)

    private var highAlertActive = false
    private var lowAlertActive = false
    private var lastAlertAtMillis: Long = 0L

    /** Whether the previous evaluation found the user snoozed. */
    private var wasSnoozed: Boolean = false
    private var currentMessage: String = ""

    /** The band the alert levels were in last time, so a crossing can be seen. */
    private var lastBand: BatteryBand = BatteryBand.UNKNOWN

    /**
     * Evaluates a snapshot and, when appropriate, fires an alert. Returns the
     * resulting [EvaluationResult] so callers (e.g. the service) can update the
     * ongoing notification.
     */
    fun onBatterySnapshot(snapshot: BatterySnapshot): EvaluationResult {
        val settings = settingsRepository.load()

        // One reading, classified once. The comparison with the levels lives in
        // ThresholdMonitor and nowhere else; this coordinator only knows what an
        // alert means.
        val signal = ThresholdMonitor.evaluate(
            batteryPercent = snapshot.percent,
            readingUsable = snapshot.percent >= 0,
            pair = ThresholdPair(settings.highBatteryThreshold, settings.lowBatteryThreshold),
            previous = lastBand
        )
        lastBand = signal.band

        val state = AlertEvaluator.evaluate(
            batteryPercent = snapshot.percent,
            band = signal.band,
            isOnAcPower = snapshot.isOnAcPower
        )

        val wasHigh = highAlertActive
        val wasLow = lowAlertActive

        highAlertActive = state.highAlertShouldBeActive
        lowAlertActive = state.lowAlertShouldBeActive

        val message = state.activeMessage

        if (!highAlertActive && !lowAlertActive) {
            // No active alert: reset repeat bookkeeping.
            currentMessage = ""
            lastAlertAtMillis = 0L
            log.write("Evaluation: no alert active")
            return EvaluationResult(
                snapshot = snapshot,
                alertActive = false,
                message = "",
                alertFired = false
            )
        }

        // A new alert condition started (high or low transitioned on).
        val newCondition = (highAlertActive && !wasHigh) || (lowAlertActive && !wasLow)
        if (newCondition) {
            currentMessage = message
            lastAlertAtMillis = 0L
        } else if (message.isNotBlank()) {
            currentMessage = message
        }

        // Snooze check.
        val snoozedNow = settings.isSnoozed(clock())
        if (!snoozedNow && wasSnoozed) {
            // The snooze has just lifted. Reset the repeat clock so the alert is due
            // now rather than after the remainder of the interval - the user asked to
            // be told again when the snooze ended, and Windows behaves this way.
            lastAlertAtMillis = 0L
        }
        wasSnoozed = snoozedNow

        if (snoozedNow) {
            log.write("Evaluation: alert active but snoozed")
            return EvaluationResult(
                snapshot = snapshot,
                alertActive = true,
                message = currentMessage,
                alertFired = false,
                snoozed = true
            )
        }

        val nowMillis = clock().toEpochMilli()
        val repeatMillis = settings.alertRepeatIntervalSeconds * 1000L
        val dueForRepeat = lastAlertAtMillis == 0L || (nowMillis - lastAlertAtMillis) >= repeatMillis

        var fired = false
        if (dueForRepeat && currentMessage.isNotBlank()) {
            val suppressed = isAudibleSuppressed()
            notifier.notify(currentMessage, settings, suppressAudible = suppressed)
            lastAlertAtMillis = nowMillis
            fired = true
            log.write(
                "Evaluation: fired alert '$currentMessage'" +
                    if (suppressed) " (audible suppressed)" else ""
            )
        }

        return EvaluationResult(
            snapshot = snapshot,
            alertActive = true,
            message = currentMessage,
            alertFired = fired,
            snoozed = false
        )
    }

    /** Clears active-alert bookkeeping (e.g. when monitoring stops). */
    fun reset() {
        highAlertActive = false
        lowAlertActive = false
        lastAlertAtMillis = 0L
        currentMessage = ""
        wasSnoozed = false
    }

    fun isAlertActive(): Boolean = highAlertActive || lowAlertActive

    data class EvaluationResult(
        val snapshot: BatterySnapshot,
        val alertActive: Boolean,
        val message: String,
        val alertFired: Boolean,
        val snoozed: Boolean = false
    )
}
