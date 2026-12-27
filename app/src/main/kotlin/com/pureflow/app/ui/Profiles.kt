package com.pureflow.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pureflow.app.R
import com.pureflow.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ProfileChip(p: Profile) =
    if (p.complete) Chip("Profile complete", Tone.GOOD, R.drawable.ic_check_circle) else Chip("Profile ${p.done} of ${p.steps.size}", Tone.WARN, R.drawable.ic_badge)

@Composable
private fun NotYours(back: () -> Unit) = Page("Profile", back) { padding -> PageColumn(padding) { Hint("Only this person and the owners can see this profile.") } }

@Composable
fun ProfileScreen(s: Session, username: String, go: (String) -> Unit, back: () -> Unit) {
    val u = s.db.users[username]
    if (u == null || !s.user.canSeeProfile(u)) return NotYours(back)
    val p = s.db.profile(username)
    val self = username == s.user.username
    var removing by remember { mutableStateOf(false) }
    val pickPhoto = rememberPicturePicker("Profile photo", PictureSize.PHOTO) { s.save(SavePhoto(newId(), s.user.username, nowIso(), username, it)) {} }
    Page(if (self) "Your profile" else "Profile", back, actions = {
        IconButton({ go("profile/$username/edit") }) { Ic(R.drawable.ic_edit, label = "Edit profile") }
    }) { padding ->
        PageColumn(padding) {
            ProfileHeader(u, p, pickPhoto)
            if (!p.complete) Panel {
                Text("${p.done} of ${p.steps.size} complete", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Meter(p.done / p.steps.size.toFloat(), Tone.VIOLET)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((step, done) in p.steps) if (done) Chip(step, Tone.GOOD, R.drawable.ic_check_circle) else Chip(step, Tone.QUIET, R.drawable.ic_add)
                }
            }
            Panel("Contact") {
                if (p.phone.isBlank() && p.address.isBlank() && p.emergencyPhone.isBlank()) {
                    Hint("No phone number or address yet.")
                } else {
                    if (p.phone.isNotBlank()) Item(p.phone, "Phone number", leading = { IconTile(R.drawable.ic_phone_android, size = 40.dp) }, end = { if (!self) CallButton(p.phone) })
                    if (p.address.isNotBlank()) Item(p.address, "Address", leading = { IconTile(R.drawable.ic_place, size = 40.dp) })
                    if (p.emergencyPhone.isNotBlank()) Item(
                        listOf(p.emergencyName, p.emergencyPhone).filter(String::isNotBlank).joinToString(", "), "Emergency contact",
                        leading = { IconTile(R.drawable.ic_contact_emergency, Tone.BAD, 40.dp) }, end = { if (!self) CallButton(p.emergencyPhone) },
                    )
                }
                FilledTonalButton({ go("profile/$username/edit") }, Modifier.fillMaxWidth()) { Text(if (p.phone.isBlank()) "Add contact details" else "Edit contact details") }
            }
            Panel("ID card") {
                if (p.idType == null) {
                    EmptySlot("Add an Aadhaar card", "or another ID card", R.drawable.ic_badge) { go("profile/$username/id") }
                } else {
                    LockedCard(u, p)
                    val outdated = s.db.idCard(username)?.keyId != s.db.idKey?.id
                    if (outdated) Hint("This card was locked with an old key. Please add it again.")
                    else if (s.can(Action.MANAGE_USERS)) Button({ go("profile/$username/id/open") }, Modifier.fillMaxWidth()) { Text("Open ID card") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ go("profile/$username/id") }, Modifier.weight(1f)) { Text("Replace") }
                        TextButton({ removing = true }, Modifier.weight(1f), colors = ButtonDefaults.textButtonColors(contentColor = Tone.BAD.strong())) { Text("Remove") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ic(R.drawable.ic_lock, 18.dp, MaterialTheme.colorScheme.onSurfaceVariant)
                    Hint("ID cards are locked before they are saved. Only the owners and PureFlow support can open them.")
                }
            }
        }
    }
    if (removing) ConfirmDialog("Remove this ID card?", "Nobody will see it in PureFlow any more. Its locked copy stays in GitHub's history.", "Remove card", { removing = false }) {
        removing = false
        s.save(SaveIdCard(newId(), s.user.username, nowIso(), IdCard(username), null, "")) {}
    }
}

