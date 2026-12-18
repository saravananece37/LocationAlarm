package com.locationalarm.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())
    private var pending: (() -> Unit)? = null

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000)
        }
    }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasLocation()) pending?.invoke()
            else Toast.makeText(this, "Location permission is needed for the alarm", Toast.LENGTH_LONG).show()
            pending = null
        }

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val d = r.data
            if (r.resultCode != RESULT_OK || d == null) return@registerForActivityResult
            val place = Place(
                System.currentTimeMillis(),
                d.getStringExtra("name") ?: "Destination",
                d.getDoubleExtra("lat", 0.0),
                d.getDoubleExtra("lng", 0.0),
                d.getIntExtra("r", 2000)
            )
            if (d.getBooleanExtra("star", false)) {
                store.addStar(place)
                renderStars()
            }
            if (d.getBooleanExtra("start", false)) startAlarm(place)
        }

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun permsToAsk(): Array<String> {
        val l = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        return l.toTypedArray()
    }

    private fun ensurePerms(then: () -> Unit) {
        if (hasLocation()) then() else {
            pending = then
            permLauncher.launch(permsToAsk())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)

        findViewById<Button>(R.id.btnNew).setOnClickListener {
            ensurePerms { pickLauncher.launch(Intent(this, MapPickerActivity::class.java)) }
        }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            startService(Intent(this, LocationService::class.java).setAction(LocationService.ACTION_STOP))
            store.setActive(null)
            store.ringing = false
            refresh()
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (e: Exception) { openAppInfo() }
        }
        findViewById<Button>(R.id.btnAppInfo).setOnClickListener { openAppInfo() }

        val seek = findViewById<SeekBar>(R.id.seekRing)
        val tvRing = findViewById<TextView>(R.id.tvRing)
        seek.progress = (store.ringSeconds / 30 - 1).coerceIn(0, 19)
        tvRing.text = "Ring for: ${fmtSecs(store.ringSeconds)}"
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                val secs = (progress + 1) * 30
                store.ringSeconds = secs
                tvRing.text = "Ring for: ${fmtSecs(secs)}"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        val cbV = findViewById<CheckBox>(R.id.cbVibrate)
        cbV.isChecked = store.vibrate
        cbV.setOnCheckedChangeListener { _, c -> store.vibrate = c }
        val cbM = findViewById<CheckBox>(R.id.cbMaxVol)
        cbM.isChecked = store.maxVolume
        cbM.setOnCheckedChangeListener { _, c -> store.maxVolume = c }

        renderStars()

        if (!store.welcomeSeen) {
            AlertDialog.Builder(this)
                .setTitle("Welcome to Location Alarm 👋")
                .setMessage(
                    "1. Tap 'Choose destination on map'.\n" +
                        "2. Set how close (radius) you want to be warned.\n" +
                        "3. Start the alarm and relax - it keeps running in the background and works offline with GPS.\n\n" +
                        "Tip: use 'Save map offline' on the map screen while you have internet."
                )
                .setCancelable(false)
                .setPositiveButton("Let's go") { _, _ ->
                    store.welcomeSeen = true
                    if (!hasLocation()) permLauncher.launch(permsToAsk())
                }
                .show()
        } else if (!hasLocation()) {
            permLauncher.launch(permsToAsk())
        }
    }

    private fun openAppInfo() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
    }

    private fun fmtSecs(s: Int): String =
        if (s < 60) "$s sec" else if (s % 60 == 0) "${s / 60} min" else "${s / 60} min ${s % 60} sec"

    private fun startAlarm(p: Place) {
        ensurePerms {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                AlertDialog.Builder(this)
                    .setTitle("Turn on location")
                    .setMessage("Please switch on Location (GPS) so the alarm can track your trip.")
                    .setPositiveButton("Open settings") { _, _ ->
                        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                return@ensurePerms
            }
            val i = Intent(this, LocationService::class.java)
                .setAction(LocationService.ACTION_START)
                .putExtra("name", p.name)
                .putExtra("lat", p.lat)
                .putExtra("lng", p.lng)
                .putExtra("r", p.radiusM)
            ContextCompat.startForegroundService(this, i)
            store.setActive(p)
            store.ringing = false
            store.distanceM = -1f
            refresh()
            Toast.makeText(this, "Alarm set for ${p.name}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderStars() {
        val list = findViewById<LinearLayout>(R.id.listStarred)
        list.removeAllViews()
        val stars = store.starred()
        findViewById<TextView>(R.id.tvNoStars).visibility = if (stars.isEmpty()) TextView.VISIBLE else TextView.GONE
        for (p in stars) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_place, list, false)
            v.findViewById<TextView>(R.id.tvName).text = "★ ${p.name}"
            v.findViewById<TextView>(R.id.tvInfo).text = "Rings within ${fmtDistance(p.radiusM.toFloat())}"
            v.findViewById<Button>(R.id.btnGo).setOnClickListener { startAlarm(p) }
            v.findViewById<Button>(R.id.btnDel).setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Remove ${p.name}?")
                    .setPositiveButton("Remove") { _, _ -> store.removeStar(p.id); renderStars() }
                    .setNegativeButton("Keep", null)
                    .show()
            }
            list.addView(v)
        }
    }

    private fun refresh() {
        val card = findViewById<View>(R.id.cardActive)
        val title = findViewById<TextView>(R.id.tvActiveTitle)
        val info = findViewById<TextView>(R.id.tvActiveInfo)
        val stop = findViewById<Button>(R.id.btnStop)
        val a = store.active()
        if (a == null) {
            card.visibility = View.GONE
            return
        }
        card.visibility = View.VISIBLE
        if (store.ringing) {
            title.text = "⏰ Arrived: ${a.name}"
            info.text = "Alarm is ringing"
            stop.text = "Stop alarm"
        } else {
            val d = store.distanceM
            title.text = "Alarm active: ${a.name}"
            info.text = (if (d < 0f) "Waiting for GPS fix..." else "${fmtDistance(d)} to go") +
                "\nRings within ${fmtDistance(a.radiusM.toFloat())}"
            stop.text = "Cancel alarm"
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }
}
