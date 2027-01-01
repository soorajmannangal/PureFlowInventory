package com.pureflow.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.pureflow.app.Health
import com.pureflow.app.R
import com.pureflow.app.UpdateState
import com.pureflow.core.*
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What a signed-in screen can see and do. */
class Session(
    val sync: SyncState,
    val user: User,
    val busy: Boolean,
    val save: (Op, () -> Unit) -> Unit,
    val dismiss: (String) -> Unit,
    val refresh: () -> Unit,
    val signOut: () -> Unit,
    val changePassword: (current: String, next: String, onDone: () -> Unit) -> Unit,
    val version: String,
    val update: UpdateState?,
    val installUpdate: () -> Unit,
    val checkForUpdate: () -> Unit,
    val shareApp: () -> Unit,
    /** A setup code for someone else, with the given GitHub key or else this phone's own. */
    val setupCode: (user: User, key: String?) -> String?,
    val health: Health?,
    val loadHealth: () -> Unit,
    /** Saves without a "Saved" notice or blocking the page, for messages. */
    val quietly: (Op) -> Unit,
    val allowNotifications: () -> Unit,
    /** True while an owner looks at someone else's home page. */
    val viewing: Boolean = false,
    val storage: StorageDesk = StorageDesk(),
    val phone: PhoneDesk = PhoneDesk(),
    /** How the last check for updates, or the last update, went. */
    val updateNote: String? = null,
    /** The engineering admin, while they work as [user]. */
    val helper: User? = null,
) {
    val db get() = sync.db
    fun can(action: Action) = user.can(action)

    /**
     * Everything [other] can do, on the engineering admin's phone. Saves count as [other]'s, and the history notes
     * who did them. Private messages and the password stay out.
     */
    fun workingAs(other: User) = Session(
        sync, other, busy, { op, done -> save(op.helpedBy(user.username), done) }, dismiss, refresh, {}, { _, _, _ -> }, version, update, installUpdate, checkForUpdate, shareApp,
        setupCode, health, loadHealth, { quietly(it.helpedBy(user.username)) }, allowNotifications, storage = storage,
        phone = PhoneDesk(phone.lang, phone.setLang, phone.locked, phone.setLock, phone.photo) { op, picture -> op.helpedBy(user.username); phone.addPhoto(op, picture) },
        updateNote = updateNote, helper = user,
    )

    /** The same data through another person's eyes, with nothing that could be saved or installed. */
    fun viewedAs(other: User) = Session(
        sync.copy(rejected = emptyList(), pending = emptyList()), other, busy, { _, _ -> }, {}, refresh, {}, { _, _, _ -> }, version, null, {}, {}, {},
        { _, _ -> null }, health, loadHealth, {}, {}, viewing = true, phone = PhoneDesk(photo = phone.photo),
    )
}

/** What belongs to this phone only: its language, its lock and the photos it takes. */
class PhoneDesk(
    /** Null until someone chose a language here. */
    val lang: Lang? = null,
    val setLang: (Lang) -> Unit = {},
    /** Null when the phone has no fingerprint, face or screen lock to ask for. */
    val locked: Boolean? = null,
    val setLock: (Boolean) -> Unit = {},
    val photo: suspend (String) -> String? = { null },
    val addPhoto: (AddJobPhoto, String) -> Unit = { _, _ -> },
)

private val Light = lightColorScheme(
    primary = Color(0xFF00658A), onPrimary = Color.White, primaryContainer = Color(0xFFCBE9F8), onPrimaryContainer = Color(0xFF00344A),
    secondaryContainer = Color(0xFFDCF0FA), onSecondaryContainer = Color(0xFF00415C),
    background = Color(0xFFF1F5F8), surface = Color(0xFFF1F5F8), onSurface = Color(0xFF14212A), onSurfaceVariant = Color(0xFF50616D),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8FAFC), surfaceContainer = Color(0xFFE6EDF2),
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFDFE7ED), surfaceVariant = Color(0xFFDFE7ED),
    outline = Color(0xFF7D8E9A), outlineVariant = Color(0xFFD5DEE4),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF7CCBF0), onPrimary = Color(0xFF00344A), primaryContainer = Color(0xFF0B4A66), onPrimaryContainer = Color(0xFFCBE9F8),
    secondaryContainer = Color(0xFF0B3F57), onSecondaryContainer = Color(0xFFCBE9F8),
    background = Color(0xFF0D1519), surface = Color(0xFF0D1519), onSurface = Color(0xFFE1E8ED), onSurfaceVariant = Color(0xFFA9B8C2),
    surfaceContainerLowest = Color(0xFF172127), surfaceContainerLow = Color(0xFF172127), surfaceContainer = Color(0xFF1D282F),
    surfaceContainerHigh = Color(0xFF1D282F), surfaceContainerHighest = Color(0xFF27343C), surfaceVariant = Color(0xFF27343C),
    outline = Color(0xFF7F909B), outlineVariant = Color(0xFF2F3D46),
)

