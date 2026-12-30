package com.pureflow.core

import kotlinx.serialization.Serializable

/** [readAt] is set by the person who received it. */
@Serializable
data class ChatMessage(val id: String, val from: String, val text: String, val at: String, val readAt: String? = null)

/** What two people wrote to each other in one day (UTC). A file a day keeps every save small. */
@Serializable
data class ChatDay(val people: List<String>, val day: String, val messages: List<ChatMessage> = emptyList()) {
    /** "~" cannot be part of a username. */
    val id: String get() = (people + day).joinToString("~")
}

const val MAX_MESSAGE = 2_000

internal fun chatPeople(a: String, b: String) = listOf(a, b).sorted()

class Conversation(val with: User, val last: ChatMessage, val unread: Int)

/** Everything two people wrote to each other, oldest first. */
fun Db.messages(a: String, b: String): List<ChatMessage> {
    val people = chatPeople(a, b)
    return chats.values.filter { it.people == people }.flatMap { it.messages }.sortedBy { it.at }
}

/** The conversations of [me], latest first. */
fun Db.conversations(me: String): List<Conversation> = chats.values.filter { me in it.people }.groupBy { it.people }.mapNotNull { (people, days) ->
    val other = person(people.first { it != me }) ?: return@mapNotNull null
    val messages = days.flatMap { it.messages }
    Conversation(other, messages.maxByOrNull { it.at } ?: return@mapNotNull null, messages.count { it.from != me && it.readAt == null })
}.sortedByDescending { it.last.at }

/** Messages [me] has not opened yet, oldest first. */
fun Db.unreadMessages(me: String): List<ChatMessage> =
    chats.values.filter { me in it.people }.flatMap { it.messages }.filter { it.from != me && it.readAt == null }.sortedBy { it.at }

/** Who [viewer] can write to. The hidden engineering admin is included only once they have written first. */
fun Db.canMessage(viewer: User, other: User): Boolean =
    other.active && other.username != viewer.username && (viewer.canSee(other) || messages(viewer.username, other.username).isNotEmpty())
