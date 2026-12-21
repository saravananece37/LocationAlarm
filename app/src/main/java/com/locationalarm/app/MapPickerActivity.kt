package com.locationalarm.app

import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ScrollView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val NOMINATIM_UA = "LocationAlarm/1.0 (Android app; com.location_alarm.app)"

class MapPickerActivity : ToneActivity() {

    private lateinit var map: MapView
    private lateinit var etName: EditText
    private lateinit var tvRadius: TextView
    private lateinit var tvSelected: TextView
    private lateinit var btnTone: Button
    private lateinit var spTag: Spinner
    private lateinit var spLead: Spinner
    private lateinit var spRing: Spinner
    private lateinit var marker: Marker
    private val circle = Polygon()
    private var selected: GeoPoint? = null
    private var autoName: String? = null
    private var radiusM = 2000
    private var toneUri = ""
    private var editId = 0L
    private val coordRe = Regex("""^\s*(-?\d+(\.\d+)?)\s*[,; ]\s*(-?\d+(\.\d+)?)\s*$""")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cfg = Configuration.getInstance()
        cfg.load(applicationContext, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        cfg.userAgentValue = packageName
        cfg.osmdroidBasePath = File(filesDir, "osmdroid")
        cfg.osmdroidTileCache = File(filesDir, "osmdroid/tiles")
        cfg.tileFileSystemCacheMaxBytes = 600L * 1024 * 1024
        cfg.tileFileSystemCacheTrimBytes = 500L * 1024 * 1024

        setContentView(R.layout.activity_map)
        map = findViewById(R.id.map)
        etName = findViewById(R.id.etName)
        tvRadius = findViewById(R.id.tvRadius)
        tvSelected = findViewById(R.id.tvSelected)
        btnTone = findViewById(R.id.btnTone)
        spTag = findViewById(R.id.spTag)
        spLead = findViewById(R.id.spLead)
        spRing = findViewById(R.id.spRing)

        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)

        spTag.adapter = adapter(Tags.names.mapIndexed { i, n -> "${Tags.emojis[i]} $n" })
        spLead.adapter = adapter(LEAD_VALUES.map { leadLabel(it) })
        spRing.adapter = adapter(RING_VALUES.map { ringLabel(it) })

