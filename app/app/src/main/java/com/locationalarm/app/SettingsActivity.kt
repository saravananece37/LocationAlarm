package com.locationalarm.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.biometric.BiometricManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat

class SettingsActivity : ToneActivity() {

    private lateinit var store: Store
    private lateinit var btnContact: Button
    private lateinit var btnTone: Button
    private lateinit var cbSms: CheckBox

    private val contactLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val u = r.data?.data ?: return@registerForActivityResult
            contentResolver.query(
                u,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    store.smsNumber = c.getString(0) ?: ""
                    store.smsName = c.getString(1) ?: ""
                    updateContact()
                }
            }
        }

    private val smsPerm =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (!ok) {
                cbSms.isChecked = false
                store.smsOn = false
                toast("SMS permission denied")
            }
        }

    private val bgPerm =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                try {
                    contentResolver.openOutputStream(uri)?.use { it.write(store.exportJson().toByteArray()) }
                    toast("Backup saved")
                } catch (e: Exception) {
                    toast("Could not save backup")
                }
            }
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    val s = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    if (store.importJson(s)) {
                        Alarms.rescheduleAll(this)
                        QuickWidget.refresh(this)
                        toast("Backup restored")
                        recreate()
                    } else toast("That file is not a valid backup")
                } catch (e: Exception) {
                    toast("Could not read backup")
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        store = Store(this)
        btnContact = findViewById(R.id.btnContact)
        btnTone = findViewById(R.id.btnTone)
        cbSms = findViewById(R.id.cbSms)

        // ring time
        val seekRing = findViewById<SeekBar>(R.id.seekRing)
        val tvRing = findViewById<TextView>(R.id.tvRing)
        seekRing.progress = (store.ringSeconds / 30 - 1).coerceIn(0, 19)
        tvRing.text = "Ring for: ${fmtSecs(store.ringSeconds)}"
        seekRing.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                store.ringSeconds = (progress + 1) * 30
                tvRing.text = "Ring for: ${fmtSecs(store.ringSeconds)}"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        // snooze minutes
        val seekSnooze = findViewById<SeekBar>(R.id.seekSnooze)
        val tvSnooze = findViewById<TextView>(R.id.tvSnooze)
        seekSnooze.progress = (store.snoozeMin - 1).coerceIn(0, 29)
        tvSnooze.text = "Snooze / repeat every: ${store.snoozeMin} min"
        seekSnooze.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                store.snoozeMin = progress + 1
                tvSnooze.text = "Snooze / repeat every: ${store.snoozeMin} min"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        val cbLock = findViewById<CheckBox>(R.id.cbAppLock)
        cbLock.isChecked = store.appLock
        cbLock.setOnCheckedChangeListener { _, c ->
            if (c && BiometricManager.from(this).canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                ) != BiometricManager.BIOMETRIC_SUCCESS
            ) {
                toast("Set a screen lock (PIN, pattern or fingerprint) in your phone settings first")
            }
            store.appLock = c
        }
        findViewById<Button>(R.id.btnGpsCheck).setOnClickListener { gpsCheck() }
        bindCheck(R.id.cbRepeat, store.repeatUntil) { store.repeatUntil = it }
        bindCheck(R.id.cbVibrate, store.vibrate) { store.vibrate = it }
        bindCheck(R.id.cbMaxVol, store.maxVolume) { store.maxVolume = it }
        bindCheck(R.id.cbGradual, store.gradual) { store.gradual = it }
        bindCheck(R.id.cbGpsWarn, store.gpsWarn) { store.gpsWarn = it }

        // tone
        updateTone()
        btnTone.setOnClickListener { chooseTone(store.toneUri) { store.toneUri = it; updateTone() } }

        // SMS
        cbSms.isChecked = store.smsOn
        cbSms.setOnCheckedChangeListener { _, c ->
            store.smsOn = c
            if (c && ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
                smsPerm.launch(Manifest.permission.SEND_SMS)
            if (c && store.smsNumber.isEmpty()) toast("Now pick a contact to notify")
        }
        updateContact()
        btnContact.setOnClickListener {
            contactLauncher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
        }

        // default backup alarm
        val spBackup = findViewById<Spinner>(R.id.spBackup)
        spBackup.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, BACKUP_VALUES.map { backupLabel(it) }
        )
        spBackup.setSelection(BACKUP_VALUES.indexOf(store.defaultBackupMin).coerceAtLeast(0))
        spBackup.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                store.defaultBackupMin = BACKUP_VALUES[pos]
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        // theme
        val spTheme = findViewById<Spinner>(R.id.spTheme)
        spTheme.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, listOf("Follow system", "Light", "Dark")
        )
        spTheme.setSelection(store.themeMode)
        spTheme.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos != store.themeMode) {
                    store.themeMode = pos
                    AppCompatDelegate.setDefaultNightMode(themeToMode(pos))
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        // tools
        findViewById<Button>(R.id.btnTest).setOnClickListener {
            if (store.activeTrip() != null) toast("Cancel the running alarm first")
            else ContextCompat.startForegroundService(
                this, Intent(this, LocationService::class.java).setAction(LocationService.ACTION_TEST)
            )
        }
        findViewById<Button>(R.id.btnBgLoc).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 30) openAppInfo()
            else if (Build.VERSION.SDK_INT == 29) bgPerm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else toast("Not needed on this Android version")
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (e: Exception) { openAppInfo() }
        }
        findViewById<Button>(R.id.btnAppInfo).setOnClickListener { openAppInfo() }
        findViewById<Button>(R.id.btnExport).setOnClickListener { exportLauncher.launch("locationalarm-backup.json") }
        findViewById<Button>(R.id.btnImport).setOnClickListener { importLauncher.launch(arrayOf("*/*")) }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun gpsCheck() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            toast("Allow PRECISE location for this app first")
            return
        }
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            toast("Switch on Location (GPS) in your phone first")
            return
        }
        val tv = TextView(this)
        tv.setPadding(48, 32, 48, 16)
        tv.textSize = 15f
        var fix = "Waiting for a GPS fix...\nGo outdoors or near a window. This test uses GPS only - no internet."
        var sats = "🛰 searching..."
        fun refreshText() { tv.text = fix + "\n\n" + sats }
        val ll = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                fix = "✅ ${location.provider} fix ±${location.accuracy.toInt()} m\n" +
                    String.format("%.5f, %.5f", location.latitude, location.longitude)
                refreshText()
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        val gc = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                sats = "🛰 ${status.satelliteCount} satellites visible, $used used in fix"
                refreshText()
            }
        }
        refreshText()
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, ll)
        lm.registerGnssStatusCallback(gc, Handler(Looper.getMainLooper()))
        AlertDialog.Builder(this)
            .setTitle("GPS check (offline test)")
            .setView(tv)
            .setPositiveButton("Close", null)
            .setOnDismissListener {
                lm.removeUpdates(ll)
                lm.unregisterGnssStatusCallback(gc)
            }
            .show()
    }

    private fun bindCheck(id: Int, value: Boolean, onChange: (Boolean) -> Unit) {
        val cb = findViewById<CheckBox>(id)
        cb.isChecked = value
        cb.setOnCheckedChangeListener { _, c -> onChange(c) }
    }

    private fun updateTone() { btnTone.text = "🔔 Default tone: ${toneTitle(this, store.toneUri)}" }

    private fun updateContact() {
        btnContact.text = if (store.smsNumber.isEmpty()) "👤 Pick contact to notify"
        else "👤 Notify: ${store.smsName.ifEmpty { store.smsNumber }}"
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
