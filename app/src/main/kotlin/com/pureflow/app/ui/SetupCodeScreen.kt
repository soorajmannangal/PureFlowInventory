package com.pureflow.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.pureflow.app.FROM_PLAY
import com.pureflow.app.PlayStore
import com.pureflow.app.R
import com.pureflow.core.*

private fun qr(text: String): ImageBitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

const val NEW_KEY_PAGE = "https://github.com/settings/personal-access-tokens/new?name=PureFlow&expires_in=366&contents=write"

private enum class Way(val label: String) { SEND("Send to them"), SCAN("They are here") }

/** The message for one person. Whoever has a password already has the app, and keeps that password. */
fun setupMessage(u: User, code: String, appLink: String = PlayStore.appLink()): String =
    if (u.password != null) """
        |Hello ${u.name}, PureFlow has a new setup code for your phone.
        |
        |1. Copy this whole message.
        |2. In PureFlow, open More and tap "Sign out".
        |3. Tap "Forgot password or new setup code", then "Paste setup code".
        |4. Sign in with your usual password.
        |
        |This code is only for you. Please do not forward it.
        |
        |$code
    """.trimMargin()
    else """
        |Hello ${u.name}, here is your PureFlow setup.
        |
        |1. Install the app: $appLink
        |2. Copy this whole message.
        |3. Open PureFlow and tap "Paste setup code".
        |4. Choose your own password.
        |
        |This code is only for you. Please do not forward it.
        |
        |$code
    """.trimMargin()

private fun Context.sendSetup(u: User, code: String) =
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, setupMessage(u, code)), "Send setup to ${u.name}"))

/** Connects one person's phone: by a message they paste, or a code they scan. Both hold a GitHub key. */
@Composable
fun SetupCodeScreen(s: Session, username: String, back: () -> Unit) {
    val u = s.db.users[username]?.takeIf { s.user.canSee(it) }
    var way by remember { mutableStateOf(Way.SEND) }
    var ownKey by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    val context = LocalContext.current
    NoScreenshots()
    Page("Set up phone", back, u?.name) { padding ->
        PageColumn(padding) {
            if (!s.can(Action.MANAGE_USERS) || u == null || !u.active) return@PageColumn Hint("Only an owner can set up a phone, and only for an active user.")
            Panel {
                Item(u.name, "Username ${u.username}", leading = { Avatar(u.name, 52.dp, s.db.profile(username).photo) }, chips = { RoleChip(u) })
            }
            Choices(Way.entries, way, { it.label }) { way = it }
            val code = remember(ownKey, key, u) { if (ownKey && key.isBlank()) null else s.setupCode(u, key.trim().takeIf { ownKey }) }
            if (way == Way.SEND) Panel("Send the setup message") {
                val known = u.password != null
                if (FROM_PLAY && !known) Hint("The app link opens only for invited Gmail addresses. Give theirs to PureFlow support first.")
                Step(1, "Tap the button and choose WhatsApp or SMS", if (known) "The message has the steps and their code." else "The message has the app link and their code.")
                Step(2, if (known) "They copy the message and follow its steps" else "They install PureFlow and copy the message", "")
                if (known) Step(3, "They sign in with their usual password", "For a new phone, share the app with them first.", "Share app", s.shareApp)
                else Step(3, "They tap Paste setup code and choose a password", "Only they know the password. You can reset it later.")
                Button({ code?.let { context.sendSetup(u, it) } }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = code != null) {
                    Ic(R.drawable.ic_send, 18.dp); Spacer(Modifier.width(8.dp)); Text("Send to ${u.name}")
                }
            } else Panel("Scan with ${u.name}'s phone") {
                if (code != null) Image(remember(code) { qr(code) }, "Setup code for ${u.name}", Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)), filterQuality = FilterQuality.None)
                Step(1, "Install PureFlow on their phone", "", "Share app", s.shareApp)
                Step(2, "Tap Scan setup code", if (u.password != null) "If they are signed in, tap Sign out under More first, then Forgot password or new setup code." else "Point their camera at the code above.")
                if (u.password != null) Step(3, "They sign in with their usual password", "")
                else Step(3, "They choose a password", "Only they know it. You can reset it later.")
            }
            Panel {
                Item("Send it only to ${u.name}", "Whoever has this code can open the shop's data.", leading = { IconTile(R.drawable.ic_shield, Tone.WARN) })
                // Owners need not know where the data is; their codes pass on this phone's own connection.
                if (s.user.admin) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Use a separate GitHub key")
                        Hint(if (ownKey) "Make it in the GitHub account that holds the data." else "Otherwise this phone's key is shared, and a lost phone means replacing it on all of them.")
                    }
                    Switch(ownKey, { ownKey = it })
                }
                if (ownKey) {
                    FilledTonalButton({ context.openInBrowser(NEW_KEY_PAGE) }, Modifier.fillMaxWidth()) { Text("Make a key on GitHub") }
                    PasswordField("GitHub key", key) { key = it }
                }
            }
        }
    }
}

@Composable
private fun Step(n: Int, title: String, detail: String, action: String? = null, onAction: () -> Unit = {}) = Item(title, detail, leading = {
    Box(Modifier.size(32.dp).background(Tone.WATER.soft(), CircleShape), Alignment.Center) { Text("$n", color = Tone.WATER.strong(), fontWeight = FontWeight.SemiBold) }
}, end = { if (action != null) TextButton(onAction) { Text(action) } })
