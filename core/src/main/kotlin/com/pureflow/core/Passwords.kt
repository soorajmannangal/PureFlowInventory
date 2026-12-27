package com.pureflow.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object Passwords {
    const val MIN_LENGTH = 8
    private const val ITERATIONS = 600_000

    fun problem(password: String): String? = when {
        password.length < MIN_LENGTH -> "Use at least $MIN_LENGTH characters"
        password.toSet().size < 4 -> "That password is too easy to guess"
        else -> null
    }

    fun hash(password: String, iterations: Int = ITERATIONS): PasswordHash {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return PasswordHash(encode(salt), iterations, encode(derive(password, salt, iterations)))
    }

    fun matches(password: String, stored: PasswordHash): Boolean = MessageDigest.isEqual(
        derive(password, Base64.getDecoder().decode(stored.salt), stored.iterations),
        Base64.getDecoder().decode(stored.hash),
    )

    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }
}
