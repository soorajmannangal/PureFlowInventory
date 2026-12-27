package com.pureflow.core

import java.util.Base64
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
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
    /** Opens locked ID cards, see [IdVault]. Only ever put into an owner's code. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("v") val idSecret: String? = null,
) {
    fun encode(): String =
        PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(json.encodeToString(serializer(), this).encodeToByteArray())

    companion object {
        private const val PREFIX = "PF1."
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun parse(text: String): SetupCode? {
            val body = text.filterNot { it.isWhitespace() }
            if (!body.startsWith(PREFIX)) return null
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
