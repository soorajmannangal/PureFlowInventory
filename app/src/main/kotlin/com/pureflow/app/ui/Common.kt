package com.pureflow.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.UpdateState
import com.pureflow.core.*
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What a signed-in screen can see and do. */
class Session(
    val sync: SyncState,
    val user: User,
    val busy: Boolean,
    val repo: String,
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
) {
    val db get() = sync.db
    fun can(action: Action) = user.can(action)
}

private val Light = lightColorScheme(
    primary = Color(0xFF00658F), primaryContainer = Color(0xFFC7E7FF), onPrimaryContainer = Color(0xFF001E2E),
    secondaryContainer = Color(0xFFD2E5F5), onSecondaryContainer = Color(0xFF0B1D29),
    background = Color(0xFFF8FAFD), surface = Color(0xFFF8FAFD), surfaceContainer = Color(0xFFEBF1F6),
    surfaceContainerHigh = Color(0xFFE6ECF1), surfaceVariant = Color(0xFFDDE3EA),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF85CFFF), onPrimary = Color(0xFF00344C), primaryContainer = Color(0xFF004C6D), onPrimaryContainer = Color(0xFFC7E7FF),
)

@Composable
fun PureFlowTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, content = content)

private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val timeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
fun day(isoDate: String): String = LocalDate.parse(isoDate).format(dayFormat)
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

fun Context.dial(phone: String) {
    val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))
    if (intent.resolveActivity(packageManager) != null) startActivity(intent)
}

@Composable
fun CallButton(phone: String) {
    val context = LocalContext.current
    IconButton(onClick = { context.dial(phone) }) {
        Icon(Icons.Default.Call, "Call $phone", tint = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
    fab: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = { if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = actions,
        )
    },
    floatingActionButton = fab,
    contentWindowInsets = WindowInsets(0),
    content = content,
)

/** A scrolling column for forms and details; it stays above the keyboard. */
@Composable
fun PageColumn(padding: PaddingValues, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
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

/** One record in a list. */
@Composable
fun RecordRow(title: String, detail: String, end: String = "", note: String? = null, warn: Boolean = false, phone: String? = null, onClick: (() -> Unit)? = null) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                if (detail.isNotEmpty()) Text(detail)
                if (note != null) Text(note, color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (end.isNotEmpty()) Text(end, style = MaterialTheme.typography.titleMedium)
                if (phone != null) CallButton(phone)
            }
        },
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
    HorizontalDivider()
}

@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text,
    lines: Int = 1, error: String? = null, enabled: Boolean = true,
) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = lines == 1, minLines = lines, enabled = enabled,
    isError = error != null, supportingText = error?.let { { Text(it) } },
    keyboardOptions = KeyboardOptions(
        keyboardType = keyboard,
        capitalization = if (keyboard == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
    ),
)

/** A dropdown of records. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Picker(label: String, options: List<T>, selected: T?, text: (T) -> String, enabled: Boolean = true, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it && enabled }) {
        OutlinedTextField(
            selected?.let(text) ?: "", {}, Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
            readOnly = true, enabled = enabled, singleLine = true, label = { Text(label) },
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
    OutlinedButton({ open = true }, modifier) {
        Icon(Icons.Default.DateRange, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("$label ${date.format(dayFormat)}", maxLines = 1)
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
        DateField("", from, Modifier.weight(1f)) { onChange(it, maxOf(it, to)) }
        DateField("to", to, Modifier.weight(1f)) { onChange(minOf(from, it), it) }
    }

@Composable
fun SaveButton(text: String, s: Session, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled && !s.busy) {
        if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(text)
    }

@Composable
fun AddButton(text: String, onClick: () -> Unit) = ExtendedFloatingActionButton(onClick) {
    Icon(Icons.Default.Add, null)
    Spacer(Modifier.width(12.dp))
    Text(text)
}

/** True in screen tests: Robolectric never settles while a text field is open in a second window. */
val LocalInlineDialogs = staticCompositionLocalOf { false }

/** A small pop-up form. */
@Composable
fun FormDialog(
    title: String, confirm: String, enabled: Boolean, onClose: () -> Unit, onConfirm: () -> Unit,
    dismiss: String = "Cancel", content: @Composable ColumnScope.() -> Unit,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
    val yes: @Composable () -> Unit = { TextButton(onConfirm, enabled = enabled) { Text(confirm) } }
    val no: @Composable () -> Unit = { TextButton(onClose) { Text(dismiss) } }
    if (!LocalInlineDialogs.current) return AlertDialog(onClose, title = { Text(title) }, text = body, confirmButton = yes, dismissButton = no)
    Surface(Modifier.fillMaxSize()) {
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
    fun complete(db: Db) = found(db) != null || (phoneKey(phone).length >= 6 && name.isNotBlank())
    fun new() = NewCustomer(name, phone, address, email)
}

@Composable
fun CustomerFields(form: CustomerForm, db: Db) {
    Heading("Customer")
    Field("Mobile number", form.phone, { form.phone = it }, KeyboardType.Phone)
    val found = form.found(db)
    if (found != null) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(found.name, fontWeight = FontWeight.SemiBold)
                if (found.address.isNotBlank()) Hint(found.address)
            }
        }
    } else if (phoneKey(form.phone).length >= 10) {
        Hint("New customer. Add their details.")
        Field("Name", form.name, { form.name = it })
        Field("Address", form.address, { form.address = it }, lines = 2)
        Field("Email (optional)", form.email, { form.email = it }, KeyboardType.Email)
    }
}
