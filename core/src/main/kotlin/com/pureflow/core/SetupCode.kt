package com.pureflow.core

import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the owner hands to one person: where the data lives, who they are, and their phone's key. */
@Serializable
data class SetupCode(
    @SerialName("r") val repo: String,
    @SerialName("b") val branch: String = "main",
    @SerialName("u") val username: String,
    @SerialName("t") val token: String,
) {
    fun encode(): String =
        PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(json.encodeToString(serializer(), this).encodeToByteArray())

    companion object {
        private const val PREFIX = "PF1."
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Finds the code in [text], which may be the whole message it was sent in. */
        fun parse(text: String): SetupCode? {
            val start = text.indexOf(PREFIX)
            if (start < 0) return null
            val rest = text.substring(start)
            // Some apps break a long code over several lines or add invisible characters, others add words after it.
            return decode(rest.filterNot { it.isWhitespace() || it.category == CharCategory.FORMAT }) ?: decode(PREFIX + rest.drop(PREFIX.length).takeWhile { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' })
        }

        /** Why [text] cannot be used, in words for the person who pasted it, or null if it can. */
        fun problem(text: String): String? = when {
            parse(text) != null -> null
            text.isBlank() -> "Nothing is copied yet. Copy the whole setup message first."
            PREFIX !in text -> "The copied text has no setup code in it. Copy the whole setup message, then try again."
            else -> "The setup code is not complete. Copy the whole setup message again, down to its last line."
        }

        private fun decode(body: String): SetupCode? {
            return try {
                val bytes = Base64.getUrlDecoder().decode(body.removePrefix(PREFIX))
                json.decodeFromString(serializer(), bytes.decodeToString())
                    .takeIf { Regex("[\\w.-]+/[\\w.-]+").matches(it.repo) && it.token.isNotBlank() }
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }
}