@Composable
fun PureFlowTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, content = content)

private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val timeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
fun day(isoDate: String): String = LocalDate.parse(isoDate).format(dayFormat)
fun daysFromToday(isoDate: String): Long = ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(isoDate))
fun ago(isoDate: String): String = when (val d = -daysFromToday(isoDate)) {
    0L -> "Today"; 1L -> "Yesterday"; in 2L..30L -> "$d days ago"; else -> day(isoDate)
}
fun time(isoInstant: String): String = Instant.parse(isoInstant).atZone(ZoneId.systemDefault()).format(timeFormat)

fun rupees(paise: Long): String {
    val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"))
    if (paise % 100 == 0L) format.maximumFractionDigits = 0
    return format.format(BigDecimal.valueOf(paise, 2))
}

/** Null when the text is not an amount of at most two decimals. */
fun paise(text: String): Long? = try {
    text.trim().toBigDecimalOrNull()?.takeIf { it.signum() >= 0 && it < BigDecimal(100_000_000) }?.movePointRight(2)?.longValueExact()
} catch (e: ArithmeticException) {
    null
}

private fun Context.open(intent: Intent, otherwise: String = "No app on this phone can open that") = try {
    startActivity(intent)
} catch (e: ActivityNotFoundException) {
    Toast.makeText(this, otherwise, Toast.LENGTH_LONG).show()
}

/** Many tablets cannot call, so the number is shown there instead. */
fun Context.dial(phone: String) = open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)), "Calls are not possible here. The number is $phone")
fun Context.openLink(url: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

/** For GitHub's settings pages, which the GitHub app would otherwise catch although it cannot show them. */
fun Context.openInBrowser(url: String) {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    // An address without a host is claimed by browsers only.
    view.selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
    try { startActivity(view) } catch (e: ActivityNotFoundException) { openLink(url) }
}

fun Context.copyLink(url: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", url))
    Toast.makeText(this, "Link copied. Paste it in your browser", Toast.LENGTH_SHORT).show()
}

@Composable
fun CallButton(phone: String) {
    val context = LocalContext.current
    FilledTonalIconButton({ context.dial(phone) }) { Ic(R.drawable.ic_call, 20.dp, label = "Call $phone") }
}

/** Call, message and find a customer. Ten-digit numbers are taken as Indian for WhatsApp. */
@Composable
fun ContactRow(phone: String, address: String = "") {
    val context = LocalContext.current
    val digits = phone.filter { it.isDigit() }
    @Composable
    fun RowScope.button(icon: Int, text: String, onClick: () -> Unit) =
        FilledTonalButton(onClick, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
            Ic(icon, 18.dp); Spacer(Modifier.width(6.dp)); Text(text, maxLines = 1)
        }
    if (digits.isEmpty() && address.isBlank()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (digits.isNotEmpty()) {
            button(R.drawable.ic_call, "Call") { context.dial(phone) }
            button(R.drawable.ic_chat, "WhatsApp") { context.whatsApp(phone) }
        }
        if (address.isNotBlank()) button(R.drawable.ic_place, "Map") { context.openLink("geo:0,0?q=" + Uri.encode(address)) }
    }
}

/** Every page: a title on the water-blue header, then content. [bottom] stays in reach of the thumb. */
@Composable
fun Page(
    title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {},
    fab: @Composable () -> Unit = {}, bottom: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    topBar = {
        // On a tablet the menu carries the colour, and pages have a plain header with their add button in it.
        val desk = LocalDesk.current != null
        val arrow = onBack != null && !LocalNoBack.current
        Row(
            (if (desk) Modifier.fillMaxWidth().heightIn(min = 72.dp) else Modifier.fillMaxWidth().background(HeaderBrush).statusBarsPadding().heightIn(min = 64.dp))
                .padding(start = if (arrow) 4.dp else 20.dp, end = if (desk) 16.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides if (desk) MaterialTheme.colorScheme.onBackground else OnHeader) {
                if (arrow) IconButton(onBack!!) { Ic(R.drawable.ic_arrow_back, label = "Back") }
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (desk) MaterialTheme.colorScheme.onSurfaceVariant else OnHeaderSoft)
                }
                actions()
                if (desk) fab()
            }
        }
    },
    bottomBar = {
        if (bottom != null) Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().imePadding().then(if (LocalDesk.current != null) Modifier.atMost(FORM_WIDTH) else Modifier).padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom)
        }
    },
    floatingActionButton = { if (LocalDesk.current == null) fab() },
    contentWindowInsets = WindowInsets(0),
    content = content,
)

