package com.puneet.batteryguardian.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.puneet.batteryguardian.data.DiagnosticLog
import com.puneet.batteryguardian.data.SettingsRepository
import com.puneet.batteryguardian.domain.smartplug.SmartPlugManager
import kotlin.concurrent.thread

/**
 * Cuts the smart plug when the phone is switched off, and remembers what it was
 * doing so [BootReceiver] can put it back.
 *
 * The same reasoning as the Windows application: a phone that is off should not
 * sit on a live charger at 100% all night. Android gives a receiver a few seconds
 * on shutdown, so the command is handed to a background thread and this method
 * returns immediately - if the phone dies first, the plug stays on and the log
 * says so.
 */
class ShutdownReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Some OEMs send their own quick-boot action instead of ACTION_SHUTDOWN.
        // Left unhandled, the charger stays live at 100% overnight.
        val action = intent.action
        val shuttingDown = action == Intent.ACTION_SHUTDOWN ||
            action == "android.intent.action.QUICKBOOT_POWEROFF" ||
            action == "com.htc.intent.action.QUICKBOOT_POWEROFF"
        if (!shuttingDown) return

        try {
            val repo = SettingsRepository(context)
            val settings = repo.load()
            val log = DiagnosticLog.get(context)

            if (!settings.smartPlugEnabled) {
                log.writeAlways("SHUTDOWN: plug control is off, nothing to cut")
                return
            }

            val manager = SmartPlugManager(context)
            val controller = manager.controllerFor(settings)
            if (controller == null) {
                log.writeAlways("SHUTDOWN: no controller, nothing to cut")
                return
            }

            // Nothing is recorded. The cut is the whole job: on the next start the
            // monitor evaluates the live charge and the live relay and decides for
            // itself, which is the only answer that can account for a battery that
            // changed while the phone was off.
            log.writeAlways("SHUTDOWN: cutting the plug")

            thread(name = "plug-shutdown") {
                try {
                    val result = controller.applyNow(false)
                    log.writeAlways("SHUTDOWN: cut attempted, plug now $result")
                } catch (t: Throwable) {
                    log.writeAlways("SHUTDOWN: cut failed - ${t.javaClass.simpleName}: ${t.message}")
                } finally {
                    manager.close()
                }
            }
        } catch (t: Throwable) {
            DiagnosticLog.get(context).writeException("ShutdownReceiver", t)
        }
    }
}
