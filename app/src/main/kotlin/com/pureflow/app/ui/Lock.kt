package com.pureflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pureflow.app.R

/**
 * Covers everything until the fingerprint matches. It is a window of its own, so it also covers open
 * pop-ups, and a half-filled form is still there afterwards.
 */
@Composable
fun LockScreen(name: String, canAsk: Boolean, ask: () -> Unit, usePassword: () -> Unit, leave: () -> Unit) =
    Dialog(leave, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { LockPage(name, canAsk, ask, usePassword) }

@Composable
fun LockPage(name: String, canAsk: Boolean, ask: () -> Unit, usePassword: () -> Unit) {
    LaunchedEffect(canAsk) { if (canAsk) ask() }
    Column(Modifier.fillMaxSize().background(HeaderBrush).padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Ic(R.drawable.ic_lock, 56.dp, OnHeaderSoft)
        PlainText("PureFlow", color = OnHeader, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        PlainText(name, color = OnHeaderSoft)
        if (canAsk) Button(ask, Modifier.widthIn(max = 480.dp).fillMaxWidth().heightIn(min = 52.dp)) { Text("Unlock with fingerprint") }
        else Text("This phone no longer has a screen lock.", color = OnHeaderSoft)
        TextButton(usePassword, colors = ButtonDefaults.textButtonColors(contentColor = OnHeader)) { Text("Use my password instead") }
    }
}
