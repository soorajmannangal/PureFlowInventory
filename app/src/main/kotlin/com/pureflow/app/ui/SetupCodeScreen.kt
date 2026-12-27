package com.pureflow.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.pureflow.core.SetupCode
import com.pureflow.core.User

private fun qr(text: String): ImageBitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Turns a new GitHub key into a code for one person. The key is shown to that phone only and never stored here. */
@Composable
fun SetupCodeScreen(s: Session, back: () -> Unit) {
    var user by remember { mutableStateOf<User?>(null) }
    var key by remember { mutableStateOf("") }
    Page("Set up a staff phone", back) { padding ->
        PageColumn(padding) {
            Hint("Make a separate GitHub key for each person, so one lost phone can be cut off without affecting the others.")
            Picker("Person", s.db.users.values.filter { it.active }.sortedBy { it.name }, user, { "${it.name} (${it.role.label})" }) { user = it }
            PasswordField("Their GitHub key", key) { key = it }
            val u = user
            if (u != null && key.isNotBlank()) {
                val code = remember(u, key) { qr(SetupCode(s.repo, username = u.username, token = key.trim()).encode()) }
                Image(code, "Setup code for ${u.name}", Modifier.fillMaxWidth().aspectRatio(1f), filterQuality = FilterQuality.None)
                Hint("Ask ${u.name} to open PureFlow and tap Scan setup code. Do not send a photo of this code to anyone.")
            }
        }
    }
}
