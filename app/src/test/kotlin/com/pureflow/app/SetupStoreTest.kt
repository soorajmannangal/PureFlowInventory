package com.pureflow.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pureflow.core.*
import java.io.InputStream
import java.io.OutputStream
import java.security.*
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import kotlin.test.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Robolectric has no AndroidKeyStore, so a key in memory stands in for the phone's own. */
class MemoryKeyStore : KeyStoreSpi() {
    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    override fun engineGetKey(alias: String, password: CharArray?): Key? = key
    override fun engineContainsAlias(alias: String) = key != null
    override fun engineSize() = 1
    override fun engineAliases() = Collections.emptyEnumeration<String>()
    override fun engineIsKeyEntry(alias: String) = true
    override fun engineIsCertificateEntry(alias: String) = false
    override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
    override fun engineGetCertificate(alias: String): Certificate? = null
    override fun engineGetCreationDate(alias: String): Date? = null
    override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    override fun engineSetKeyEntry(alias: String, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
    override fun engineSetKeyEntry(alias: String, key: ByteArray?, chain: Array<out Certificate>?) = Unit
    override fun engineSetCertificateEntry(alias: String, cert: Certificate?) = Unit
    override fun engineDeleteEntry(alias: String) = Unit
    override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    companion object { var key: SecretKey? = null }
}

class MemoryKeyGenerator : KeyGeneratorSpi() {
    override fun engineInit(random: SecureRandom?) = Unit
    override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
    override fun engineInit(size: Int, random: SecureRandom?) = Unit
    override fun engineGenerateKey(): SecretKey = KeyGenerator.getInstance("AES").generateKey().also { MemoryKeyStore.key = it }
}

@RunWith(RobolectricTestRunner::class)
class SetupStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest fun start() {
        MemoryKeyStore.key = null
        Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "test") {
            init { put("KeyStore.AndroidKeyStore", MemoryKeyStore::class.java.name); put("KeyGenerator.AES", MemoryKeyGenerator::class.java.name) }
        })
    }

    @AfterTest fun stop() = Security.removeProvider("AndroidKeyStore")

    @Test fun `a phone set up by an older version stays set up`() {
        val lock = SetupStore::class.java.getDeclaredMethod("lock", String::class.java).apply { isAccessible = true }
        val stored = lock.invoke(SetupStore(context), """{"r":"o/data","b":"main","u":"anu","t":"key","v":"id:secret"}""") as String
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().putString("setup", stored).commit()
        assertEquals(SetupCode("o/data", "main", "anu", "key"), SetupStore(context).load())
    }

    @Test fun `following a move changes only the address, and nobody is signed out`() {
        val store = SetupStore(context)
        store.save(SetupCode("o/data", username = "kiran", token = "old-key")); store.signedIn = true
        val report = PhoneReport(context, store)
        val (device, mark) = report.due("kiran", 10, 400)!!
        report.sent(mark); assertNull(report.due("kiran", 10, 400))

        val move = Move.create("m1", "dev", nowIso(), Address("shop/data", "main", "new-key"), mapOf(device.id to device.publicKey!!))
        store.follow(move.id, move.addressFor(report.deviceId, store.phoneKey().second)!!)

        val again = SetupStore(context)
        assertEquals(SetupCode("shop/data", "main", "kiran", "new-key"), again.load())
        assertTrue(again.signedIn); assertEquals("m1", again.followed)
        assertEquals(Address("o/data", "main", "old-key"), again.previous)
        assertEquals("m1", report.due("kiran", 10, 400)!!.first.moveId)
        assertFalse(context.getSharedPreferences("session", Context.MODE_PRIVATE).all.values.any { "new-key" in it.toString() })

        // Replacing only the key does not forget where the data was before.
        store.follow("m2", Address("shop/data", "main", "third-key"))
        assertEquals("o/data", store.previous!!.repo); assertEquals("third-key", store.load()!!.token)
    }

    @Test fun `a backup holds every file`() {
        val zip = Backup.write(java.io.File(context.cacheDir, "backup"), mapOf("data/app.json" to "{}", "users/kiran.json" to "വെള്ളം"))
        java.util.zip.ZipFile(zip).use { z -> assertEquals("വെള്ളം", z.getInputStream(z.getEntry("users/kiran.json")).reader().readText()); assertEquals(2, z.size()) }
    }
}
