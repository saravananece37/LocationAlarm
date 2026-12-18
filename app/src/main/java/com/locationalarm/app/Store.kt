package com.locationalarm.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Place(val id: Long, val name: String, val lat: Double, val lng: Double, val radiusM: Int) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("lat", lat).put("lng", lng).put("r", radiusM)

    companion object {
        fun fromJson(o: JSONObject): Place =
            Place(o.optLong("id"), o.optString("name"), o.getDouble("lat"), o.getDouble("lng"), o.optInt("r", 1000))
    }
}

fun fmtDistance(m: Float): String =
    if (m >= 1000f) String.format("%.1f km", m / 1000f) else "${m.toInt()} m"

class Store(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("location_alarm", Context.MODE_PRIVATE)

    var ringSeconds: Int
        get() = p.getInt("ring_seconds", 60)
        set(v) { p.edit().putInt("ring_seconds", v).apply() }

    var vibrate: Boolean
        get() = p.getBoolean("vibrate", true)
        set(v) { p.edit().putBoolean("vibrate", v).apply() }

    var maxVolume: Boolean
        get() = p.getBoolean("max_volume", true)
        set(v) { p.edit().putBoolean("max_volume", v).apply() }

    var welcomeSeen: Boolean
        get() = p.getBoolean("welcome_seen", false)
        set(v) { p.edit().putBoolean("welcome_seen", v).apply() }

    var distanceM: Float
        get() = p.getFloat("distance", -1f)
        set(v) { p.edit().putFloat("distance", v).apply() }

    var ringing: Boolean
        get() = p.getBoolean("ringing", false)
        set(v) { p.edit().putBoolean("ringing", v).apply() }

    fun active(): Place? {
        val s = p.getString("active", "") ?: ""
        if (s.isEmpty()) return null
        return try { Place.fromJson(JSONObject(s)) } catch (e: Exception) { null }
    }

    fun setActive(pl: Place?) {
        p.edit().putString("active", pl?.toJson()?.toString() ?: "").apply()
    }

    fun starred(): MutableList<Place> {
        val out = mutableListOf<Place>()
        try {
            val arr = JSONArray(p.getString("starred", "[]"))
            for (i in 0 until arr.length()) out.add(Place.fromJson(arr.getJSONObject(i)))
        } catch (e: Exception) { }
        return out
    }

    private fun saveStarred(list: List<Place>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        p.edit().putString("starred", arr.toString()).apply()
    }

    fun addStar(pl: Place) {
        val l = starred()
        l.add(0, pl)
        saveStarred(l)
    }

    fun removeStar(id: Long) {
        saveStarred(starred().filter { it.id != id })
    }
}