@Composable
private fun ProfileHeader(u: User, p: Profile, onPhoto: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(HeaderBrush).padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Box(Modifier.clickable(onClickLabel = "Change photo", onClick = onPhoto)) {
        Box(Modifier.padding(4.dp).background(OnHeader, CircleShape).padding(3.dp)) { Avatar(u.name, 116.dp, p.photo) }
        Box(Modifier.align(Alignment.BottomEnd).size(40.dp).clip(CircleShape).background(OnHeader), Alignment.Center) {
            Ic(R.drawable.ic_photo_camera, 22.dp, Color(0xFF00658A), if (p.photo == null) "Add photo" else "Change photo")
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(u.name, color = OnHeader, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text("Username ${u.username}", color = OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
    RoleChip(u)
}

private val cardBrush = Brush.linearGradient(listOf(Color(0xFF4C3FA0), Color(0xFF7A4F9E), Color(0xFFB0607F)))

/** What everyone allowed here may see of a saved card: its kind and the last four characters. */
@Composable
private fun LockedCard(u: User, p: Profile) = Column(
    Modifier.fillMaxWidth().aspectRatio(1.7f).clip(RoundedCornerShape(18.dp)).background(cardBrush).padding(18.dp),
) {
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.idType!!.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Ic(R.drawable.ic_lock, 20.dp)
        }
        Spacer(Modifier.weight(1f))
        Text("•••• •••• ${p.idLast}", fontFamily = FontFamily.Monospace, fontSize = 22.sp, letterSpacing = 1.sp)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(u.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                p.idAddedAt?.let { Text("Added ${time(it)}", style = MaterialTheme.typography.bodySmall) }
            }
            Avatar(u.name, 44.dp, p.photo)
        }
    }
}

@Composable
private fun EmptySlot(title: String, detail: String, icon: Int, onClick: () -> Unit) {
    val line = MaterialTheme.colorScheme.outline
    Column(
        Modifier.fillMaxWidth().aspectRatio(1.7f).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).drawBehind {
            drawRoundRect(line, cornerRadius = CornerRadius(18.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))))
        }.padding(12.dp),
        Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        IconTile(icon, Tone.VIOLET, 48.dp)
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Hint(detail)
    }
}

@Composable
fun ProfileFormScreen(s: Session, username: String, back: () -> Unit) {
    val u = s.db.users[username]
    if (u == null || !s.user.canSeeProfile(u)) return NotYours(back)
    val opId = remember { newId() }
    val before = remember { s.db.profile(username) }
    var phone by remember { mutableStateOf(before.phone.ifBlank { s.db.technicians[u.technicianId]?.phone ?: "" }) }
    var address by remember { mutableStateOf(before.address) }
    var emergencyName by remember { mutableStateOf(before.emergencyName) }
    var emergencyPhone by remember { mutableStateOf(before.emergencyPhone) }
    Page("Contact details", back, u.name, bottom = {
        SaveButton("Save details", s, if (phoneKey(phone).length < 6) "Enter the phone number" else null) {
            s.save(SaveProfile(opId, s.user.username, nowIso(), Profile(username, phone, address, emergencyName, emergencyPhone)), back)
        }
    }) { padding ->
        PageColumn(padding) {
            Panel("Contact") {
                Field("Phone number", phone, { phone = it }, KeyboardType.Phone)
                Field("Home address (optional)", address, { address = it }, lines = 3)
            }
            Panel("Emergency contact (optional)") {
                Field("Contact name", emergencyName, { emergencyName = it })
                Field("Contact phone", emergencyPhone, { emergencyPhone = it }, KeyboardType.Phone)
            }
        }
    }
}

private fun numberProblem(type: IdType, number: String): String? = when {
    type == IdType.AADHAAR && !Regex("\\d{12}|\\d{4}").matches(number) -> "Enter all 12 digits, or only the last 4"
    number.length < 4 -> "Enter the card number"
    else -> null
}