private val FORM_WIDTH = 1120.dp
private val PAGE_WIDTH = 800.dp

/** A scrolling column of panels, for forms and details. [wide] is for forms in two [Sides]. */
@Composable
fun PageColumn(padding: PaddingValues, wide: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState())
        .then(if (LocalDesk.current != null) Modifier.atMost(if (wide) FORM_WIDTH else PAGE_WIDTH).padding(16.dp, 4.dp, 16.dp, 24.dp) else Modifier.padding(16.dp)),
    verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

/** A scrolling list of cards. Leaves room for the add button. */
@Composable
fun PageList(padding: PaddingValues, content: LazyListScope.() -> Unit) = LazyColumn(
    Modifier.padding(padding).then(if (LocalDesk.current != null) Modifier.atMost(PAGE_WIDTH).fillMaxHeight() else Modifier.fillMaxSize()),
    contentPadding = PaddingValues(16.dp, if (LocalDesk.current != null) 4.dp else 16.dp, 16.dp, if (LocalDesk.current != null) 24.dp else 96.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
)

@Composable
fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Fact(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Hint(label, Modifier.width(112.dp))
        Text(value, Modifier.weight(1f))
    }
}

@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text,
    lines: Int = 1, error: String? = null, enabled: Boolean = true,
) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, shape = FieldShape, singleLine = lines == 1, minLines = lines, enabled = enabled,
    isError = error != null, supportingText = error?.let { { Text(it) } },
    keyboardOptions = KeyboardOptions(
        keyboardType = keyboard,
        capitalization = if (keyboard == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
    ),
)

val FieldShape = RoundedCornerShape(14.dp)

/** A dropdown of records. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Picker(label: String, options: List<T>, selected: T?, text: (T) -> String, enabled: Boolean = true, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it && enabled }) {
        OutlinedTextField(
            // A list may offer null as a choice of its own, such as "None".
            if (selected == null && options.any { it == null }) text(options.first { it == null }) else selected?.let(text) ?: "", {}, Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
            shape = FieldShape, readOnly = true, enabled = enabled, singleLine = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
        )
        ExposedDropdownMenu(open, { open = false }) {
            if (options.isEmpty()) DropdownMenuItem({ Text("Nothing to choose yet") }, { open = false }, enabled = false)
            for (o in options) DropdownMenuItem({ Text(text(o)) }, { open = false; onPick(o) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, date: LocalDate, modifier: Modifier = Modifier, onPick: (LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Surface({ open = true }, modifier, shape = FieldShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Ic(R.drawable.ic_calendar_month, 20.dp, MaterialTheme.colorScheme.primary)
            Column {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(date.format(dayFormat), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            }
        }
    }
    if (open) {
        val state = rememberDatePickerState(date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            { open = false },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ open = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

@Composable
fun DateRange(from: LocalDate, to: LocalDate, onChange: (LocalDate, LocalDate) -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DateField("From", from, Modifier.weight(1f)) { onChange(it, maxOf(it, to)) }
        DateField("To", to, Modifier.weight(1f)) { onChange(minOf(from, it), it) }
    }

/** The main action of a page. While something is missing it says what, instead of only being grey. */
@Composable
fun SaveButton(text: String, s: Session, missing: String? = null, onClick: () -> Unit) {
    @Composable
    fun button(modifier: Modifier) = Button(onClick, modifier.heightIn(min = 52.dp), enabled = missing == null && !s.busy, shape = RoundedCornerShape(16.dp)) {
        if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(text, style = MaterialTheme.typography.titleMedium)
    }
    if (LocalDesk.current != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Hint(missing ?: "", Modifier.weight(1f)); button(Modifier.widthIn(min = 260.dp))
    } else { if (missing != null) Hint(missing); button(Modifier.fillMaxWidth()) }
}

