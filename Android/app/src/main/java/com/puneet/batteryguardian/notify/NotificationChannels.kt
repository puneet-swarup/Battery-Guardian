package com.puneet.batteryguardian.notify

import com.puneet.batteryguardian.R

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * Creates the notification channels required since Android 8 (API 26).
 * Safe to call repeatedly - creating an existing channel is a no-op.
 */
object NotificationChannels {

    const val ALERTS = "bg_alerts"
    const val SERVICE = "bg_service"

    fun ensureCreated(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val alerts = NotificationChannel(
            ALERTS,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_channel_description)
            enableVibration(true)
        }

        val service = NotificationChannel(
            SERVICE,
            context.getString(R.string.notification_channel_service_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_service_description)
            setShowBadge(false)
        }

        manager.createNotificationChannel(alerts)
        manager.createNotificationChannel(service)
    }
}
