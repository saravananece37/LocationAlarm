package com.locationalarm.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat

/**
 * Foreground service: listens to GPS (works offline), measures distance to the destination
 * and rings the alarm when inside the chosen radius.
 */
class LocationService : Service(), LocationListener {

    companion object {
        const val ACTION_START = "com.locationalarm.app.START"
        const val ACTION_STOP = "com.locationalarm.app.STOP"
        const val ACTION_STOPPED = "com.locationalarm.app.ALARM_STOPPED"
        const val CH_TRACK = "tracking"
        const val CH_ALARM = "arrival_alarm"
        const val NOTIF_ID = 42
    }

    private lateinit var lm: LocationManager
    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())
    private var target: Place? = null
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wake: PowerManager.WakeLock? = null
    private var interval = -1L
    private var triggered = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        store = Store(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_TRACK, "Alarm tracking", NotificationManager.IMPORTANCE_LOW)
        )
        val alarmCh = NotificationChannel(CH_ALARM, "Arrival alarm", NotificationManager.IMPORTANCE_HIGH)
        alarmCh.setSound(null, null)
        alarmCh.enableVibration(false)
        nm.createNotificationChannel(alarmCh)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val place = Place(
                    System.currentTimeMillis(),
                    intent.getStringExtra("name") ?: "Destination",
                    intent.getDoubleExtra("lat", 0.0),
                    intent.getDoubleExtra("lng", 0.0),
                    intent.getIntExtra("r", 1000)
                )
                beginTracking(place)
            }
            ACTION_STOP -> stopEverything()
            else -> {
                // restarted by the system after being killed
                val p = store.active()
                if (p != null && !store.ringing) beginTracking(p) else stopEverything()
            }
        }
        return START_STICKY
    }

    private fun beginTracking(place: Place) {
        target = place
        triggered = false
        interval = -1L
        store.setActive(place)
        store.ringing = false
        store.distanceM = -1f
        goForeground(trackingNotification("Waiting for GPS..."))
        register(5000L)
    }

    @SuppressLint("MissingPermission")
    private fun register(ms: Long) {
        if (ms == interval) return
        interval = ms
        try {
            lm.removeUpdates(this)
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, ms, 0f, this)
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, ms, 0f, this)
        } catch (e: SecurityException) {
            stopEverything()
        }
    }

    override fun onLocationChanged(location: Location) {
        val t = target ?: return
        if (triggered) return
        val res = FloatArray(1)
        Location.distanceBetween(location.latitude, location.longitude, t.lat, t.lng, res)
        val d = res[0]
        store.distanceM = d
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, trackingNotification("${fmtDistance(d)} to go"))
        // poll less often when far away (saves battery), faster when close
        register(if (d > 20000f) 30000L else if (d > 5000f) 10000L else 3000L)
        // ignore very rough fixes so a bad cell-tower location cannot ring the alarm by mistake
        if (d <= t.radiusM && location.accuracy <= 300f) trigger(t)
    }

    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun trigger(t: Place) {
        triggered = true
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        store.ringing = true
        goForeground(alarmNotification(t))
        startAlarmSound()
        try {
            startActivity(
                Intent(this, AlarmActivity::class.java)
                    .putExtra("name", t.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) { }
        // stop automatically after the configured ring time
        handler.postDelayed({ stopEverything() }, store.ringSeconds * 1000L)
    }

    private fun startAlarmSound() {
        val ringMs = store.ringSeconds * 1000L
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "locationalarm:ring")
        wake?.acquire(ringMs + 15000L)

        if (store.maxVolume) {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        }
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(this, uri)
            mp.isLooping = true
            mp.prepare()
            mp.start()
            player = mp
        } catch (e: Exception) { }

        if (store.vibrate) {
            @Suppress("DEPRECATION")
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibrator = v
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0))
        }
    }

    private fun stopEverything() {
        handler.removeCallbacksAndMessages(null)
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        vibrator?.cancel()
        if (wake?.isHeld == true) wake?.release()
        store.setActive(null)
        store.ringing = false
        store.distanceM = -1f
        sendBroadcast(Intent(ACTION_STOPPED).setPackage(packageName))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        player?.release()
        vibrator?.cancel()
        super.onDestroy()
    }

    private fun goForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else
            startForeground(NOTIF_ID, n)
    }

    private fun stopIntent(): PendingIntent = PendingIntent.getService(
        this, 1, Intent(this, LocationService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
    )

    private fun trackingNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH_TRACK)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Alarm set: ${target?.name ?: ""}")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Cancel", stopIntent())
            .build()
    }

    private fun alarmNotification(t: Place): Notification {
        val full = PendingIntent.getActivity(
            this, 2,
            Intent(this, AlarmActivity::class.java).putExtra("name", t.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CH_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("You are almost there!")
            .setContentText(t.name)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .addAction(0, "Stop alarm", stopIntent())
            .build()
    }
}
