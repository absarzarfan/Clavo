package com.google.mediapipe.examples.objectdetection.utils

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Bagikan berkas Log lapangan lewat ACTION_SEND dan FileProvider (tanpa izin penyimpanan). */
object FieldLogShare {
    fun share(ctx: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Bagikan log lapangan").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(chooser)
    }
}
