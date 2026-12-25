package com.bimmerpulse.ui.probe

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** Directory (under cacheDir, exposed by FileProvider) where the zip archive for sharing is written. */
fun shareArchiveDir(context: Context): File = File(context.cacheDir, "shared")

/** Opens the system share sheet (mail, messengers, Drive, ...) for [file]. */
fun shareFile(context: Context, file: File, mimeType: String, title: String = "BimmerPulse OBD log") {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    val send = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, "$title: ${file.name}")
        // ClipData makes the read grant reach the app picked in the chooser on all API levels.
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    try {
        context.startActivity(Intent.createChooser(send, "Share via"))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app available to share the file", Toast.LENGTH_SHORT).show()
    }
}

fun shareLogFile(context: Context, file: File) = shareFile(context, file, "text/plain")

fun shareZip(context: Context, file: File) = shareFile(context, file, "application/zip")
