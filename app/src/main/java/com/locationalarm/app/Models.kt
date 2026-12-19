package com.locationalarm.app

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Tags {
    val emojis = arrayOf("📍", "🏠", "🏢", "🚌", "🚆", "🏫", "🏥", "✈️")
    val names = arrayOf("Other", "Home", "Work", "Bus stop", "Station", "School", "Hospital", "Airport")
    fun label(i: Int): String = emojis.getOrElse(i) { "📍" }
}

val LEAD_VALUES = intArrayOf(0, 5, 10, 15, 20, 30, 45, 60)
val RING_VALUES = intArrayOf(0, 30, 60, 120, 180, 300, 600)
val BACKUP_VALUES = intArrayOf(0, 30, 60, 90, 120, 180, 240, 360)

fun leadLabel(m: Int): String = if (m == 0) "Off" else "$m min before"
fun ringLabel(s: Int): String = if (s == 0) "Default" else fmtSecs(s)
fun backupLabel(m: Int): String = if (m == 0) "Off" else if (m % 60 == 0) "after ${m / 60} h" else "after $m min"

fun fmtDistance(m: Float): String =
    if (m >= 1000f) String.format("%.1f km", m / 1000f) else "${m.toInt()} m"

fun fmtSecs(s: Int): String =
    if (s < 60) "$s sec" else if (s % 60 == 0) "${s / 60} min" else "${s / 60} min ${s % 60} sec"

fun fmtEta(sec: Int): String {
    val m = (sec + 30) / 60
    return if (m < 1) "less than 1 min" else if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

fun fmtDate(t: Long): String = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(t))

data class Place(
    val id: Long,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Int,
    val tag: Int = 0,
    val toneUri: String = "",
    val ringSec: Int = 0,
    val leadMin: Int = 0
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("lat", lat).put("lng", lng).put("r", radiusM)
        .put("tag", tag).put("tone", toneUri).put("ring", ringSec).put("lead", leadMin)

    companion object {
        fun fromJson(o: JSONObject): Place = Place(
            o.optLong("id"), o.optString("name"), o.getDouble("lat"), o.getDouble("lng"),
            o.optInt("r", 1000), o.optInt("tag", 0), o.optString("tone", ""),
            o.optInt("ring", 0), o.optInt("lead", 0)
        )
        fun fromString(s: String): Place? = try { fromJson(JSONObject(s)) } catch (e: Exception) { null }
    }
}

data class Trip(val id: Long, val name: String, val stops: List<Place>, val backupMin: Int = 0) {
    fun toJson(): JSONObject {
        val a = JSONArray()
        stops.forEach { a.put(it.toJson()) }
        return JSONObject().put("id", id).put("name", name).put("stops", a).put("backup", backupMin)
    }

    fun summary(): String = stops.joinToString(" → ") { it.name }

    companion object {
        fun fromJson(o: JSONObject): Trip {
            val a = o.getJSONArray("stops")
            val l = ArrayList<Place>()
            for (i in 0 until a.length()) l.add(Place.fromJson(a.getJSONObject(i)))
            return Trip(o.optLong("id"), o.optString("name"), l, o.optInt("backup", 0))
        }
        fun fromString(s: String): Trip? = try { fromJson(JSONObject(s)) } catch (e: Exception) { null }
        fun single(p: Place, backup: Int = 0): Trip = Trip(System.currentTimeMillis(), p.name, listOf(p), backup)
    }
}

data class Schedule(val id: Int, val trip: Trip, val hour: Int, val minute: Int, val days: Int, val enabled: Boolean) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("trip", trip.toJson())
        .put("h", hour).put("m", minute).put("days", days).put("on", enabled)

    fun describeDays(): String {
        if (days == 127) return "Every day"
        if (days == 31) return "Mon-Fri"
        val n = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        return n.filterIndexed { i, _ -> (days shr i) and 1 == 1 }.joinToString(", ")
    }

    fun timeText(): String = String.format("%02d:%02d", hour, minute)

    companion object {
        fun fromJson(o: JSONObject): Schedule = Schedule(
            o.getInt("id"), Trip.fromJson(o.getJSONObject("trip")),
            o.getInt("h"), o.getInt("m"), o.getInt("days"), o.optBoolean("on", true)
        )
    }
}

data class HistoryItem(
    val id: Long, val tripName: String, val start: Long, val end: Long,
    val status: String, val reached: Int, val total: Int, val trip: Trip
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", tripName).put("start", start)
        .put("end", end).put("status", status).put("reached", reached).put("total", total)
        .put("trip", trip.toJson())

    companion object {
        fun fromJson(o: JSONObject): HistoryItem = HistoryItem(
            o.optLong("id"), o.optString("name"), o.optLong("start"), o.optLong("end"),
            o.optString("status"), o.optInt("reached"), o.optInt("total"),
            Trip.fromJson(o.getJSONObject("trip"))
        )
    }
}
