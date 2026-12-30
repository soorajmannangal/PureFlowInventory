package com.pureflow.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A zip of the data repository's files, in the same folders, so it can be put back as it is. */
object Backup {
    /** Throws [java.io.IOException] if the phone is full. */
    fun prepare(context: Context, files: Map<String, String>): Intent {
        val target = write(File(context.cacheDir, "share"), files)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", target)
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(target.name, uri)
        return Intent.createChooser(send, "Save the backup")
    }

    fun write(folder: File, files: Map<String, String>): File {
        // Only the newest backup is kept on the phone, because it holds customers' details.
        folder.mkdirs()
        folder.listFiles()?.filter { it.extension == "zip" }?.forEach { it.delete() }
        val target = File(folder, "PureFlow-backup-${LocalDate.now()}.zip")
        ZipOutputStream(target.outputStream()).use { zip ->
            for ((path, text) in files) { zip.putNextEntry(ZipEntry(path)); zip.write(text.encodeToByteArray()); zip.closeEntry() }
        }
        return target
    }
}
