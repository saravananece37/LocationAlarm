package com.locationalarm.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat

/**
 * Base activity that locks the app behind the phone's own unlock (fingerprint / face / PIN / pattern).
 * It locks on every fresh launch and again after the app was in the background for more than 30 seconds.
 */
abstract class LockActivity : AppCompatActivity() {

    companion object {
        private var unlockedOnce = false
        private var lastLeft = 0L
        private const val GRACE_MS = 30_000L
    }

    private val authenticators =
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    private var prompting = false
    private var overlay: View? = null
    private lateinit var prompt: BiometricPrompt
    private lateinit var promptInfo: BiometricPrompt.PromptInfo

    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)
        applySystemBarInsets()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prompt = BiometricPrompt(
            this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompting = false
                    unlockedOnce = true
                    lastLeft = System.currentTimeMillis()
                    hideOverlay()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false }
                override fun onAuthenticationFailed() {}
            }
        )
        promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Location Alarm")
            .setSubtitle("Use your phone fingerprint, face, PIN or pattern")
            .setAllowedAuthenticators(authenticators)
            .build()
    }

    override fun onStart() {
        super.onStart()
        if (needsLock()) {
            showOverlay()
            startPrompt()
        }
    }

    override fun onStop() {
        lastLeft = System.currentTimeMillis()
        super.onStop()
    }

    private fun needsLock(): Boolean {
        if (!Store(this).appLock) return false
        // no screen lock set on the phone -> nothing to unlock with
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) return false
        return !unlockedOnce || System.currentTimeMillis() - lastLeft > GRACE_MS
    }

    private fun startPrompt() {
        if (prompting) return
        prompting = true
        try { prompt.authenticate(promptInfo) } catch (e: Exception) { prompting = false }
    }

    private fun showOverlay() {
        if (overlay?.parent != null) return
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setBackgroundColor(ContextCompat.getColor(this, R.color.bg))
        box.isClickable = true
        box.isFocusable = true
        val tv = TextView(this)
        tv.text = "🔒 Location Alarm is locked"
        tv.textSize = 22f
        tv.setTextColor(ContextCompat.getColor(this, R.color.title))
        tv.gravity = Gravity.CENTER
        val b = Button(this)
        b.text = "Unlock"
        b.setOnClickListener { startPrompt() }
        box.addView(tv)
        box.addView(b)
        addContentView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay = box
    }

    private fun hideOverlay() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }
}
