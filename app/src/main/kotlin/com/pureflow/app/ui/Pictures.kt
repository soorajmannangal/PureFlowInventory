package com.pureflow.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.pureflow.app.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sizes that stay readable while keeping every phone's sync small. */
enum class PictureSize(val side: Int, val bytes: Int, val square: Boolean) { PHOTO(360, 40_000, true), ID_CARD(1100, 120_000, false), JOB(1000, 90_000, false), LOGO(400, 40_000, false) }

/** Reads a picture the right way up, shrinks it and returns it as a base64 JPEG. */
private fun Context.readPicture(uri: Uri, size: PictureSize): String {
    fun open() = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the picture")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size.side) sample *= 2
    val raw = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: throw IOException("Not a picture")
    val turn = when (open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
    val edge = minOf(raw.width, raw.height)
    val scale = minOf(1f, size.side / (if (size.square) edge else maxOf(raw.width, raw.height)).toFloat())
    val change = Matrix().apply { postScale(scale, scale); postRotate(turn) }
    val picture = if (size.square) Bitmap.createBitmap(raw, (raw.width - edge) / 2, (raw.height - edge) / 2, edge, edge, change, true)
    else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, change, true)
    var quality = 85
    while (true) {
        val out = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (out.size() <= size.bytes || quality <= 25) return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        quality -= 10
    }
}

@Composable
fun rememberPicture(base64: String?): ImageBitmap? = remember(base64) {
    if (base64 == null) return@remember null
    try {
        Base64.decode(base64, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
    } catch (e: IllegalArgumentException) {
        null
    }
}

/** Lets the user take or choose a picture. Call the result to start; [onPicture] receives a base64 JPEG. */
@Composable
fun rememberPicturePicker(title: String, size: PictureSize, onPicture: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    // Saved, because Android may close the app while the camera is open.
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    val receive by rememberUpdatedState(onPicture)
    fun use(uri: Uri, done: () -> Unit = {}) {
        scope.launch {
            try {
                receive(withContext(Dispatchers.IO) { context.readPicture(uri, size) })
            } catch (e: IOException) {
                Toast.makeText(context, "That picture could not be read", Toast.LENGTH_SHORT).show()
            } finally {
                done()
            }
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) use(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = cameraFile?.let(::File)
        if (file != null) if (taken) use(Uri.fromFile(file)) { file.delete() } else file.delete()
    }
    if (asking) FormDialog(title, "Close", true, { asking = false }, { asking = false }, dismiss = null) {
        Item("Take a photo", "", leading = { IconTile(R.drawable.ic_photo_camera) }) {
            asking = false
            val file = File(File(context.cacheDir, "camera").apply { mkdirs() }, "picture.jpg")
            cameraFile = file.path
            try {
                camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(context, "This phone has no camera app", Toast.LENGTH_SHORT).show()
            }
        }
        Item("Choose from gallery", "", leading = { IconTile(R.drawable.ic_photo_library) }) {
            asking = false
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
    return { asking = true }
}

/** Keeps a page with a key or an ID card out of screenshots and the recent-apps list. */
@Composable
fun NoScreenshots() {
    val activity: Activity? = LocalActivity.current
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
