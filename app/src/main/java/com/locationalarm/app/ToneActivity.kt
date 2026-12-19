package com.locationalarm.app

import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** Base activity with a reusable "choose alarm tone" dialog (system tones or any audio file). */
abstract class ToneActivity : LockActivity() {

    private var onTone: ((String) -> Unit)? = null

    private val sysPicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == RESULT_OK) {
                @Suppress("DEPRECATION")
                val u = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                onTone?.invoke(u?.toString() ?: "")
            }
        }

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
            if (u != null) {
                try {
                    contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: Exception) { }
                onTone?.invoke(u.toString())
            }
        }

    fun chooseTone(current: String, cb: (String) -> Unit) {
        onTone = cb
        AlertDialog.Builder(this)
            .setTitle("Alarm tone")
            .setItems(arrayOf("Phone alarm tones", "Audio file from phone", "Use default")) { _, which ->
                when (which) {
                    0 -> {
                        val existing: Uri? = if (current.isEmpty()) null else Uri.parse(current)
                        sysPicker.launch(
                            Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing)
                        )
                    }
                    1 -> filePicker.launch(arrayOf("audio/*"))
                    else -> cb("")
                }
            }
            .show()
    }
}
