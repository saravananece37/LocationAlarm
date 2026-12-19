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
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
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
 * Foreground service. Tracks GPS (works offline), handles multi-stop trips, ETA based early alarm,
 * snooze/repeat, backup timer, GPS-lost warning, SMS on arrival and trip history.
 */
class LocationService : Service(), LocationListener {

    companion object {
        const val ACTION_START = "com.locationalarm.app.START"
        const val ACTION_STOP = "com.locationalarm.app.STOP"
        const val ACTION_SNOOZE = "com.locationalarm.app.SNOOZE"
        const val ACTION_BACKUP = "com.locationalarm.app.BACKUP"
        const val ACTION_RING_AGAIN = "com.locationalarm.app.RING_AGAIN"
        const val ACTION_TEST = "com.locationalarm.app.TEST"
        const val ACTION_STOPPED = "com.locationalarm.app.ALARM_STOPPED"

        const val CH_TRACK = "tracking"
        const val CH_ALARM = "arrival_alarm"
        const val CH_WARN = "gps_warning"
        const val NOTIF_ID = 42
        const val WARN_ID = 43
        const val CH_ARRIVE = "arrival_message"
        const val ARRIVE_ID = 44
        const val RC_BACKUP = 501
        const val RC_AGAIN = 502

        const val KIND_STOP = "stop"
        const val KIND_BACKUP = "backup"
        const val KIND_TEST = "test"
    }

