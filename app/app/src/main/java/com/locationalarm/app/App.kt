package com.locationalarm.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

fun themeToMode(i: Int): Int = when (i) {
    1 -> AppCompatDelegate.MODE_NIGHT_NO
    2 -> AppCompatDelegate.MODE_NIGHT_YES
    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(themeToMode(Store(this).themeMode))
    }
}
