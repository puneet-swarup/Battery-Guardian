package com.puneet.batteryguardian.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.SettingsRepository

/**
 * Restarts battery monitoring after the device boots or after the app is
 * replaced by an update, if the user had monitoring enabled.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        try {
            val repo = SettingsRepository(context)
            val settings = repo.load()

            if (settings.monitoringEnabled) {
                DiagnosticLog.get(context).write("BootReceiver: restarting monitoring")
                BatteryMonitorService.start(context)
            }

            // Nothing is restored on boot. Starting the service is enough: its
            // first evaluation reads the live charge and the live relay and
            // decides, instead of reinstating a state from before the phone went
            // off.
        } catch (t: Throwable) {
            DiagnosticLog.get(context).writeException("BootReceiver", t)
        }
    }
}
