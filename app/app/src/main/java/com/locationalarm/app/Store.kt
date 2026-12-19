package com.locationalarm.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Store(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("location_alarm", Context.MODE_PRIVATE)

    private val transientKeys = setOf(
        "distance", "eta", "ringing", "active_trip", "active_idx", "active_reached", "active_start",
        "fix_time", "fix_acc", "fix_prov", "sats_used", "sats_vis"
    )

    // ---------- settings ----------
    var ringSeconds: Int
        get() = p.getInt("ring_seconds", 60)
        set(v) { p.edit().putInt("ring_seconds", v).apply() }
    var snoozeMin: Int
        get() = p.getInt("snooze_min", 5)
        set(v) { p.edit().putInt("snooze_min", v).apply() }
    var repeatUntil: Boolean
        get() = p.getBoolean("repeat_until", false)
        set(v) { p.edit().putBoolean("repeat_until", v).apply() }
    var vibrate: Boolean
        get() = p.getBoolean("vibrate", true)
        set(v) { p.edit().putBoolean("vibrate", v).apply() }
    var maxVolume: Boolean
        get() = p.getBoolean("max_volume", true)
        set(v) { p.edit().putBoolean("max_volume", v).apply() }
    var gradual: Boolean
        get() = p.getBoolean("gradual", false)
        set(v) { p.edit().putBoolean("gradual", v).apply() }
    var toneUri: String
        get() = p.getString("tone", "") ?: ""
        set(v) { p.edit().putString("tone", v).apply() }
    var gpsWarn: Boolean
        get() = p.getBoolean("gps_warn", true)
        set(v) { p.edit().putBoolean("gps_warn", v).apply() }
    var smsOn: Boolean
        get() = p.getBoolean("sms_on", false)
        set(v) { p.edit().putBoolean("sms_on", v).apply() }
    var smsNumber: String
        get() = p.getString("sms_number", "") ?: ""
        set(v) { p.edit().putString("sms_number", v).apply() }
    var smsName: String
        get() = p.getString("sms_name", "") ?: ""
        set(v) { p.edit().putString("sms_name", v).apply() }
    var defaultBackupMin: Int
        get() = p.getInt("default_backup", 0)
        set(v) { p.edit().putInt("default_backup", v).apply() }
    var themeMode: Int
        get() = p.getInt("theme_mode", 0)
        set(v) { p.edit().putInt("theme_mode", v).apply() }
    var appLock: Boolean
        get() = p.getBoolean("app_lock", true)
        set(v) { p.edit().putBoolean("app_lock", v).apply() }
    var fixTime: Long
        get() = p.getLong("fix_time", 0L)
        set(v) { p.edit().putLong("fix_time", v).apply() }
    var fixAcc: Float
        get() = p.getFloat("fix_acc", 0f)
        set(v) { p.edit().putFloat("fix_acc", v).apply() }
    var fixProv: String
        get() = p.getString("fix_prov", "") ?: ""
        set(v) { p.edit().putString("fix_prov", v).apply() }
    var satsUsed: Int
        get() = p.getInt("sats_used", 0)
        set(v) { p.edit().putInt("sats_used", v).apply() }
    var satsVisible: Int
        get() = p.getInt("sats_vis", 0)
        set(v) { p.edit().putInt("sats_vis", v).apply() }
    var welcomeSeen: Boolean
        get() = p.getBoolean("welcome_seen", false)
        set(v) { p.edit().putBoolean("welcome_seen", v).apply() }

    // ---------- live state (written by the service) ----------
    var distanceM: Float
        get() = p.getFloat("distance", -1f)
        set(v) { p.edit().putFloat("distance", v).apply() }
    var etaSec: Int
        get() = p.getInt("eta", -1)
        set(v) { p.edit().putInt("eta", v).apply() }
    var ringing: Boolean
        get() = p.getBoolean("ringing", false)
        set(v) { p.edit().putBoolean("ringing", v).apply() }
    var activeIdx: Int
        get() = p.getInt("active_idx", 0)
        set(v) { p.edit().putInt("active_idx", v).apply() }
    var activeReached: Int
        get() = p.getInt("active_reached", 0)
        set(v) { p.edit().putInt("active_reached", v).apply() }
    var activeStart: Long
        get() = p.getLong("active_start", 0L)
        set(v) { p.edit().putLong("active_start", v).apply() }

    fun activeTrip(): Trip? = Trip.fromString(p.getString("active_trip", "") ?: "")

    fun setActive(t: Trip?, idx: Int) {
        p.edit().putString("active_trip", t?.toJson()?.toString() ?: "").putInt("active_idx", idx).apply()
    }

    // ---------- generic list helpers ----------
    private fun <T> readList(key: String, f: (JSONObject) -> T): MutableList<T> {
        val out = mutableListOf<T>()
        try {
            val a = JSONArray(p.getString(key, "[]"))
            for (i in 0 until a.length()) out.add(f(a.getJSONObject(i)))
        } catch (e: Exception) { }
        return out
    }

    private fun writeList(key: String, items: List<JSONObject>) {
        val a = JSONArray()
        items.forEach { a.put(it) }
        p.edit().putString(key, a.toString()).apply()
    }

    // ---------- starred places ----------
    fun starred(): MutableList<Place> = readList("starred") { Place.fromJson(it) }
    private fun saveStarred(l: List<Place>) = writeList("starred", l.map { it.toJson() })
    fun addStar(pl: Place) { val l = starred(); l.add(0, pl); saveStarred(l) }
    fun updateStar(pl: Place) { saveStarred(starred().map { if (it.id == pl.id) pl else it }) }
    fun removeStar(id: Long) { saveStarred(starred().filter { it.id != id }) }

    // ---------- quick place (widget + tile) ----------
    fun quick(): Place? = Place.fromString(p.getString("quick", "") ?: "")
    fun setQuick(pl: Place?) { p.edit().putString("quick", pl?.toJson()?.toString() ?: "").apply() }

    // ---------- trip builder draft ----------
    fun draft(): Trip? = Trip.fromString(p.getString("draft", "") ?: "")
    fun setDraft(t: Trip?) { p.edit().putString("draft", t?.toJson()?.toString() ?: "").apply() }

    // ---------- saved trips ----------
    fun savedTrips(): MutableList<Trip> = readList("trips") { Trip.fromJson(it) }
    private fun saveTrips(l: List<Trip>) = writeList("trips", l.map { it.toJson() })
    fun addTrip(t: Trip) { val l = savedTrips(); l.add(0, t); saveTrips(l) }
    fun removeTrip(id: Long) { saveTrips(savedTrips().filter { it.id != id }) }

    // ---------- recurring schedules ----------
    fun schedules(): MutableList<Schedule> = readList("schedules") { Schedule.fromJson(it) }
    private fun saveSchedules(l: List<Schedule>) = writeList("schedules", l.map { it.toJson() })
    fun schedule(id: Int): Schedule? = schedules().firstOrNull { it.id == id }
    fun addSchedule(s: Schedule) { val l = schedules(); l.add(s); saveSchedules(l) }
    fun updateSchedule(s: Schedule) { saveSchedules(schedules().map { if (it.id == s.id) s else it }) }
    fun removeSchedule(id: Int) { saveSchedules(schedules().filter { it.id != id }) }

    // ---------- trip history ----------
    fun history(): MutableList<HistoryItem> = readList("history") { HistoryItem.fromJson(it) }
    fun addHistory(h: HistoryItem) {
        val l = history()
        l.add(0, h)
        writeList("history", l.take(200).map { it.toJson() })
    }
    fun removeHistory(id: Long) { writeList("history", history().filter { it.id != id }.map { it.toJson() }) }
    fun clearHistory() { p.edit().putString("history", "[]").apply() }

    // ---------- backup / restore ----------
    fun exportJson(): String {
        val o = JSONObject()
        for ((k, v) in p.all) {
            if (k in transientKeys) continue
            val e = JSONObject()
            when (v) {
                is String -> e.put("t", "s").put("v", v)
                is Int -> e.put("t", "i").put("v", v)
                is Boolean -> e.put("t", "b").put("v", v)
                is Float -> e.put("t", "f").put("v", v.toDouble())
                is Long -> e.put("t", "l").put("v", v)
                else -> continue
            }
            o.put(k, e)
        }
        return o.toString()
    }

    fun importJson(s: String): Boolean {
        return try {
            val o = JSONObject(s)
            val ed = p.edit()
            for (k in o.keys()) {
                if (k in transientKeys) continue
                val e = o.getJSONObject(k)
                when (e.getString("t")) {
                    "s" -> ed.putString(k, e.getString("v"))
                    "i" -> ed.putInt(k, e.getInt("v"))
                    "b" -> ed.putBoolean(k, e.getBoolean("v"))
                    "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                    "l" -> ed.putLong(k, e.getLong("v"))
                }
            }
            ed.apply()
            true
        } catch (e: Exception) {
            false
        }
    }
}