    private lateinit var lm: LocationManager
    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())

    private var trip: Trip? = null
    private var idx = 0
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wake: PowerManager.WakeLock? = null
    private var interval = -1L
    private var arrived = false
    private var ringKind = ""
    private var ringTitle = ""
    private var ringText = ""
    private var ringPlace: Place? = null
    private var lastFix = 0L
    private var lastLoc: Location? = null
    private var speedEma = -1f
    private var warned = false
    private var vol = 1f

    private val timeoutRun = Runnable { onRingTimeout() }

    private val gnssCb = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
            val vis = status.satelliteCount
            if (used != store.satsUsed || vis != store.satsVisible) {
                store.satsUsed = used
                store.satsVisible = vis
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun registerGnss() {
        try { lm.registerGnssStatusCallback(gnssCb, handler) } catch (e: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun unregisterGnss() {
        try { lm.unregisterGnssStatusCallback(gnssCb) } catch (e: Exception) { }
    }

    private val gradualRun = object : Runnable {
        override fun run() {
            vol = (vol + 0.1f).coerceAtMost(1f)
            try { player?.setVolume(vol, vol) } catch (e: Exception) { }
            if (vol < 1f) handler.postDelayed(this, 2000)
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            if (trip != null && store.gpsWarn && !arrived && !store.ringing && !warned) {
                val gpsOn = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                val lost = System.currentTimeMillis() - lastFix > 5 * 60_000L
                if (!gpsOn) postWarning("GPS is switched off - the alarm cannot track you!")
                else if (lost) postWarning("No GPS signal for 5 minutes - the alarm may not ring!")
            }
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        store = Store(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_TRACK, "Alarm tracking", NotificationManager.IMPORTANCE_LOW))
        val alarmCh = NotificationChannel(CH_ALARM, "Arrival alarm", NotificationManager.IMPORTANCE_HIGH)
        alarmCh.setSound(null, null)
        alarmCh.enableVibration(false)
        nm.createNotificationChannel(alarmCh)
        nm.createNotificationChannel(NotificationChannel(CH_WARN, "GPS warnings", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_ARRIVE, "Arrival message", NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val t = Trip.fromString(intent?.getStringExtra("trip") ?: "")
                if (t == null || t.stops.isEmpty()) {
                    quickExit()
                    return START_NOT_STICKY
                }
                beginTrip(t, 0, true)
            }
            ACTION_STOP -> onStopPressed()
            ACTION_SNOOZE -> onSnooze()
            ACTION_BACKUP -> onBackup()
            ACTION_RING_AGAIN -> onRingAgain()
            ACTION_TEST -> startTest()
            else -> {
                // restarted by the system after being killed
                val t = store.activeTrip()
                if (t != null && !store.ringing) beginTrip(t, store.activeIdx, false) else shutDown(null)
            }
        }
        return START_STICKY
    }

    // ------------------------------------------------------------------ trip flow

    private fun resetState() {
        unregisterGnss()
        handler.removeCallbacksAndMessages(null)
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        silence()
        Alarms.cancelService(this, ACTION_BACKUP, RC_BACKUP)
        Alarms.cancelService(this, ACTION_RING_AGAIN, RC_AGAIN)
        arrived = false
        warned = false
        speedEma = -1f
        lastLoc = null
        ringKind = ""
    }

    private fun beginTrip(t: Trip, startIdx: Int, fresh: Boolean) {
        resetState()
        trip = t
        idx = startIdx.coerceIn(0, t.stops.size - 1)
        if (fresh) {
            store.setActive(t, idx)
            store.activeReached = 0
            store.activeStart = System.currentTimeMillis()
            store.fixTime = 0L
            store.satsUsed = 0
            store.satsVisible = 0
            if (t.backupMin > 0) Alarms.scheduleService(this, ACTION_BACKUP, RC_BACKUP, t.backupMin * 60_000L)
        }
        goForeground(trackingNotification("Waiting for GPS..."))
        registerGnss()
        beginStop()
        handler.postDelayed(watchdog, 30_000L)
    }

    private fun beginStop() {
        arrived = false
        interval = -1L
        warned = false
        store.ringing = false
        store.distanceM = -1f
        store.etaSec = -1
        store.activeIdx = idx
        lastFix = System.currentTimeMillis()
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
            shutDown("Cancelled")
        }
    }

    override fun onLocationChanged(location: Location) {
        val t = trip ?: return
        val place = t.stops.getOrNull(idx) ?: return
        lastFix = System.currentTimeMillis()
        store.fixTime = lastFix
        store.fixAcc = if (location.hasAccuracy()) location.accuracy else 0f
        store.fixProv = if (location.provider == LocationManager.GPS_PROVIDER) "GPS" else "Network"
        if (warned) {
            warned = false
            getSystemService(NotificationManager::class.java).cancel(WARN_ID)
        }

        // smoothed speed for the ETA based alarm
        val prev = lastLoc
        var sp = if (location.hasSpeed()) location.speed else -1f
        if (sp < 0f && prev != null) {
            val dt = (location.time - prev.time) / 1000f
            if (dt > 0.5f) sp = location.distanceTo(prev) / dt
        }
        if (sp >= 0f) speedEma = if (speedEma < 0f) sp else 0.7f * speedEma + 0.3f * sp
        lastLoc = location

        val res = FloatArray(1)
        Location.distanceBetween(location.latitude, location.longitude, place.lat, place.lng, res)
        val d = res[0]
        val eta = if (speedEma >= 2f) (d / speedEma).toInt() else -1
        store.distanceM = d
        store.etaSec = eta

        if (arrived || store.ringing) return

        val etaText = if (eta >= 0) " - about ${fmtEta(eta)}" else ""
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, trackingNotification("${fmtDistance(d)} to go$etaText"))
        register(if (d > 20000f) 30000L else if (d > 5000f) 10000L else 3000L)

        // Ring when clearly inside the radius. A rough fix (cell tower) only counts if the WHOLE
        // uncertainty circle is inside the radius, so a bad location can never ring by mistake.
        val acc = if (location.hasAccuracy()) location.accuracy else 100f
        val inside = (acc <= 300f && d <= place.radiusM) || (d + acc <= place.radiusM)
        if (inside) trigger()
        else if (acc <= 300f && place.leadMin > 0 && eta in 0..(place.leadMin * 60)) trigger()
    }

    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER && trip != null && store.gpsWarn && !arrived && !warned)
            postWarning("GPS is switched off - the alarm cannot track you!")
    }

    private fun trigger() {
        val t = trip ?: return
        val place = t.stops[idx]
        arrived = true
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        store.activeReached = store.activeReached + 1
        if (idx == t.stops.size - 1) sendArrivalSms(place)
        startRing(KIND_STOP, "You are almost there!", place.name, place)
    }

    private fun sendArrivalSms(place: Place) {
        if (!store.smsOn || store.smsNumber.isEmpty()) return
        val l = lastLoc
        val lat = l?.latitude ?: place.lat
        val lng = l?.longitude ?: place.lng
        val text = "I have reached ${place.name}. My location: https://maps.google.com/?q=$lat,$lng"
        // Google Play does not allow apps to send SMS silently, so we open the user's own
        // messaging app with the message ready; the user just taps Send.
        val sms = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(store.smsNumber)))
            .putExtra("sms_body", text)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, 6, sms, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val who = store.smsName.ifEmpty { store.smsNumber }
        val n = NotificationCompat.Builder(this, CH_ARRIVE)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("Tell $who you arrived")
            .setContentText("Tap to open your messages with the text ready to send.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try { getSystemService(NotificationManager::class.java).notify(ARRIVE_ID, n) } catch (e: Exception) { }
    }

    // ------------------------------------------------------------------ ringing

    private fun startRing(kind: String, title: String, text: String, place: Place?) {
        ringKind = kind
        ringTitle = title
        ringText = text
        ringPlace = place
        store.ringing = true
        val secs = if (kind == KIND_TEST) 15 else if (place != null && place.ringSec > 0) place.ringSec else store.ringSeconds
        goForeground(alarmNotification(title, text))
        startSound(place?.toneUri ?: "", secs * 1000L)
        try {
            startActivity(
                Intent(this, AlarmActivity::class.java)
                    .putExtra("title", title).putExtra("name", text).putExtra("snooze", store.snoozeMin)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) { }
        handler.removeCallbacks(timeoutRun)
        handler.postDelayed(timeoutRun, secs * 1000L)
    }

    private fun buildPlayer(uriStr: String): MediaPlayer? {
        var mp: MediaPlayer? = null
        return try {
            val uri = if (uriStr.isNotEmpty()) Uri.parse(uriStr)
            else (RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            mp = MediaPlayer()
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
            mp
        } catch (e: Exception) {
            try { mp?.release() } catch (x: Exception) { }
            null
        }
    }

    private fun startSound(placeTone: String, ringMs: Long) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wake?.isHeld == true) wake?.release()
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "locationalarm:ring")
        wake?.acquire(ringMs + 15000L)

        if (store.maxVolume) {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        }
        val tone = if (placeTone.isNotEmpty()) placeTone else store.toneUri
        val mp = buildPlayer(tone) ?: buildPlayer("")
        player = mp
        if (mp != null && store.gradual) {
            vol = 0.1f
            try { mp.setVolume(vol, vol) } catch (e: Exception) { }
            handler.postDelayed(gradualRun, 2000)
        }
        if (store.vibrate) {
            @Suppress("DEPRECATION")
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibrator = v
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0))
        }
    }

    /** Stops sound/vibration and closes the alarm screen. */
    private fun silence() {
        handler.removeCallbacks(timeoutRun)
        handler.removeCallbacks(gradualRun)
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        vibrator?.cancel()
        if (wake?.isHeld == true) wake?.release()
        sendBroadcast(Intent(ACTION_STOPPED).setPackage(packageName))
    }

    private fun onRingTimeout() {
        silence()
        if (store.repeatUntil && ringKind != KIND_TEST) {
            Alarms.scheduleService(this, ACTION_RING_AGAIN, RC_AGAIN, store.snoozeMin * 60_000L)
            goForeground(statusNotification("Alarm paused", "Rings again in ${store.snoozeMin} min until you stop it"))
        } else {
            dismiss()
        }
    }

    private fun onSnooze() {
        if (!store.ringing) return
        if (ringKind == KIND_TEST) { dismiss(); return }
        silence()
        Alarms.scheduleService(this, ACTION_RING_AGAIN, RC_AGAIN, store.snoozeMin * 60_000L)
        goForeground(statusNotification("Alarm snoozed", "Rings again in ${store.snoozeMin} min"))
    }

    private fun onRingAgain() {
        goForeground(statusNotification("Alarm", "Ringing again"))
        if (!store.ringing || ringKind.isEmpty()) { shutDown(null); return }
        startRing(ringKind, ringTitle, ringText, ringPlace)
    }

    private fun onStopPressed() {
        if (store.ringing) dismiss() else shutDown("Cancelled")
    }

    /** User stopped (or ring time ended): move on to the next stop, resume tracking, or finish the trip. */
    private fun dismiss() {
        silence()
        Alarms.cancelService(this, ACTION_RING_AGAIN, RC_AGAIN)
        when (ringKind) {
            KIND_TEST -> shutDown(null)
            KIND_BACKUP -> {
                store.ringing = false
                ringKind = ""
                goForeground(trackingNotification("Tracking continues"))
            }
            else -> {
                val t = trip
                if (t != null && idx < t.stops.size - 1) {
                    idx++
                    ringKind = ""
                    goForeground(trackingNotification("Next stop"))
                    beginStop()
                } else {
                    shutDown("Completed")
                }
            }
        }
    }

    // ------------------------------------------------------------------ backup / test

    private fun onBackup() {
        val t = store.activeTrip()
        if (t == null) { quickExit(); return }
        if (trip == null) beginTrip(t, store.activeIdx, false)
        else goForeground(trackingNotification("Backup alarm"))
        if (store.ringing) return
        val mins = (System.currentTimeMillis() - store.activeStart) / 60000L
        startRing(KIND_BACKUP, "Backup alarm", "Your trip has been running for $mins min - check where you are", null)
    }

    private fun startTest() {
        val t = store.activeTrip()
        if (t != null) {
            if (trip == null) beginTrip(t, store.activeIdx, false) else goForeground(trackingNotification("Tracking"))
            return
        }
        trip = null
        goForeground(statusNotification("Test alarm", "Testing your alarm"))
        startRing(KIND_TEST, "Test alarm", "This is how your alarm will sound", null)
    }

    // ------------------------------------------------------------------ shutdown

    private fun quickExit() {
        goForeground(statusNotification("Location Alarm", "Nothing to do"))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun shutDown(status: String?) {
        unregisterGnss()
        handler.removeCallbacksAndMessages(null)
        Alarms.cancelService(this, ACTION_BACKUP, RC_BACKUP)
        Alarms.cancelService(this, ACTION_RING_AGAIN, RC_AGAIN)
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        silence()
        val t = trip ?: store.activeTrip()
        if (status != null && t != null) {
            store.addHistory(
                HistoryItem(
                    System.currentTimeMillis(), t.name, store.activeStart, System.currentTimeMillis(),
                    status, store.activeReached, t.stops.size, t
                )
            )
        }
        store.setActive(null, 0)
        store.ringing = false
        store.distanceM = -1f
        store.etaSec = -1
        getSystemService(NotificationManager::class.java).cancel(WARN_ID)
        trip = null
        ringKind = ""
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterGnss()
        handler.removeCallbacksAndMessages(null)
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        vibrator?.cancel()
        if (wake?.isHeld == true) wake?.release()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ notifications

    private fun goForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else
            startForeground(NOTIF_ID, n)
    }

    private fun actionIntent(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, LocationService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE
    )

    private fun statusNotification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH_TRACK)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Cancel", actionIntent(ACTION_STOP, 1))
            .build()
    }

    private fun trackingNotification(text: String): Notification {
        val t = trip
        val name = t?.stops?.getOrNull(idx)?.name ?: ""
        val title = if (t != null && t.stops.size > 1) "Stop ${idx + 1}/${t.stops.size}: $name" else "Alarm set: $name"
        return statusNotification(title, text)
    }

    private fun alarmNotification(title: String, text: String): Notification {
        val full = PendingIntent.getActivity(
            this, 2,
            Intent(this, AlarmActivity::class.java)
                .putExtra("title", title).putExtra("name", text).putExtra("snooze", store.snoozeMin)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CH_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .addAction(0, "Stop", actionIntent(ACTION_STOP, 1))
            .addAction(0, "Snooze ${store.snoozeMin} min", actionIntent(ACTION_SNOOZE, 3))
            .build()
    }

    private fun postWarning(msg: String) {
        warned = true
        val open = PendingIntent.getActivity(
            this, 4, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(this, CH_WARN)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Location Alarm warning")
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        getSystemService(NotificationManager::class.java).notify(WARN_ID, n)
    }
}
