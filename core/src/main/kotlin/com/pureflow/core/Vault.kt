package com.pureflow.core

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Locks a text so that only one phone can open it. A [Move] sends the new GitHub key to each phone this way. */
object Vault {
    /** A new public key, and its private half for [openText]. */
    fun create(): Pair<String, String> {
        val pair = newPair()
        return encode(pair.public.encoded) to encode((pair.private as ECPrivateKey).s.toByteArray())
    }

    /** Locks [text] for the holder of [publicKey]'s private half. It opens only with the same [purpose] and [context]. */
    fun sealText(purpose: String, publicKey: String, context: String, text: String): String {
        val once = newPair()
        val receiver = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(publicKey)))
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = cipher(Cipher.ENCRYPT_MODE, once.private, receiver, once.public.encoded, iv, purpose, context)
        return listOf(once.public.encoded, iv, cipher.doFinal(text.encodeToByteArray())).joinToString(".", transform = ::encode)
    }

    fun openText(purpose: String, secret: String, context: String, sealed: String): String? = try {
        val (once, iv, data) = sealed.split('.').map(::decode)
        // Versions up to 2.7.0 put an id and a colon in front of the secret, and phones still have those.
        val private = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(decode(secret.substringAfter(':'))), curve()))
        val sender = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(once))
        cipher(Cipher.DECRYPT_MODE, private, sender, once, iv, purpose, context).doFinal(data).decodeToString()
    } catch (e: GeneralSecurityException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    private fun cipher(mode: Int, private: PrivateKey, public: PublicKey, oncePublic: ByteArray, iv: ByteArray, purpose: String, context: String): Cipher {
        val shared = KeyAgreement.getInstance("ECDH").run { init(private); doPhase(public, true); generateSecret() }
        val key = MessageDigest.getInstance("SHA-256").run { update(shared); update(oncePublic); digest(purpose.encodeToByteArray()) }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(context.encodeToByteArray())
        }
    }

    private fun newPair() = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec(CURVE)); generateKeyPair() }
    private fun curve() = AlgorithmParameters.getInstance("EC").run { init(ECGenParameterSpec(CURVE)); getParameterSpec(ECParameterSpec::class.java) }
    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun decode(text: String) = Base64.getDecoder().decode(text)
    private const val CURVE = "secp256r1"
}
