package com.locationalarm.app

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class HistoryActivity : LockActivity() {

    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        store = Store(this)
        findViewById<Button>(R.id.btnClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear all trip history?")
                .setPositiveButton("Clear") { _, _ -> store.clearHistory(); render() }
                .setNegativeButton("Keep", null)
                .show()
        }
        render()
    }

    private fun render() {
        val list = findViewById<LinearLayout>(R.id.listHistory)
        list.removeAllViews()
        val items = store.history()
        findViewById<TextView>(R.id.tvNoHistory).visibility =
            if (items.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        for (h in items) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_row, list, false)
            val icon = if (h.status == "Completed") "✓" else "✕"
            v.findViewById<TextView>(R.id.tvName).text = "$icon ${h.tripName}"
            val mins = ((h.end - h.start) / 60000L).coerceAtLeast(0)
            v.findViewById<TextView>(R.id.tvInfo).text =
                "${fmtDate(h.start)} • ${h.reached}/${h.total} stops • $mins min • ${h.status}"
            v.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle(h.tripName)
                    .setItems(arrayOf("▶ Run this trip again", "🗑 Delete")) { _, w ->
                        if (w == 0) {
                            setResult(RESULT_OK, Intent().putExtra("trip", h.trip.toJson().toString()))
                            finish()
                        } else {
                            store.removeHistory(h.id)
                            render()
                        }
                    }
                    .show()
            }
            list.addView(v)
        }
    }
}
