package com.locationalarm.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Fires recurring trips at their scheduled time and re-arms schedules after reboot / app update. */
class AlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_SCHEDULE = "com.locationalarm.app.SCHEDULE"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Alarms.rescheduleAll(context)
            ACTION_SCHEDULE -> {
                val id = intent.getIntExtra("sid", -1)
                val s = Store(context).schedule(id) ?: return
                Alarms.scheduleOne(context, s) // arm the next occurrence first
                if (!s.enabled) return
                val trip = s.trip.copy(id = System.currentTimeMillis())
                try {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, LocationService::class.java)
                            .setAction(LocationService.ACTION_START)
                            .putExtra("trip", trip.toJson().toString())
                    )
                } catch (e: Exception) {
                    postFallback(context, trip)
                }
            }
        }
    }

    private fun postFallback(ctx: Context, trip: Trip) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("schedule", "Scheduled alarms", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(
            ctx, 5,
            Intent(ctx, MainActivity::class.java)
                .setAction(MainActivity.ACTION_TRIP)
                .putExtra("trip", trip.toJson().toString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, "schedule")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Tap to start: ${trip.name}")
            .setContentText("Your scheduled location alarm is ready")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(77, n)
    }
}
