package com.locationalarm.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class AlarmActivity : AppCompatActivity() {

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { finish() }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF0D47A1.toInt()))
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        setContentView(R.layout.activity_alarm)
        applySystemBarInsets()
        findViewById<TextView>(R.id.tvTitle).text = intent.getStringExtra("title") ?: "You are almost there!"
        findViewById<TextView>(R.id.tvName).text = intent.getStringExtra("name") ?: ""
        val snooze = intent.getIntExtra("snooze", 5)
        findViewById<Button>(R.id.btnDismiss).setOnClickListener {
            startService(Intent(this, LocationService::class.java).setAction(LocationService.ACTION_STOP))
            finish()
        }
        val bs = findViewById<Button>(R.id.btnSnooze)
        bs.text = "SNOOZE $snooze MIN"
        bs.setOnClickListener {
            startService(Intent(this, LocationService::class.java).setAction(LocationService.ACTION_SNOOZE))
            finish()
        }
        ContextCompat.registerReceiver(
            this, receiver, IntentFilter(LocationService.ACTION_STOPPED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (e: Exception) { }
        super.onDestroy()
    }
}
