package com.pureflow.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.pureflow.core.Backups
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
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

    /** The automatic copies on this phone, one a day, newest first. */
    fun kept(context: Context): List<File> = folder(context).listFiles()?.filter { it.extension == "zip" }?.sortedByDescending { it.name }.orEmpty()

    private fun folder(context: Context) = File(context.filesDir, "backups")

    /** Keeps [files] on this phone. [name] tells copies of one day apart. */
    fun keep(context: Context, files: Map<String, String>, name: String = "${LocalDate.now()}") {
        val folder = folder(context).apply { mkdirs() }
        val temp = File(folder, "new.tmp")
        zip(temp, files)
        temp.renameTo(File(folder, "$name.zip"))
        kept(context).drop(KEPT).forEach { it.delete() }
    }

    /** Throws [IOException] if this is not a backup of PureFlow. */
    fun read(input: InputStream): Map<String, String> {
        val files = buildMap {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.endsWith(".json")) put(entry.name, zip.readBytes().decodeToString())
                }
            }
        }
        if (!Backups.looksRight(files)) throw IOException("Not a PureFlow backup")
        return files
    }

    private const val KEPT = 10

    fun write(folder: File, files: Map<String, String>): File {
        // Only the newest backup is kept on the phone, because it holds customers' details.
        folder.mkdirs()
        folder.listFiles()?.filter { it.extension == "zip" }?.forEach { it.delete() }
        val target = File(folder, "PureFlow-backup-${LocalDate.now()}.zip")
        zip(target, files)
        return target
    }

    private fun zip(target: File, files: Map<String, String>) {
        ZipOutputStream(target.outputStream()).use { zip ->
            for ((path, text) in files) { zip.putNextEntry(ZipEntry(path)); zip.write(text.encodeToByteArray()); zip.closeEntry() }
        }
    }
}
