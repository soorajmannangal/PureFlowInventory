package com.pureflow.core

import kotlinx.serialization.Serializable

/** Where the data lives, and the key that opens it. */
@Serializable
data class Address(val repo: String, val branch: String, val token: String) {
    companion object {
        /** Accepts "account/name" or the address copied from a browser. Null if it is neither. */
        fun repoName(text: String): String? = text.trim().removePrefix("https://").removePrefix("github.com/").removeSuffix("/").removeSuffix(".git")
            .takeIf { Regex("[\\w.-]+/[\\w.-]+").matches(it) }
    }
}

/**
 * Tells phones that the data now lives in [repo], or that the key to it was replaced. [to] holds each
 * phone's [Address] by device id, locked so that only that phone can open it. It is left in the old
 * repository and copied to the new one. A phone that is not in [to] needs a new setup code.
 */
@Serializable
data class Move(val id: String, val by: String, val at: String, val repo: String, val to: Map<String, String>) {
    fun file(): Pair<String, String> = Folders.MOVE to PrettyJson.encodeToString(serializer(), this) + "\n"

    fun isTo(other: String) = repo.equals(other, ignoreCase = true)

    /** Null when this phone was left out, or its secret is a different one now. */
    fun addressFor(device: String, secret: String): Address? = to[device]?.let { sealed ->
        IdVault.openText(PURPOSE, secret, context(id, device), sealed)?.let { PrettyJson.decodeFromString(Address.serializer(), it) }
    }?.takeIf { isTo(it.repo) }

    companion object {
        private const val PURPOSE = "pureflow-move"
        const val COPY = "Copy shop data"
        const val MOVE = "Move data storage"
        const val NEW_KEY = "Replace access key"

        /** [phones] gives the public key of every phone that should follow, by device id. */
        fun create(id: String, by: String, at: String, address: Address, phones: Map<String, String>): Move {
            val text = PrettyJson.encodeToString(Address.serializer(), address)
            return Move(id, by, at, address.repo, phones.mapValues { (device, key) -> IdVault.sealText(PURPOSE, key, context(id, device), text) })
        }

        private fun context(id: String, device: String) = "$id/$device"

        fun of(files: Map<String, String>): Move? = files[Folders.MOVE]?.let {
            try {
                PrettyJson.decodeFromString(serializer(), it)
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }
}

/** What a phone does when it reads a [Move]: use [remote] from now on, after [adopt] has remembered it. */
class Follow(val remote: Remote, val adopt: () -> Unit)
