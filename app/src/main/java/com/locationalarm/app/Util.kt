package com.locationalarm.app

import android.Manifest
import android.annotation.SuppressLint
import android.location.Location
import android.location.LocationManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.provider.OpenableColumns
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import java.util.Calendar

object Alarms {
    private fun showPi(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 99, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun svcPi(ctx: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getForegroundService(
            ctx, code, Intent(ctx, LocationService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun am(ctx: Context): AlarmManager = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** Exact "alarm clock" timer that survives Doze; fires the service action after delayMs. */
    fun scheduleService(ctx: Context, action: String, code: Int, delayMs: Long) {
        am(ctx).setAlarmClock(
            AlarmManager.AlarmClockInfo(System.currentTimeMillis() + delayMs, showPi(ctx)),
            svcPi(ctx, action, code)
        )
    }

    fun cancelService(ctx: Context, action: String, code: Int) {
        am(ctx).cancel(svcPi(ctx, action, code))
    }

    private fun schedPi(ctx: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, id,
            Intent(ctx, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_SCHEDULE).putExtra("sid", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    fun nextTime(s: Schedule): Long {
        val now = System.currentTimeMillis()
        for (i in 0..7) {
            val c = Calendar.getInstance()
            c.timeInMillis = now
            c.add(Calendar.DAY_OF_YEAR, i)
            c.set(Calendar.HOUR_OF_DAY, s.hour)
            c.set(Calendar.MINUTE, s.minute)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            val bit = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Mon=0 ... Sun=6
            if (c.timeInMillis > now + 1000 && ((s.days shr bit) and 1) == 1) return c.timeInMillis
        }
        return now + 24L * 3600L * 1000L
    }

    fun scheduleOne(ctx: Context, s: Schedule) {
        if (!s.enabled || s.days == 0) {
            cancelSchedule(ctx, s.id)
            return
        }
        am(ctx).setAlarmClock(AlarmManager.AlarmClockInfo(nextTime(s), showPi(ctx)), schedPi(ctx, s.id))
    }

    fun cancelSchedule(ctx: Context, id: Int) {
        am(ctx).cancel(schedPi(ctx, id))
    }

    fun rescheduleAll(ctx: Context) {
        Store(ctx).schedules().forEach { scheduleOne(ctx, it) }
    }
}

object Sms {
    @Suppress("DEPRECATION")
    fun send(ctx: Context, number: String, text: String) {
        try {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return
            val sm = SmsManager.getDefault()
            sm.sendMultipartTextMessage(number, null, sm.divideMessage(text), null, null)
        } catch (e: Exception) { }
    }
}

fun toneTitle(ctx: Context, uriStr: String): String {
    if (uriStr.isEmpty()) return "Default alarm tone"
    val u = Uri.parse(uriStr)
    try {
        val auth = u.authority ?: ""
        if (auth == "settings" || auth == "media") {
            return RingtoneManager.getRingtone(ctx, u).getTitle(ctx)
        }
        ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: "Custom tone"
        }
    } catch (e: Exception) { }
    return "Custom tone"
}

@SuppressLint("MissingPermission")
fun lastKnownLocation(ctx: Context): Location? {
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }
        .maxByOrNull { it.time }
}