        // overlays: tap receiver (bottom), radius circle, marker. Circle + marker stay hidden until a place is chosen.
        val recv = object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean { if (p != null) select(p, null); return true }
            override fun longPressHelper(p: GeoPoint?): Boolean { if (p != null) select(p, null); return true }
        }
        map.overlays.add(MapEventsOverlay(recv))
        circle.fillPaint.color = 0x331565C0
        circle.outlinePaint.color = 0xFF1565C0.toInt()
        circle.outlinePaint.strokeWidth = 4f
        circle.setOnClickListener { _, _, _ -> false }
        circle.isEnabled = false
        map.overlays.add(circle)
        marker = Marker(map)
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        marker.setOnMarkerClickListener { _, _ -> true }
        marker.isEnabled = false
        map.overlays.add(marker)

        setActionsEnabled(false)

        // The bottom panel may use at most ~40% of the screen so there is always room to tap the map.
        val panel = findViewById<ScrollView>(R.id.panel)
        panel.viewTreeObserver.addOnGlobalLayoutListener {
            val max = (resources.displayMetrics.heightPixels * 0.40).toInt()
            val lp = panel.layoutParams
            if (panel.height > max && lp.height != max) { lp.height = max; panel.layoutParams = lp }
        }

        editId = intent.getLongExtra("edit_id", 0L)
        val editing = editId != 0L
        var startPoint: GeoPoint? = null
        if (editing) {
            etName.setText(intent.getStringExtra("name") ?: "")
            radiusM = intent.getIntExtra("r", 2000)
            toneUri = intent.getStringExtra("tone") ?: ""
            spTag.setSelection(intent.getIntExtra("tag", 0).coerceIn(0, Tags.names.size - 1))
            spLead.setSelection(LEAD_VALUES.indexOf(intent.getIntExtra("lead", 0)).coerceAtLeast(0))
            spRing.setSelection(RING_VALUES.indexOf(intent.getIntExtra("ring", 0)).coerceAtLeast(0))
            startPoint = GeoPoint(intent.getDoubleExtra("lat", 0.0), intent.getDoubleExtra("lng", 0.0))
            findViewById<View>(R.id.rowActions1).visibility = View.GONE
            findViewById<View>(R.id.rowActions2).visibility = View.GONE
            findViewById<View>(R.id.cbStar).visibility = View.GONE
            findViewById<View>(R.id.btnSaveChanges).visibility = View.VISIBLE
            findViewById<View>(R.id.boxOptions).visibility = View.VISIBLE
        }
        updateToneLabel()

        val last = lastKnownLocation(this)
        when {
            startPoint != null -> { map.controller.setZoom(15.0); map.controller.setCenter(startPoint) }
            last != null -> { map.controller.setZoom(12.0); map.controller.setCenter(GeoPoint(last.latitude, last.longitude)) }
            else -> { map.controller.setZoom(5.0); map.controller.setCenter(GeoPoint(20.59, 78.96)) }
        }
        tvRadius.text = "Ring when within ${fmtDistance(radiusM.toFloat())} of the destination"
        if (startPoint != null) select(startPoint, intent.getStringExtra("name"))

        val seek = findViewById<SeekBar>(R.id.seekRadius)
        seek.progress = (radiusM / 250 - 1).coerceIn(0, 199)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                radiusM = (progress + 1) * 250
                updateCircle()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        findViewById<Button>(R.id.btnMore).setOnClickListener {
            val box = findViewById<View>(R.id.boxOptions)
            box.visibility = if (box.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            val lp = panel.layoutParams
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            panel.layoutParams = lp
        }
        btnTone.setOnClickListener { chooseTone(toneUri) { toneUri = it; updateToneLabel() } }
        findViewById<Button>(R.id.btnSearch).setOnClickListener { search() }
        findViewById<EditText>(R.id.etSearch).setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { search(); true } else false
        }
        findViewById<Button>(R.id.btnMyLoc).setOnClickListener {
            val l = lastKnownLocation(this)
            if (l == null) toast("No GPS location yet. Turn GPS on and wait a moment.")
            else {
                map.controller.setZoom(15.0)
                map.controller.animateTo(GeoPoint(l.latitude, l.longitude))
            }
        }
        findViewById<Button>(R.id.btnOffline).setOnClickListener { saveOffline() }
        findViewById<Button>(R.id.btnSaveOnly).setOnClickListener { done("star") }
        findViewById<Button>(R.id.btnAddTrip).setOnClickListener { done("trip") }
        findViewById<Button>(R.id.btnStart).setOnClickListener { done("start") }
        findViewById<Button>(R.id.btnSaveChanges).setOnClickListener { done("edit") }
    }

    private fun adapter(items: List<String>): ArrayAdapter<String> =
        ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)

    private fun setActionsEnabled(on: Boolean) {
        for (id in intArrayOf(R.id.btnSaveOnly, R.id.btnAddTrip, R.id.btnStart, R.id.btnSaveChanges))
            findViewById<Button>(id).isEnabled = on
    }

    private fun updateToneLabel() {
        btnTone.text = "🔔 Tone: ${toneTitle(this, toneUri)}"
    }

    /** The user chose this point on the map (tap, long-press, search result or typed coordinates). */
    private fun select(p: GeoPoint, name: String?) {
        selected = p
        marker.position = p
        marker.isEnabled = true
        circle.isEnabled = true
        setActionsEnabled(true)
        updateCircle()

        val me = lastKnownLocation(this)
        val dist = if (me != null) {
            val r = FloatArray(1)
            Location.distanceBetween(me.latitude, me.longitude, p.latitude, p.longitude, r)
            " • about ${fmtDistance(r[0])} from you"
        } else ""
        tvSelected.text = "📍 " + String.format("%.5f, %.5f", p.latitude, p.longitude) + dist

        if (etName.text.toString() == autoName) etName.setText("")
        autoName = null
        if (name != null) {
            if (etName.text.isNullOrBlank()) { etName.setText(name); autoName = name }
        } else reverseName(p)
        map.invalidate()
    }

    private fun updateCircle() {
        tvRadius.text = "Ring when within ${fmtDistance(radiusM.toFloat())} of the destination"
        val s = selected ?: return
        circle.setPoints(Polygon.pointsAsCircle(s, radiusM.toDouble()))
        map.invalidate()
    }

    /** Builds a short readable name such as "Koyambedu, Chennai" from a Nominatim result. */
    private fun niceName(o: JSONObject): String {
        val addr = o.optJSONObject("address")
        var first = o.optString("name")
        if (first.isBlank() && addr != null) {
            for (k in arrayOf("road", "neighbourhood", "suburb", "hamlet", "village", "city_district")) {
                val v = addr.optString(k)
                if (v.isNotBlank()) { first = v; break }
            }
        }
        if (first.isBlank()) first = o.optString("display_name").split(",")[0].trim()
        var city = ""
        if (addr != null) {
            for (k in arrayOf("city", "town", "village", "county", "state_district")) {
                val v = addr.optString(k)
                if (v.isNotBlank()) { city = v; break }
            }
        }
        return if (city.isNotBlank() && city != first) "$first, $city" else first
    }

    /** Looks up a place name when online. Offline it simply stays empty (the place is then saved as "Destination"). */
    private fun reverseName(p: GeoPoint) {
        Thread {
            try {
                val u = URL("https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=17&addressdetails=1&lat=${p.latitude}&lon=${p.longitude}")
                val con = u.openConnection() as HttpURLConnection
                con.setRequestProperty("User-Agent", NOMINATIM_UA)
                con.setRequestProperty("Accept-Language", java.util.Locale.getDefault().toLanguageTag())
                con.connectTimeout = 8000
                con.readTimeout = 8000
                val o = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
                val nm = niceName(o)
                if (nm.isNotBlank()) runOnUiThread {
                    if (selected == p && etName.text.isNullOrBlank()) { etName.setText(nm); autoName = nm }
                }
            } catch (e: Exception) { }
        }.start()
    }

    private fun done(action: String) {
        val s = selected
        if (s == null) {
            toast("Tap on the map to choose a destination first")
            return
        }
        val needName = false // a place without a name is saved as "Destination"
        val base = Place(
            editId, etName.text.toString().trim(), s.latitude, s.longitude, radiusM,
            spTag.selectedItemPosition, toneUri, RING_VALUES[spRing.selectedItemPosition],
            LEAD_VALUES[spLead.selectedItemPosition]
        )
        val ok = when (action) {
            "start" -> "Start alarm"
            "trip" -> "Add to trip"
            "edit" -> "Save changes"
            else -> "Save place"
        }
        ConfirmDialog.show(this, base, askName = true, requireName = needName, allowRadius = false, okText = ok) { p ->
            setResult(
                RESULT_OK,
                Intent().putExtra("action", action)
                    .putExtra("edit_id", editId)
                    .putExtra("name", p.name)
                    .putExtra("lat", p.lat)
                    .putExtra("lng", p.lng)
                    .putExtra("r", p.radiusM)
                    .putExtra("tag", p.tag)
                    .putExtra("tone", p.toneUri)
                    .putExtra("ring", p.ringSec)
                    .putExtra("lead", p.leadMin)
                    .putExtra("star", findViewById<CheckBox>(R.id.cbStar).isChecked)
            )
            finish()
        }
    }

    private fun search() {
        val q = findViewById<EditText>(R.id.etSearch).text.toString().trim()
        if (q.isEmpty()) return
        // typed coordinates work fully offline, e.g. "12.9716, 77.5946"
        val m = coordRe.find(q)
        if (m != null) {
            val lat = m.groupValues[1].toDouble()
            val lng = m.groupValues[3].toDouble()
            if (lat in -90.0..90.0 && lng in -180.0..180.0) {
                val p = GeoPoint(lat, lng)
                map.controller.setZoom(15.0)
                map.controller.setCenter(p)
                select(p, null)
                return
            }
        }
        Thread {
            try {
                val bb = map.boundingBox
                val view = "&viewbox=${bb.lonWest},${bb.latNorth},${bb.lonEast},${bb.latSouth}"
                val u = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=8$view&q=" + URLEncoder.encode(q, "UTF-8"))
                val con = u.openConnection() as HttpURLConnection
                con.setRequestProperty("User-Agent", NOMINATIM_UA)
                con.setRequestProperty("Accept-Language", java.util.Locale.getDefault().toLanguageTag())
                con.connectTimeout = 10000
                con.readTimeout = 10000
                val arr = JSONArray(con.inputStream.bufferedReader().use { it.readText() })
                runOnUiThread { showResults(arr) }
            } catch (e: Exception) {
                runOnUiThread { toast("Search needs internet. Offline you can tap the map or type coordinates like 12.97, 77.59") }
            }
        }.start()
    }

    private fun showResults(arr: JSONArray) {
        if (arr.length() == 0) { toast("Place not found. Try a different spelling, add the city name, or tap the map."); return }
        val names = ArrayList<String>()
        for (i in 0 until arr.length()) names.add(arr.getJSONObject(i).optString("display_name").take(90))
        fun go(i: Int) {
            val o = arr.getJSONObject(i)
            val p = GeoPoint(o.getString("lat").toDouble(), o.getString("lon").toDouble())
            map.controller.setZoom(14.0)
            map.controller.setCenter(p)
            select(p, niceName(o))
        }
        if (arr.length() == 1) go(0)
        else AlertDialog.Builder(this).setTitle("Which one?").setItems(names.toTypedArray()) { _, w -> go(w) }.show()
    }

    private fun saveOffline() {
        val cm = CacheManager(map)
        val bb = map.boundingBox
        val zMin = map.zoomLevelDouble.toInt().coerceIn(4, 16)
        val zMax = (zMin + 2).coerceAtMost(17)
        val tiles = cm.possibleTilesInArea(bb, zMin, zMax)
        if (tiles > 3000) {
            toast("Area too big ($tiles tiles). Zoom in closer and try again.")
            return
        }
        toast("Downloading $tiles map tiles. Keep the app open until it says saved.")
        cm.downloadAreaAsync(this, bb, zMin, zMax, object : CacheManager.CacheManagerCallback {
            override fun onTaskComplete() { runOnUiThread { toast("Offline map saved") } }
            override fun onTaskFailed(errors: Int) { runOnUiThread { toast("Offline map: $errors tiles could not be downloaded. Check your internet connection and try again.") } }
            override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {}
            override fun downloadStarted() {}
            override fun setPossibleTilesInArea(total: Int) {}
        })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onResume() { super.onResume(); map.onResume() }
    override fun onPause() { map.onPause(); super.onPause() }
}
