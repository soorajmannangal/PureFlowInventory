package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private val clock = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private fun local(at: String) = Instant.parse(at).atZone(ZoneId.systemDefault())
private fun dayOf(m: ChatMessage) = local(m.at).toLocalDate().toString()

/** Null for the engineering admin, whom the shop knows only as PureFlow support. */
private fun Session.photoOf(u: User) = if (user.canSee(u)) db.profile(u.username).photo else null

@Composable
fun UnreadBadge(n: Int) {
    if (n > 0) Badge(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) { Text(if (n > 99) "99+" else "$n") }
}

/** Conversations, then everyone else who can be written to. */
@Composable
fun MessagesScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)?) {
    if (s.helper != null) return Page("Messages", back) { padding -> PageColumn(padding) { Hint("Messages are private.") } }
    LaunchedEffect(Unit) { s.allowNotifications() }
    val me = s.user
    val talks = remember(s.db, me) { s.db.conversations(me.username) }
    val others = remember(s.db, me, talks) {
        val known = talks.map { it.with.username }.toSet()
        s.db.users.values.filter { it.username !in known && s.db.canMessage(me, it) }.sortedBy { it.name.lowercase() }
    }
    Page("Messages", back) { padding ->
        PageList(padding) {
            if (talks.isEmpty() && others.isEmpty()) item { Empty(R.drawable.ic_chat, "Nobody to write to yet", "People show up here once they are added as users.") }
            items(talks, key = { it.with.username }) { c ->
                val mine = c.last.from == me.username
                Panel(selected = isPicked("chat/${c.with.username}"), onClick = { go("chat/${c.with.username}") }) {
                    Item(s.db.personName(c.with.username, me), leading = { Avatar(s.db.personName(c.with.username, me), 52.dp, s.photoOf(c.with)) }, chips = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (mine) Ticks(s, c.last)
                            PlainText(c.last.text.replace('\n', ' '), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }, end = {
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (daysFromToday(dayOf(c.last)) == 0L) local(c.last.at).format(clock) else ago(dayOf(c.last)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            UnreadBadge(c.unread)
                        }
                    })
                }
            }
            if (others.isNotEmpty()) item("others") { Heading("Start a conversation") }
            items(others, key = { it.username }) { u ->
                Panel(selected = isPicked("chat/${u.username}"), onClick = { go("chat/${u.username}") }) { Item(u.name, u.title, leading = { Avatar(u.name, 44.dp, s.photoOf(u)) }, end = { Chevron() }) }
            }
        }
    }
}

/** A clock while it waits on this phone, one tick once it is sent, two blue ticks once it is read. */
@Composable
private fun Ticks(s: Session, m: ChatMessage, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) = when {
    s.sync.isPending(m.id) -> Ic(R.drawable.ic_schedule, 14.dp, tint, "Waiting to send")
    m.readAt == null -> Ic(R.drawable.ic_done, 16.dp, tint, "Sent")
    else -> Ic(R.drawable.ic_done_all, 16.dp, Color(0xFF1E9BE0), "Read")
}

@Composable
fun ChatScreen(s: Session, username: String, back: () -> Unit) {
    if (s.helper != null) return Page("Messages", back) { padding -> PageColumn(padding) { Hint("Messages are private.") } }
    val me = s.user
    val other = s.db.person(username)?.takeIf { s.db.canMessage(me, it) || s.db.messages(me.username, username).isNotEmpty() }
        ?: return Page("Messages", back) { padding -> PageColumn(padding) { Hint("You cannot write to this person.") } }
    val messages = remember(s.db, me, username) { s.db.messages(me.username, username) }
    val visible = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val unread = messages.filter { it.from == username && it.readAt == null }.map { it.id }
    LaunchedEffect(unread, visible) { if (visible && unread.isNotEmpty()) s.quietly(ReadMessages(newId(), me.username, nowIso(), username, unread)) }
    // An open conversation looks for answers more often than the rest of the app.
    LaunchedEffect(visible) { while (visible) { delay(5_000); s.refresh() } }
    var text by rememberSaveable { mutableStateOf("") }
    Page(
        s.db.personName(username, me), back, if (me.canSee(other)) other.title else null,
        bottom = {
            if (!other.active) return@Page Hint("This person no longer uses PureFlow.")
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it.take(MAX_MESSAGE) }, Modifier.weight(1f), placeholder = { Text("Message") }, shape = RoundedCornerShape(24.dp), maxLines = 5)
                FilledIconButton({
                    s.quietly(SendMessage(newId(), me.username, nowIso(), username, text.trim()))
                    text = ""
                }, Modifier.size(56.dp), enabled = text.isNotBlank()) { Ic(R.drawable.ic_send, label = "Send") }
            }
        },
    ) { padding ->
        if (messages.isEmpty()) return@Page PageColumn(padding) { Empty(R.drawable.ic_chat, "No messages yet", "Write the first one below.") }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), reverseLayout = true, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom)) {
            for (i in messages.indices.reversed()) {
                val m = messages[i]
                item(m.id) { Bubble(s, m) }
                if (i == 0 || dayOf(messages[i - 1]) != dayOf(m)) item("day-${m.id}") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) { Chip(ago(dayOf(m)), Tone.QUIET, R.drawable.ic_calendar_month) }
                }
            }
        }
    }
}

@Composable
private fun Bubble(s: Session, m: ChatMessage) {
    val mine = m.from == s.user.username
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Surface(
            Modifier.widthIn(max = if (LocalDesk.current != null) 480.dp else 300.dp), color = if (mine) colors.primaryContainer else colors.surfaceContainerLowest,
            contentColor = if (mine) colors.onPrimaryContainer else colors.onSurface,
            shape = RoundedCornerShape(18.dp, 18.dp, if (mine) 4.dp else 18.dp, if (mine) 18.dp else 4.dp),
        ) {
            Column(Modifier.padding(12.dp, 8.dp)) {
                PlainText(m.text)
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(local(m.at).format(clock), style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.7f))
                    if (mine) Ticks(s, m, LocalContentColor.current.copy(alpha = 0.7f))
                }
            }
        }
    }
}

/** On the home page, for messages that have not been opened. */
@Composable
fun NewMessages(s: Session, go: (String) -> Unit) {
    if (s.viewing || s.helper != null) return
    for (c in s.db.conversations(s.user.username).filter { it.unread > 0 }.take(2)) Panel(onClick = { go("chat/${c.with.username}") }) {
        val name = s.db.personName(c.with.username, s.user)
        Item(name, c.last.text, leading = { Avatar(name, 44.dp, s.photoOf(c.with)) }, end = { UnreadBadge(c.unread) })
    }
}

/** The way into messages from the header of the home page. */
@Composable
fun MessagesButton(s: Session, go: (String) -> Unit) {
    if (s.viewing || s.helper != null) return
    val n = remember(s.db, s.user) { s.db.unreadMessages(s.user.username).size }
    BadgedBox({ UnreadBadge(n) }) {
        Surface({ go("messages") }, Modifier.size(44.dp), shape = CircleShape, color = Color.White.copy(alpha = 0.16f), contentColor = OnHeader) {
            Box(contentAlignment = Alignment.Center) { Ic(R.drawable.ic_chat, 22.dp, label = "Messages") }
        }
    }
}
