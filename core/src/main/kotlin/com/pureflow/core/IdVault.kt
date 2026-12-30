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
import kotlinx.serialization.Serializable

/** The half of the ID key that is in the data repository. It can lock an ID card but not open one. */
@Serializable data class IdKey(val id: String, val publicKey: String)

/** What is locked inside an [IdCard]. The pictures are base64 JPEGs. */
@Serializable data class IdCardContent(val number: String, val front: String, val back: String? = null)

/**
 * Every phone's GitHub key can read the whole data repository, and git keeps old versions for ever.
 * ID cards are therefore encrypted before they are saved, and the private half of the key exists only
 * on owners' phones, passed on inside an owner's setup code.
 */
object IdVault {
    /** Returns the public half for the repository and the private half, as "id:secret", for owners' phones. */
    fun create(): Pair<IdKey, String> {
        val pair = newPair()
        val public = pair.public.encoded
        val id = MessageDigest.getInstance("SHA-256").digest(public).take(4).joinToString("") { "%02x".format(it) }
        return IdKey(id, encode(public)) to "$id:" + encode((pair.private as ECPrivateKey).s.toByteArray())
    }

    fun fits(secret: String?, key: IdKey?): Boolean = secret != null && key != null && secret.substringBefore(':') == key.id

    /** [username] is bound in, so one person's card cannot be passed off as another's. */
    fun seal(key: IdKey, username: String, content: IdCardContent): String =
        sealText(ID_CARD, key.publicKey, username, PrettyJson.encodeToString(IdCardContent.serializer(), content))

    /** Null when [secret] is not the key the card was locked with, or the card was tampered with. */
    fun open(secret: String, username: String, sealed: String): IdCardContent? = try {
        openText(ID_CARD, secret, username, sealed)?.let { PrettyJson.decodeFromString(IdCardContent.serializer(), it) }
    } catch (e: IllegalArgumentException) {
        null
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
    private const val ID_CARD = "pureflow-id-card"
    private const val CURVE = "secp256r1"
}
