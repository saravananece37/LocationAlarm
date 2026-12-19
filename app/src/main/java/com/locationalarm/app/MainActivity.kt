package com.locationalarm.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : LockActivity() {

    companion object {
        const val ACTION_QUICK = "com.locationalarm.app.QUICK"
        const val ACTION_TRIP = "com.locationalarm.app.TRIP"
    }

    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())
    private var pending: (() -> Unit)? = null
    private var draft = mutableListOf<Place>()
    private lateinit var etDraftName: EditText
    private lateinit var spDraftBackup: Spinner

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000)
        }
    }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasLocation()) pending?.invoke()
            else toast("Location permission is needed for the alarm")
            pending = null
        }

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val d = r.data
            if (r.resultCode != RESULT_OK || d == null) return@registerForActivityResult
            val editId = d.getLongExtra("edit_id", 0L)
            val place = Place(
                if (editId != 0L) editId else System.currentTimeMillis(),
                d.getStringExtra("name") ?: "Destination",
                d.getDoubleExtra("lat", 0.0),
                d.getDoubleExtra("lng", 0.0),
                d.getIntExtra("r", 2000),
                d.getIntExtra("tag", 0),
                d.getStringExtra("tone") ?: "",
                d.getIntExtra("ring", 0),
                d.getIntExtra("lead", 0)
            )
            val star = d.getBooleanExtra("star", false)
            when (d.getStringExtra("action")) {
                "edit" -> {
                    store.updateStar(place)
                    if (store.quick()?.id == place.id) { store.setQuick(place); QuickWidget.refresh(this) }
                    renderStars()
                }
                "star" -> { store.addStar(place); renderStars() }
                "trip" -> {
                    if (star) { store.addStar(place); renderStars() }
                    addToDraft(place)
                }
                "start" -> {
                    if (star) { store.addStar(place); renderStars() }
                    startTrip(Trip.single(place, store.defaultBackupMin), false)
                }
            }
        }

    private val historyLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val s = r.data?.getStringExtra("trip")
            if (r.resultCode == RESULT_OK && s != null) Trip.fromString(s)?.let { startTrip(it) }
        }

    // ------------------------------------------------------------------ helpers

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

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

    private fun row(parent: ViewGroup, title: String, info: String): View {
        val v = LayoutInflater.from(this).inflate(R.layout.item_row, parent, false)
        v.findViewById<TextView>(R.id.tvName).text = title
        val i = v.findViewById<TextView>(R.id.tvInfo)
        if (info.isEmpty()) i.visibility = View.GONE else i.text = info
        return v
    }

    private fun placeInfo(p: Place): String {
        var s = "Rings within ${fmtDistance(p.radiusM.toFloat())}"
        if (p.leadMin > 0) s += " • wakes you ${p.leadMin} min before"
        return s
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)
        etDraftName = findViewById(R.id.etDraftName)
        spDraftBackup = findViewById(R.id.spDraftBackup)

        spDraftBackup.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, BACKUP_VALUES.map { "Backup alarm: ${backupLabel(it)}" }
        )
        val saved = store.draft()
        if (saved != null) {
            draft = saved.stops.toMutableList()
            etDraftName.setText(saved.name)
            spDraftBackup.setSelection(BACKUP_VALUES.indexOf(saved.backupMin).coerceAtLeast(0))
        } else {
            spDraftBackup.setSelection(BACKUP_VALUES.indexOf(store.defaultBackupMin).coerceAtLeast(0))
        }

        findViewById<Button>(R.id.btnNew).setOnClickListener { ensurePerms { openPicker(null) } }
        findViewById<Button>(R.id.btnDraftAdd).setOnClickListener { ensurePerms { openPicker(null) } }
        findViewById<Button>(R.id.btnDraftStart).setOnClickListener { startTrip(buildDraftTrip()) }
        findViewById<Button>(R.id.btnDraftSave).setOnClickListener {
            val t = buildDraftTrip()
            store.addTrip(t)
            renderTrips()
            toast("Trip saved")
        }
        findViewById<Button>(R.id.btnDraftClear).setOnClickListener {
            draft.clear()
            etDraftName.setText("")
            persistDraft()
            renderDraft()
        }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            startService(Intent(this, LocationService::class.java).setAction(LocationService.ACTION_STOP))
            handler.postDelayed({ refresh() }, 600)
        }
        findViewById<Button>(R.id.btnSnooze).setOnClickListener {
            startService(Intent(this, LocationService::class.java).setAction(LocationService.ACTION_SNOOZE))
            handler.postDelayed({ refresh() }, 600)
        }
        findViewById<Button>(R.id.btnHistory).setOnClickListener {
            historyLauncher.launch(Intent(this, HistoryActivity::class.java))
        }
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        renderAll()

        if (!store.welcomeSeen) {
            AlertDialog.Builder(this)
                .setTitle("Welcome to Location Alarm 👋")
                .setMessage(
                    "1. Tap 'Choose destination on map'.\n" +
                        "2. Set how close you want to be warned, then start the alarm.\n" +
                        "3. Add several stops to build a trip, star places you visit often, or repeat a trip every day.\n\n" +
                        "It keeps running in the background and works offline with GPS. " +
                        "Use 'Save map offline' on the map screen while you have internet."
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

        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        when (i.action) {
            ACTION_QUICK -> {
                i.action = null
                val q = store.quick()
                if (q == null) toast("Open a starred place and choose 'Use for widget & tile' first")
                else startTrip(Trip.single(q, store.defaultBackupMin), false)
            }
            ACTION_TRIP -> {
                val t = Trip.fromString(i.getStringExtra("trip") ?: "")
                i.action = null
                if (t != null) startTrip(t, false)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderSchedules()
        handler.post(ticker)
    }

    override fun onPause() {
        persistDraft()
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    // ------------------------------------------------------------------ picker / trips

    private fun openPicker(edit: Place?) {
        val i = Intent(this, MapPickerActivity::class.java)
        if (edit != null) {
            i.putExtra("edit_id", edit.id).putExtra("name", edit.name).putExtra("lat", edit.lat)
                .putExtra("lng", edit.lng).putExtra("r", edit.radiusM).putExtra("tag", edit.tag)
                .putExtra("tone", edit.toneUri).putExtra("ring", edit.ringSec).putExtra("lead", edit.leadMin)
        }
        pickLauncher.launch(i)
    }

    private fun backupValue(): Int = BACKUP_VALUES[spDraftBackup.selectedItemPosition]

    private fun buildDraftTrip(): Trip {
        val nm = etDraftName.text.toString().trim()
        val t = Trip(System.currentTimeMillis(), "", draft.toList(), backupValue())
        return t.copy(name = if (nm.isEmpty()) t.summary() else nm)
    }

    private fun persistDraft() {
        if (draft.isEmpty()) store.setDraft(null)
        else store.setDraft(Trip(0L, etDraftName.text.toString().trim(), draft.toList(), backupValue()))
    }

    private fun addToDraft(p: Place) {
        draft.add(p.copy(id = System.currentTimeMillis()))
        persistDraft()
        renderDraft()
        toast("Stop ${draft.size} added to your trip")
    }

    private fun startTrip(trip: Trip, confirm: Boolean = true) {
        if (trip.stops.isEmpty()) { toast("Add at least one stop"); return }
        if (confirm) {
            val lines = trip.stops.mapIndexed { i, p ->
                "${i + 1}. ${Tags.label(p.tag)} ${p.name} (rings within ${fmtDistance(p.radiusM.toFloat())})"
            }.joinToString("\n")
            val me = lastKnownLocation(this)
            var extra = ""
            if (me != null) {
                val r = FloatArray(1)
                val f = trip.stops[0]
                android.location.Location.distanceBetween(me.latitude, me.longitude, f.lat, f.lng, r)
                extra = "\n\nFirst stop is about ${fmtDistance(r[0])} from you (straight line)."
            }
            AlertDialog.Builder(this)
                .setTitle("Start '${trip.name}'?")
                .setMessage(lines + extra)
                .setPositiveButton("Start") { _, _ -> startTrip(trip, false) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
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
            if (store.activeTrip() != null) {
                AlertDialog.Builder(this)
                    .setTitle("Replace running alarm?")
                    .setMessage("An alarm is already running. Start '${trip.name}' instead?")
                    .setPositiveButton("Replace") { _, _ -> launchTrip(trip) }
                    .setNegativeButton("Keep current", null)
                    .show()
            } else launchTrip(trip)
        }
    }

    private fun launchTrip(trip: Trip) {
        store.setActive(trip, 0)
        store.ringing = false
        store.distanceM = -1f
        store.etaSec = -1
        ContextCompat.startForegroundService(
            this,
            Intent(this, LocationService::class.java)
                .setAction(LocationService.ACTION_START)
                .putExtra("trip", trip.toJson().toString())
        )
        refresh()
        toast("Alarm set: ${trip.name}")
    }

    // ------------------------------------------------------------------ rendering

    private fun renderAll() {
        renderDraft()
        renderStars()
        renderTrips()
        renderSchedules()
    }

    private fun renderDraft() {
        findViewById<View>(R.id.cardDraft).visibility = if (draft.isEmpty()) View.GONE else View.VISIBLE
        val list = findViewById<LinearLayout>(R.id.listDraft)
        list.removeAllViews()
        draft.forEachIndexed { i, p ->
            val v = row(list, "${i + 1}. ${Tags.label(p.tag)} ${p.name}", placeInfo(p))
            val up = v.findViewById<Button>(R.id.btnA)
            if (i > 0) {
                up.visibility = View.VISIBLE
                up.text = "↑"
                up.setOnClickListener {
                    val t = draft[i]; draft[i] = draft[i - 1]; draft[i - 1] = t
                    persistDraft(); renderDraft()
                }
            }
            val del = v.findViewById<Button>(R.id.btnB)
            del.visibility = View.VISIBLE
            del.text = "✕"
            del.setOnClickListener { draft.removeAt(i); persistDraft(); renderDraft() }
            list.addView(v)
        }
    }

    private fun renderStars() {
        val list = findViewById<LinearLayout>(R.id.listStarred)
        list.removeAllViews()
        val stars = store.starred()
        val quickId = store.quick()?.id
        findViewById<View>(R.id.tvNoStars).visibility = if (stars.isEmpty()) View.VISIBLE else View.GONE
        for (p in stars) {
            val v = row(list, "${Tags.label(p.tag)} ${p.name}" + (if (p.id == quickId) "  ⚡" else ""), placeInfo(p))
            val more = v.findViewById<Button>(R.id.btnA)
            more.visibility = View.VISIBLE
            more.text = "⋯"
            val open = View.OnClickListener { showPlaceMenu(p) }
            more.setOnClickListener(open)
            v.setOnClickListener(open)
            list.addView(v)
        }
    }

    private fun showPlaceMenu(p: Place) {
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setItems(
                arrayOf(
                    "▶ Start alarm", "＋ Add to trip", "🔁 Repeat on a schedule", "✎ Edit place & options",
                    "⚡ Use for widget & quick tile", "🗑 Delete"
                )
            ) { _, w ->
                when (w) {
                    0 -> ConfirmDialog.show(
                        this, p, askName = false, requireName = false, allowRadius = true, okText = "Start alarm"
                    ) { q -> startTrip(Trip.single(q, store.defaultBackupMin), false) }
                    1 -> addToDraft(p)
                    2 -> showScheduleDialog(Trip.single(p, store.defaultBackupMin))
                    3 -> openPicker(p)
                    4 -> {
                        store.setQuick(p)
                        QuickWidget.refresh(this)
                        renderStars()
                        toast("${p.name} is now used by the widget and quick tile")
                    }
                    5 -> AlertDialog.Builder(this)
                        .setTitle("Remove ${p.name}?")
                        .setPositiveButton("Remove") { _, _ ->
                            store.removeStar(p.id)
                            if (store.quick()?.id == p.id) { store.setQuick(null); QuickWidget.refresh(this) }
                            renderStars()
                        }
                        .setNegativeButton("Keep", null)
                        .show()
                }
            }
            .show()
    }

    private fun renderTrips() {
        val list = findViewById<LinearLayout>(R.id.listTrips)
        list.removeAllViews()
        val trips = store.savedTrips()
        findViewById<View>(R.id.tvNoTrips).visibility = if (trips.isEmpty()) View.VISIBLE else View.GONE
        for (t in trips) {
            val extra = if (t.backupMin > 0) " • backup alarm ${backupLabel(t.backupMin)}" else ""
            val v = row(list, "🧳 ${t.name}", t.summary() + extra)
            val more = v.findViewById<Button>(R.id.btnA)
            more.visibility = View.VISIBLE
            more.text = "⋯"
            val open = View.OnClickListener { showTripMenu(t) }
            more.setOnClickListener(open)
            v.setOnClickListener(open)
            list.addView(v)
        }
    }

    private fun showTripMenu(t: Trip) {
        AlertDialog.Builder(this)
            .setTitle(t.name)
            .setItems(arrayOf("▶ Start trip", "🔁 Repeat on a schedule", "✎ Load into trip builder", "🗑 Delete")) { _, w ->
                when (w) {
                    0 -> startTrip(t)
                    1 -> showScheduleDialog(t)
                    2 -> {
                        draft = t.stops.toMutableList()
                        etDraftName.setText(t.name)
                        spDraftBackup.setSelection(BACKUP_VALUES.indexOf(t.backupMin).coerceAtLeast(0))
                        persistDraft()
                        renderDraft()
                    }
                    3 -> { store.removeTrip(t.id); renderTrips() }
                }
            }
            .show()
    }

    private fun renderSchedules() {
        val list = findViewById<LinearLayout>(R.id.listSched)
        list.removeAllViews()
        val items = store.schedules()
        findViewById<View>(R.id.tvNoSched).visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        for (s in items) {
            val v = row(list, "🔁 ${s.timeText()}  ${s.describeDays()}", s.trip.name)
            val cb = v.findViewById<CheckBox>(R.id.cbOn)
            cb.visibility = View.VISIBLE
            cb.isChecked = s.enabled
            cb.setOnCheckedChangeListener { _, c ->
                val n = s.copy(enabled = c)
                store.updateSchedule(n)
                Alarms.scheduleOne(this, n)
            }
            v.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Delete this schedule?")
                    .setPositiveButton("Delete") { _, _ ->
                        store.removeSchedule(s.id)
                        Alarms.cancelSchedule(this, s.id)
                        renderSchedules()
                    }
                    .setNegativeButton("Keep", null)
                    .show()
            }
            list.addView(v)
        }
    }

    private fun showScheduleDialog(trip: Trip) {
        val v = layoutInflater.inflate(R.layout.dialog_schedule, null)
        val tp = v.findViewById<TimePicker>(R.id.timePicker)
        val ids = intArrayOf(R.id.cbMon, R.id.cbTue, R.id.cbWed, R.id.cbThu, R.id.cbFri, R.id.cbSat, R.id.cbSun)
        for (k in 0..4) v.findViewById<CheckBox>(ids[k]).isChecked = true
        AlertDialog.Builder(this)
            .setTitle("Start '${trip.name}' automatically")
            .setView(v)
            .setPositiveButton("Save") { _, _ ->
                var mask = 0
                ids.forEachIndexed { k, id -> if (v.findViewById<CheckBox>(id).isChecked) mask = mask or (1 shl k) }
                if (mask == 0) {
                    toast("Pick at least one day")
                } else {
                    val s = Schedule((System.currentTimeMillis() % 1_000_000_000L).toInt(), trip, tp.hour, tp.minute, mask, true)
                    store.addSchedule(s)
                    Alarms.scheduleOne(this, s)
                    renderSchedules()
                    askBackgroundLocation()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askBackgroundLocation() {
        if (Build.VERSION.SDK_INT < 29) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) return
        AlertDialog.Builder(this)
            .setTitle("Use location in the background")
            .setMessage(
                "Location Alarm collects your device location, even when the app is closed or not in use, " +
                    "so that scheduled alarms can start by themselves and ring when you get close to your destination.\n\n" +
                    "Your location is only compared with your destination on this phone. It is not sent to us or stored on any server.\n\n" +
                    "On the next screen open Permissions > Location > Allow all the time."
            )
            .setPositiveButton("Continue") { _, _ ->
                if (Build.VERSION.SDK_INT >= 30)
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                else
                    permLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun refresh() {
        val card = findViewById<View>(R.id.cardActive)
        val title = findViewById<TextView>(R.id.tvActiveTitle)
        val info = findViewById<TextView>(R.id.tvActiveInfo)
        val stop = findViewById<Button>(R.id.btnStop)
        val snooze = findViewById<Button>(R.id.btnSnooze)
        val gps = findViewById<TextView>(R.id.tvActiveGps)
        val t = store.activeTrip()
        if (t == null || t.stops.isEmpty()) {
            card.visibility = View.GONE
            return
        }
        card.visibility = View.VISIBLE
        val idx = store.activeIdx.coerceIn(0, t.stops.size - 1)
        val p = t.stops[idx]
        val sats = "🛰 ${store.satsUsed} used / ${store.satsVisible} visible"
        val ft = store.fixTime
        gps.text = if (ft == 0L) "📡 Searching for GPS... go outdoors or near a window.\n$sats"
        else {
            val age = (System.currentTimeMillis() - ft) / 1000
            "📡 ${store.fixProv} fix ±${store.fixAcc.toInt()} m, ${age}s ago\n$sats" +
                (if (store.fixProv == "Network") "\n⚠ Network location needs internet/Wi-Fi. Offline tracking needs a GPS fix." else "")
        }
        val stopText = if (t.stops.size > 1) "Stop ${idx + 1} of ${t.stops.size} • " else ""
        if (store.ringing) {
            title.text = "⏰ ${p.name}"
            info.text = "Alarm is ringing"
            stop.text = if (idx < t.stops.size - 1) "Stop alarm & continue trip" else "Stop alarm"
            snooze.visibility = View.VISIBLE
        } else {
            val d = store.distanceM
            val eta = store.etaSec
            title.text = "Alarm active: ${p.name}"
            val first = if (d < 0f) "Waiting for GPS fix..." else "${fmtDistance(d)} to go" + (if (eta >= 0) " • about ${fmtEta(eta)}" else "")
            info.text = first + "\n" + stopText + "rings within ${fmtDistance(p.radiusM.toFloat())}"
            stop.text = "Cancel alarm"
            snooze.visibility = View.GONE
        }
    }
}
