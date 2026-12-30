package com.pureflow.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.pureflow.core.Address
import com.pureflow.core.SetupCode
import com.pureflow.core.Vault
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.Json

/** Keeps the setup code, which contains the GitHub key, encrypted with a key that never leaves the phone. */
class SetupStore(context: Context) {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    var signedIn: Boolean
        get() = prefs.getBoolean("signedIn", false)
        set(value) = prefs.edit().putBoolean("signedIn", value).apply()

    fun save(code: SetupCode, staySignedIn: Boolean = false) {
        prefs.edit().putString("setup", lock(Json.encodeToString(SetupCode.serializer(), code))).putBoolean("signedIn", staySignedIn && signedIn).commit()
    }

    /** Whether PureFlow asks for the phone's fingerprint or screen lock. */
    var locked: Boolean
        get() = prefs.getBoolean("locked", false)
        set(value) = prefs.edit().putBoolean("locked", value).apply()

    var language: String?
        get() = prefs.getString("language", null)
        set(value) = prefs.edit().putString("language", value).apply()

    /** Where the engineering admin's phone sends the nightly backup, or null for this phone only. */
    var backup: Address?
        get() = unlock("backup")?.let { json.decodeFromString(Address.serializer(), it) }
        set(value) = prefs.edit().putString("backup", value?.let { lock(Json.encodeToString(Address.serializer(), it)) }).apply()

    /** When the last backup was made, and what went wrong since, if anything. */
    var backupAt: String?
        get() = prefs.getString("backupAt", null)
        set(value) = prefs.edit().putString("backupAt", value).apply()
    var backupProblem: String?
        get() = prefs.getString("backupProblem", null)
        set(value) = prefs.edit().putString("backupProblem", value).apply()

    /** The last move this phone followed. */
    val followed: String? get() = prefs.getString("followed", null)

    /** Switches to [next] in one step, so that a crash cannot leave the phone between two places. Nobody is signed out. */
    fun follow(moveId: String, next: Address) {
        val now = load() ?: return
        val edit = prefs.edit().putString("followed", moveId)
        if (!now.repo.equals(next.repo, ignoreCase = true)) edit.putString("previous", lock(Json.encodeToString(Address.serializer(), Address(now.repo, now.branch, now.token))))
        edit.putString("setup", lock(Json.encodeToString(SetupCode.serializer(), now.copy(repo = next.repo, branch = next.branch, token = next.token)))).commit()
    }

    /** Where the data was before it moved, for the engineering admin to check for late saves. */
    val previous: Address? get() = unlock("previous")?.let { Json.decodeFromString(Address.serializer(), it) }

    /** This phone's own key pair, as public key and secret. A [com.pureflow.core.Move] is locked with it. */
    @Synchronized
    fun phoneKey(): Pair<String, String> {
        unlock("phoneKey")?.split(" ")?.let { (public, secret) -> return public to secret }
        val (key, secret) = Vault.create()
        prefs.edit().putString("phoneKey", lock(key + " " + secret)).commit()
        return key to secret
    }

    /** Null when the phone is not set up, or its key store was wiped and it has to be set up again. */
    fun load(): SetupCode? {
        return unlock("setup")?.let { json.decodeFromString(SetupCode.serializer(), it) }
    }

    private fun lock(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.doFinal(text.encodeToByteArray())
        return encode(cipher.iv) + "." + encode(data)
    }

    private fun unlock(name: String): String? {
        val (iv, data) = prefs.getString(name, null)?.split(".")?.map { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
            cipher.doFinal(data).decodeToString()
        } catch (e: GeneralSecurityException) {
            null
        }
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as SecretKey?)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private companion object {
        /** Setups saved by older versions have more in them. */
        val json = Json { ignoreUnknownKeys = true }
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "setup"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
