package com.locationalarm.app

import android.location.Location
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** Shows exactly what was selected (name, coordinates, distance from you, radius) before anything is saved or started. */
object ConfirmDialog {

    fun show(
        a: AppCompatActivity, p: Place, askName: Boolean, requireName: Boolean,
        allowRadius: Boolean, okText: String, onOk: (Place) -> Unit
    ) {
        val v = LayoutInflater.from(a).inflate(R.layout.dialog_confirm, null)
        val et = v.findViewById<EditText>(R.id.etConfName)
        val seek = v.findViewById<SeekBar>(R.id.seekConfRadius)
        val tvR = v.findViewById<TextView>(R.id.tvConfRadius)
        var radius = p.radiusM

        et.visibility = if (askName) View.VISIBLE else View.GONE
        et.setText(p.name)
        val coords = String.format("%.5f, %.5f", p.lat, p.lng)
        v.findViewById<TextView>(R.id.tvConfCoords).text =
            if (askName) "📍 $coords" else "📍 ${p.name}\n$coords"

        val me = lastKnownLocation(a)
        v.findViewById<TextView>(R.id.tvConfDist).text = if (me != null) {
            val r = FloatArray(1)
            Location.distanceBetween(me.latitude, me.longitude, p.lat, p.lng, r)
            "About ${fmtDistance(r[0])} from you in a straight line (the road is longer)."
        } else "Turn on GPS to see how far this is from you."

        tvR.text = "Rings within ${fmtDistance(radius.toFloat())}"
        if (allowRadius) {
            seek.visibility = View.VISIBLE
            seek.progress = (radius / 250 - 1).coerceIn(0, 199)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                    radius = (progress + 1) * 250
                    tvR.text = "Rings within ${fmtDistance(radius.toFloat())}"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        } else seek.visibility = View.GONE

        val dlg = AlertDialog.Builder(a)
            .setTitle("Confirm destination")
            .setView(v)
            .setPositiveButton(okText, null)
            .setNegativeButton("Change", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val nm = et.text.toString().trim()
                if (askName && requireName && nm.isEmpty()) {
                    et.error = "Please give this place a name"
                    return@setOnClickListener
                }
                dlg.dismiss()
                val finalName = if (askName) (if (nm.isEmpty()) "Destination" else nm) else p.name
                onOk(p.copy(name = finalName, radiusM = radius))
            }
        }
        dlg.show()
    }
}