@Composable
fun AddButton(text: String, onClick: () -> Unit) {
    val content: @Composable RowScope.() -> Unit = { Ic(R.drawable.ic_add, if (LocalDesk.current != null) 20.dp else 24.dp); Spacer(Modifier.width(8.dp)); Text(text) }
    if (LocalDesk.current != null) Button(onClick, Modifier.height(44.dp), contentPadding = PaddingValues(start = 12.dp, end = 16.dp), content = content)
    else ExtendedFloatingActionButton(onClick, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, content = content)
}

/** Asks before something that is awkward to undo. */
@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onClose: () -> Unit, onConfirm: () -> Unit) =
    FormDialog(title, confirm, true, onClose, onConfirm, dismiss = "Go back") { Text(body) }

/** True in screen tests: Robolectric never settles while a text field is open in a second window. */
val LocalInlineDialogs = staticCompositionLocalOf { false }

/** A small pop-up form. */
@Composable
fun FormDialog(
    title: String, confirm: String, enabled: Boolean, onClose: () -> Unit, onConfirm: () -> Unit,
    dismiss: String? = "Cancel", content: @Composable ColumnScope.() -> Unit,
) {
    val inline = LocalInlineDialogs.current
    val body: @Composable () -> Unit = {
        Column(if (inline) Modifier else Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
    val yes: @Composable () -> Unit = { TextButton(onConfirm, enabled = enabled) { Text(confirm) } }
    val no: @Composable () -> Unit = { if (dismiss != null) TextButton(onClose) { Text(dismiss) } }
    if (!inline) return AlertDialog(onClose, title = { Text(title) }, text = body, confirmButton = yes, dismissButton = no)
    Surface(Modifier.zIndex(1f).fillMaxSize()) {
        Column(Modifier.padding(24.dp)) { Heading(title); body(); Row { no(); yes() } }
    }
}

/** Asks for a reason before something that changes other people's work. */
@Composable
fun ReasonDialog(title: String, body: String, confirm: String, onClose: () -> Unit, onConfirm: (String) -> Unit) {
    var reason by remember { mutableStateOf("") }
    FormDialog(title, confirm, reason.isNotBlank(), onClose, { onConfirm(reason) }, dismiss = "Go back") {
        Text(body)
        Field("Reason", reason, { reason = it })
    }
}

/** Customer by mobile number: a known number fills in, an unknown one opens the fields for a new customer. */
class CustomerForm {
    var phone by mutableStateOf("")
    var name by mutableStateOf("")
    var address by mutableStateOf("")
    var email by mutableStateOf("")
    fun found(db: Db) = db.customerByPhone(phone)
    fun missing(db: Db): String? = when {
        found(db) != null -> null
        phoneKey(phone).length < 6 -> "Enter the customer's mobile number"
        name.isBlank() -> "Enter the customer's name"
        else -> null
    }
    fun new() = NewCustomer(name, phone, address, email)
}

@Composable
fun CustomerPanel(form: CustomerForm, db: Db) = Panel("Customer") {
    Field("Mobile number", form.phone, { form.phone = it }, KeyboardType.Phone)
    val found = form.found(db)
    if (found != null) {
        Item(found.name, found.address, leading = { Avatar(found.name) }, chips = { Chip("Existing customer", Tone.GOOD, R.drawable.ic_check_circle) })
    } else if (phoneKey(form.phone).length >= 10) {
        Chip("New customer", Tone.WATER, R.drawable.ic_person_add)
        Field("Name", form.name, { form.name = it })
        Field("Address", form.address, { form.address = it }, lines = 2)
        Field("Email (optional)", form.email, { form.email = it }, KeyboardType.Email)
    } else {
        Hint("Type the number first. Known customers fill in by themselves.")
    }
}
