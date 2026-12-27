package com.pureflow.core

import kotlin.test.*

class ProfileTest {
    private var db = Db(seed())
    private fun run(op: Op) { db = db.with(op.apply(db)) }
    private fun refused(op: Op) = assertFailsWith<RuleException> { op.apply(db) }.message!!
    private val content = IdCardContent("234567890124", "front".repeat(9000), "back")

    @Test fun `only the owner's secret opens a card, and only for the right person`() {
        val (key, secret) = IdVault.create()
        val sealed = IdVault.seal(key, "kiran", content)
        assertEquals(content, IdVault.open(secret, "kiran", sealed))
        assertNull(IdVault.open(secret, "office", sealed)); assertNull(IdVault.open(IdVault.create().second, "kiran", sealed))
        assertNull(IdVault.open(secret, "kiran", sealed.dropLast(8) + "AAAAAAA=")); assertNull(IdVault.open(secret, "kiran", "junk"))
        assertTrue(IdVault.fits(secret, key)); assertFalse(IdVault.fits(secret, IdVault.create().first)); assertFalse(IdVault.fits(null, key))
    }

    @Test fun `many keys survive the round trip`() = repeat(200) {
        val (key, secret) = IdVault.create()
        assertEquals("1", IdVault.open(secret, "u", IdVault.seal(key, "u", IdCardContent("1", "")))?.number)
    }

    @Test fun `people change their own profile and an owner anyone's`() {
        run(SaveProfile(id(), "kiran", AT, Profile("kiran", " 9847000001 ", "Feroke", photo = "ignored", idLast = "9999")))
        assertEquals(Profile("kiran", "9847000001", "Feroke"), db.profile("kiran"))
        run(SavePhoto(id(), "owner", AT, "kiran", "abc")); run(SaveProfile(id(), "kiran", AT, Profile("kiran", "9847000002")))
        assertEquals("abc", db.profile("kiran").photo); assertEquals("abc", db.technicianPhoto("t1")); assertEquals(2, db.profile("kiran").done)
        assertContains(refused(SaveProfile(id(), "kiran", AT, Profile("office", "9847000001"))), "role")
        assertContains(refused(SavePhoto(id(), "office", AT, "kiran", null)), "role")
        assertContains(refused(SaveProfile(id(), "kiran", AT, Profile("kiran", "12"))), "phone number")
        assertContains(refused(SavePhoto(id(), "kiran", AT, "kiran", "x".repeat(200_000))), "too large")
    }

    @Test fun `ID card needs the current lock and can be removed`() {
        val (key, _) = IdVault.create()
        fun card(k: IdKey) = SaveIdCard(id(), "kiran", AT, IdCard("kiran", k.id, IdVault.seal(k, "kiran", content)), IdType.AADHAAR, "0124")
        assertContains(refused(card(key)), "lock"); assertContains(refused(SetIdKey(id(), "office", AT, key)), "role")
        val set = SetIdKey(id(), "owner", AT, key); run(set); assertEquals(emptyMap(), set.apply(db))
        assertContains(refused(SetIdKey(id(), "owner", AT, IdVault.create().first)), "already")
        val save = card(key); run(save); assertEquals(emptyMap(), save.apply(db))
        assertEquals("0124", db.profile("kiran").idLast); assertNotNull(db.idCard("kiran"))
        assertTrue(db.files.values.none { "234567890124" in it }, "the full number must never be stored openly")
        assertContains(refused(save.copy(by = "office")), "role")
        run(SetIdKey(id(), "owner", AT, IdVault.create().first, key.id)); assertContains(refused(card(key)), "lock")
        run(SaveIdCard(id(), "kiran", AT, IdCard("kiran"), null, "")); assertNull(db.idCard("kiran")); assertNull(db.profile("kiran").idType)
    }

    @Test fun `an owner's setup code carries the secret`() {
        val code = SetupCode("a/b", username = "owner", token = "t", idSecret = "1:x")
        assertEquals(code, SetupCode.parse(code.encode()))
    }
}
