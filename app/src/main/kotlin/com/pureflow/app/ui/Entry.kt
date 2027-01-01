package com.pureflow.app.ui

import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.Address
import com.pureflow.core.Passwords
import com.pureflow.core.SetupCode
import com.pureflow.core.SyncState
import com.pureflow.core.User

@Composable
private fun Entry(snackbar: SnackbarHostState, title: String, body: String, content: @Composable ColumnScope.() -> Unit) =
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().background(HeaderBrush).padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Ic(R.drawable.ic_water_drop, 56.dp, OnHeaderSoft)
            Text(title, color = OnHeader, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(body, color = OnHeaderSoft, textAlign = TextAlign.Center)
            Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                Column(
                    Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, content = content,
                )
            }
        }
    }

@Composable
fun PasswordField(label: String, value: String, onChange: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = FieldShape,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton({ shown = !shown }) {
                if (shown) Ic(R.drawable.ic_visibility_off, label = "Hide") else Ic(R.drawable.ic_visibility, label = "Show")
            }
        },
    )
}

@Composable
private fun BigButton(text: String, busy: Boolean, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled && !busy) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(text)
    }

@Composable
private fun CodeEntry(busy: Boolean, onScan: () -> Unit, onCode: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun use(text: String) {
        keyboard?.hide()
        problem = SetupCode.problem(text)
        if (problem == null) onCode(text)
    }
    BigButton("Scan setup code", busy, onClick = onScan)
    FilledTonalButton({
        val copied = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        use(copied)
    }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !busy) { Ic(R.drawable.ic_content_paste, 18.dp); Spacer(Modifier.width(8.dp)); Text("Paste setup code") }
    // Shown right here, because a notice at the bottom can be hidden by the keyboard.
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), shape = FieldShape, label = { Text("Or type the code") }, maxLines = 3)
    OutlinedButton({ use(code) }, Modifier.fillMaxWidth(), enabled = code.isNotBlank() && !busy) { Text("Use typed code") }
}

@Composable
fun SetupScreen(
    snackbar: SnackbarHostState, busy: Boolean, onScan: () -> Unit, onCode: (String) -> Unit,
    onKey: (repo: String, username: String, key: String) -> Unit,
) {
    var owner by remember { mutableStateOf(false) }
    var repo by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    Entry(snackbar, "Welcome to PureFlow", if (owner) "Connect this phone directly, with a GitHub key." else "Use the setup code you were given to connect this phone.") {
        if (!owner) CodeEntry(busy, onScan, onCode) else {
            OutlinedTextField(repo, { repo = it }, Modifier.fillMaxWidth(), shape = FieldShape, label = { Text("Data repository") }, singleLine = true)
            OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), shape = FieldShape, label = { Text("Username") }, singleLine = true)
            PasswordField("GitHub key", key) { key = it }
            BigButton("Connect", busy, Address.repoName(repo) != null && username.isNotBlank() && key.isNotBlank()) { onKey(Address.repoName(repo)!!, username, key) }
        }
        TextButton({ owner = !owner }) { Text(if (owner) "Use a setup code instead" else "For PureFlow support") }
    }
}

@Composable
fun LoadingScreen(snackbar: SnackbarHostState, sync: SyncState, onRetry: () -> Unit, onScan: () -> Unit, onCode: (String) -> Unit) {
    val problem = sync.accessProblem ?: if (sync.offline) "PureFlow could not reach the shop's data. Check the internet connection." else null
    if (problem == null || sync.syncing) return Entry(snackbar, "Getting your data", "This is only needed the first time.") { CircularProgressIndicator() }
    Entry(snackbar, "Not connected", problem) {
        BigButton("Try again", false, onClick = onRetry)
        if (sync.accessProblem != null) CodeEntry(false, onScan, onCode)
    }
}

@Composable
fun LockedScreen(snackbar: SnackbarHostState, username: String, onRetry: () -> Unit) =
    Entry(snackbar, "No access", "The login \"$username\" is switched off or was deleted. Please speak to the owner.") { BigButton("Check again", false, onClick = onRetry) }

@Composable
fun ChoosePasswordScreen(snackbar: SnackbarHostState, user: User, busy: Boolean, onChoose: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    Entry(snackbar, "Hello, ${user.name}", "Choose a password with at least ${Passwords.MIN_LENGTH} characters. You will need it to sign in.") {
        PasswordField("New password", first) { first = it }
        PasswordField("Repeat password", second) { second = it }
        val problem = if (first.isEmpty()) null else Passwords.problem(first) ?: "The passwords do not match".takeIf { second.isNotEmpty() && second != first }
        if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
        BigButton("Save password", busy, first.isNotEmpty() && first == second && problem == null) { onChoose(first) }
    }
}

@Composable
fun SignInScreen(
    snackbar: SnackbarHostState, user: User, busy: Boolean, onScan: () -> Unit, onCode: (String) -> Unit,
    /** True after a new setup code was taken, because this page otherwise looks the same as before. */
    newCodeTaken: Boolean = false,
    /** Why the shop's data cannot be reached with the code this phone has. */
    accessProblem: String? = null,
    onSignIn: (String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var newCode by remember(newCodeTaken) { mutableStateOf(false) }
    Entry(snackbar, "Hello, ${user.name}", if (newCodeTaken && accessProblem == null) "Your new setup code is in place. Now sign in with your usual password." else "Enter your password to continue.") {
        if (accessProblem != null) Text("$accessProblem.", color = MaterialTheme.colorScheme.error)
        PasswordField("Password", password) { password = it }
        BigButton("Sign in", busy, password.isNotEmpty()) { onSignIn(password) }
        TextButton({ newCode = !newCode }) { Text("Forgot password or new setup code") }
        if (newCode) {
            Hint("Ask the owner to reset your password, then open the app again. If you were given a new setup code, use it here.")
            CodeEntry(busy, onScan, onCode)
        }
    }
}
