package com.bimmerpulse.ui.probe

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** Opens the system share sheet (mail, messengers, Drive, ...) for [file]. */
fun shareLogFile(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "BimmerPulse OBD log")
        putExtra(Intent.EXTRA_TEXT, "BimmerPulse OBD session log: ${file.name}")
        // ClipData makes the read grant reach the app picked in the chooser on all API levels.
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    try {
        context.startActivity(Intent.createChooser(send, "Share log via"))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app available to share the log", Toast.LENGTH_SHORT).show()
    }
}