@Composable
fun IdCardFormScreen(s: Session, username: String, back: () -> Unit) {
    val u = s.db.users[username]
    if (u == null || !s.user.canSeeProfile(u)) return NotYours(back)
    NoScreenshots()
    val opId = remember { newId() }
    val key = s.db.idKey
    var type by remember { mutableStateOf(s.db.profile(username).idType ?: IdType.AADHAAR) }
    var typed by remember { mutableStateOf("") }
    var front by remember { mutableStateOf<String?>(null) }
    var backSide by remember { mutableStateOf<String?>(null) }
    val number = typed.filter { it.isLetterOrDigit() }.uppercase()
    val pickFront = rememberPicturePicker("Front of the card", PictureSize.ID_CARD) { front = it }
    val pickBack = rememberPicturePicker("Back of the card", PictureSize.ID_CARD) { backSide = it }
    val problem = numberProblem(type, number)
    Page("ID card", back, u.name, bottom = if (key == null) null else ({
        SaveButton("Lock and save", s, problem ?: if (front == null) "Add a photo of the front" else null) {
            val sealed = IdVault.seal(key, username, IdCardContent(number, front!!, backSide))
            s.save(SaveIdCard(opId, s.user.username, nowIso(), IdCard(username, key.id, sealed), type, number.takeLast(4)), back)
        }
    })) { padding ->
        PageColumn(padding) {
            if (key == null) return@PageColumn Empty(R.drawable.ic_lock, "Not ready yet", "An owner has to open the newest PureFlow once, while online. Then ID cards can be added.")
            Choices(IdType.entries, type, { it.label }) { type = it }
            Panel("Card number") {
                Field(
                    if (type == IdType.AADHAAR) "Aadhaar number" else "Number on the card", typed, { typed = it },
                    if (type == IdType.AADHAAR) KeyboardType.Number else KeyboardType.Ascii, error = problem.takeIf { typed.isNotEmpty() },
                )
            }
            Panel("Photos of the card") {
                Slot("Front", front, pickFront)
                Slot("Back (optional)", backSide, pickBack)
            }
            Panel {
                Item("Only owners and PureFlow support can open this", "It is locked on this phone before it is saved. Others see only the last 4 characters.", leading = { IconTile(R.drawable.ic_lock, Tone.GOOD) })
            }
        }
    }
}

@Composable
private fun Slot(title: String, picture: String?, onPick: () -> Unit) {
    val image = rememberPicture(picture) ?: return EmptySlot(title, "Take a photo or choose one", R.drawable.ic_photo_camera, onPick)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Image(image, title, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.FillWidth)
        TextButton(onPick) { Text("Change ${title.substringBefore(' ').lowercase()} photo") }
    }
}

/** The card itself, opened with the secret on this owner's phone. */
@Composable
fun IdCardScreen(s: Session, username: String, back: () -> Unit) {
    val u = s.db.users[username]
    if (u == null || !s.can(Action.MANAGE_USERS) || !s.user.canSeeProfile(u)) return NotYours(back)
    NoScreenshots()
    var restarting by remember { mutableStateOf(false) }
    val card = remember(s.db, username) { s.db.idCard(username) }
    val profile = s.db.profile(username)
    val name = u.name
    val secret = s.idSecret.takeIf { IdVault.fits(it, s.db.idKey) }
    // Null while opening; a failed result means the card cannot be opened.
    val opened by produceState<Result<IdCardContent>?>(null, card, secret) {
        value = if (card == null || secret == null) null else withContext(Dispatchers.Default) {
            IdVault.open(secret, username, card.sealed)?.let { Result.success(it) } ?: Result.failure(IllegalStateException())
        }
    }
    Page(profile.idType?.label ?: "ID card", back, name) { padding ->
        PageColumn(padding) {
            if (card == null) return@PageColumn Hint("There is no ID card to show.")
            if (secret == null) {
                Empty(R.drawable.ic_lock, "This phone cannot open ID cards yet", "Ask another owner to open Users, choose your name and tap Set up their phone. Then scan the code on their screen; a code sent as a message cannot open ID cards.", "Scan setup code", s.scanCode)
                TextButton({ restarting = true }, Modifier.align(Alignment.CenterHorizontally)) { Text("No other owner can open them") }
                return@PageColumn
            }
            val content = opened?.getOrNull()
            if (opened == null) return@PageColumn CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            if (content == null) return@PageColumn Empty(R.drawable.ic_warning, "This card cannot be opened", "Please ask $name to add it again.")
            Panel {
                Item(
                    if (profile.idType == IdType.AADHAAR) content.number.chunked(4).joinToString(" ") else content.number, "Card number",
                    leading = { IconTile(R.drawable.ic_lock_open, Tone.VIOLET) },
                )
            }
            for ((side, picture) in listOf("Front" to content.front, "Back" to content.back)) rememberPicture(picture)?.let {
                Panel(side) { Image(it, "$side of the card", Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.FillWidth) }
            }
            Hint("Screenshots are blocked on this page.")
        }
    }
    if (restarting) ConfirmDialog(
        "Start again with a new lock?", "Do this only if no owner's phone can open ID cards any more. Every card saved so far stays locked for good, and everyone has to add theirs again.",
        "Start again", { restarting = false },
    ) { restarting = false; s.replaceIdKey() }
}
