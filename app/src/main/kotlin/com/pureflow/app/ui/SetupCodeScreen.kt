package com.pureflow.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.pureflow.app.R
import com.pureflow.core.Action
import com.pureflow.core.SetupCode

private fun qr(text: String): ImageBitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private const val NEW_KEY_PAGE = "https://github.com/settings/personal-access-tokens/new?name=PureFlow&expires_in=366&contents=write"

private enum class KeyChoice(val label: String) { SHARED("Use this phone's key"), OWN("Give them their own key") }

/** Shows the code that connects one person's phone. The code holds a GitHub key, so it is only ever on the screen. */
@Composable
fun SetupCodeScreen(s: Session, username: String, back: () -> Unit) {
    val u = s.db.users[username]
    var choice by remember { mutableStateOf(KeyChoice.SHARED) }
    var key by remember { mutableStateOf("") }
    val context = LocalContext.current
    Page("Set up phone", back, u?.name) { padding ->
        PageColumn(padding) {
            if (!s.can(Action.MANAGE_USERS) || u == null || !u.active) return@PageColumn Hint("Only an owner can set up a phone, and only for an active user.")
            Choices(KeyChoice.entries, choice, { it.label }) { choice = it }
            if (choice == KeyChoice.OWN) Panel("Their own GitHub key") {
                Hint("A lost phone can then be cut off without affecting anyone else. Only the owner of the GitHub account can make one: choose the pureflow-data repository, then paste the key here.")
                FilledTonalButton({ context.openLink(NEW_KEY_PAGE) }, Modifier.fillMaxWidth()) { Text("Make a key on GitHub") }
                PasswordField("GitHub key", key) { key = it }
            }
            val code = remember(choice, key, username) {
                if (choice == KeyChoice.SHARED) s.codeWithMyKey(username)
                else key.trim().ifEmpty { null }?.let { SetupCode(s.repo, username = username, token = it).encode() }
            }
            if (code != null) Panel("Scan with ${u.name}'s phone") {
                Image(remember(code) { qr(code) }, "Setup code for ${u.name}", Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)), filterQuality = FilterQuality.None)
                Item("1. Install PureFlow on their phone", "Use Share the app if they do not have it.", leading = { IconTile(R.drawable.ic_phone_android, size = 36.dp) }, end = { TextButton(s.shareApp) { Text("Share") } })
                Item("2. Tap Scan setup code", "Point their camera at the code above.", leading = { IconTile(R.drawable.ic_qr_code_scanner, size = 36.dp) })
                Item("3. They choose a password", "Only they know it. You can reset it later.", leading = { IconTile(R.drawable.ic_key, size = 36.dp) })
            }
            Panel {
                Item("Keep this code private", "It gives access to the shop's data. Do not send a photo of it to anyone.", leading = { IconTile(R.drawable.ic_shield, Tone.WARN) })
                if (choice == KeyChoice.SHARED) Hint("Phones that share a key are cut off together. If one is lost, that key has to be replaced on all of them.")
            }
        }
    }
}
