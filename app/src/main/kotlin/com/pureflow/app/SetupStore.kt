package com.pureflow.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.pureflow.core.SetupCode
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
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.doFinal(Json.encodeToString(SetupCode.serializer(), code).encodeToByteArray())
        prefs.edit().putString("setup", encode(cipher.iv) + "." + encode(data)).putBoolean("signedIn", staySignedIn && signedIn).commit()
    }

    /** Null when the phone is not set up, or its key store was wiped and it has to be set up again. */
    fun load(): SetupCode? {
        val (iv, data) = prefs.getString("setup", null)?.split(".")?.map { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
            Json.decodeFromString(SetupCode.serializer(), cipher.doFinal(data).decodeToString())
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
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "setup"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
