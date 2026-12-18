package com.locationalarm.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polygon
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class MapPickerActivity : AppCompatActivity() {

    private lateinit var map: MapView
    private lateinit var etName: EditText
    private lateinit var tvRadius: TextView
    private val circle = Polygon()
    private var radiusM = 2000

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

        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)

        val start = lastKnown()
        if (start != null) {
            map.controller.setZoom(14.0)
            map.controller.setCenter(GeoPoint(start.latitude, start.longitude))
        } else {
            map.controller.setZoom(5.0)
            map.controller.setCenter(GeoPoint(20.59, 78.96))
        }

        circle.fillPaint.color = 0x331565C0
        circle.outlinePaint.color = 0xFF1565C0.toInt()
        circle.outlinePaint.strokeWidth = 4f
        circle.setOnClickListener { _, _, _ -> true }
        map.overlays.add(circle)
        map.addMapListener(object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean { updateCircle(); return false }
            override fun onZoom(event: ZoomEvent?): Boolean { updateCircle(); return false }
        })

        val seek = findViewById<SeekBar>(R.id.seekRadius)
        seek.progress = radiusM / 250 - 1
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                radiusM = (progress + 1) * 250
                updateCircle()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        updateCircle()

        findViewById<Button>(R.id.btnSearch).setOnClickListener { search() }
        findViewById<Button>(R.id.btnMyLoc).setOnClickListener {
            val l = lastKnown()
            if (l == null) toast("No GPS location yet. Open the sky view or turn GPS on.")
            else {
                map.controller.setZoom(15.0)
                map.controller.animateTo(GeoPoint(l.latitude, l.longitude))
            }
        }
        findViewById<Button>(R.id.btnOffline).setOnClickListener { saveOffline() }
        findViewById<Button>(R.id.btnSaveOnly).setOnClickListener { done(start = false, star = true) }
        findViewById<Button>(R.id.btnStart).setOnClickListener {
            done(start = true, star = findViewById<CheckBox>(R.id.cbStar).isChecked)
        }
    }

    private fun updateCircle() {
        val c = map.mapCenter
        circle.setPoints(Polygon.pointsAsCircle(GeoPoint(c.latitude, c.longitude), radiusM.toDouble()))
        tvRadius.text = "Ring when within ${fmtDistance(radiusM.toFloat())} of the pin"
        map.invalidate()
    }

    private fun done(start: Boolean, star: Boolean) {
        val c = map.mapCenter
        var name = etName.text.toString().trim()
        if (name.isEmpty()) name = String.format("%.4f, %.4f", c.latitude, c.longitude)
        setResult(
            RESULT_OK,
            Intent().putExtra("name", name)
                .putExtra("lat", c.latitude)
                .putExtra("lng", c.longitude)
                .putExtra("r", radiusM)
                .putExtra("start", start)
                .putExtra("star", star)
        )
        finish()
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): Location? {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }
            .maxByOrNull { it.time }
    }

    private fun search() {
        val q = findViewById<EditText>(R.id.etSearch).text.toString().trim()
        if (q.isEmpty()) return
        Thread {
            try {
                val u = URL("https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" + URLEncoder.encode(q, "UTF-8"))
                val con = u.openConnection() as HttpURLConnection
                con.setRequestProperty("User-Agent", "LocationAlarmApp/1.0")
                con.connectTimeout = 8000
                con.readTimeout = 8000
                val txt = con.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(txt)
                if (arr.length() == 0) {
                    runOnUiThread { toast("Place not found") }
                } else {
                    val o = arr.getJSONObject(0)
                    val lat = o.getString("lat").toDouble()
                    val lon = o.getString("lon").toDouble()
                    val nm = o.optString("display_name").split(",")[0]
                    runOnUiThread {
                        map.controller.setZoom(14.0)
                        map.controller.setCenter(GeoPoint(lat, lon))
                        if (etName.text.isNullOrBlank()) etName.setText(nm)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Search needs internet") }
            }
        }.start()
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
        toast("Downloading $tiles map tiles...")
        cm.downloadAreaAsync(this, bb, zMin, zMax, object : CacheManager.CacheManagerCallback {
            override fun onTaskComplete() { runOnUiThread { toast("Offline map saved") } }
            override fun onTaskFailed(errors: Int) { runOnUiThread { toast("Some tiles failed ($errors). Check internet.") } }
            override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {}
            override fun downloadStarted() {}
            override fun setPossibleTilesInArea(total: Int) {}
        })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onResume() { super.onResume(); map.onResume() }
    override fun onPause() { map.onPause(); super.onPause() }
}
