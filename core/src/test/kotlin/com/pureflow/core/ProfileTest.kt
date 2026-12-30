package com.pureflow.core

import kotlin.test.*

class ProfileTest {
    private var db = Db(seed())
    private fun run(op: Op) { db = db.with(op.apply(db)) }
    private fun refused(op: Op) = assertFailsWith<RuleException> { op.apply(db) }.message!!
    private val content = IdCardContent("234567890124", "front".repeat(9000), "back")

    @Test fun `only the right phone, purpose and context open a locked text`() = repeat(100) {
        val (key, secret) = Vault.create()
        val sealed = Vault.sealText("p", key, "kiran", "text")
        assertEquals("text", Vault.openText("p", secret, "kiran", sealed)); assertEquals("text", Vault.openText("p", "1a2b3c4d:$secret", "kiran", sealed), "secrets of older versions")
        assertNull(Vault.openText("q", secret, "kiran", sealed)); assertNull(Vault.openText("p", secret, "office", sealed))
        assertNull(Vault.openText("p", Vault.create().second, "kiran", sealed)); assertNull(Vault.openText("p", secret, "kiran", "junk"))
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

    @Test fun `ID card is saved, limited to its owner and can be removed`() {
        val save = SaveIdCard(id(), "kiran", AT, IdCard("kiran", content), IdType.AADHAAR, "0124"); run(save); assertEquals(emptyMap(), save.apply(db))
        assertEquals("0124", db.profile("kiran").idLast); assertEquals(content, db.idCard("kiran")); assertEquals(emptyList(), db.lockedCards)
        assertContains(refused(save.copy(by = "office")), "role"); assertContains(refused(save.copy(card = IdCard("kiran", sealed = "a.b.c"))), "again")
        run(SaveIdCard(id(), "kiran", AT, IdCard("kiran"), null, "")); assertNull(db.idCard("kiran")); assertNull(db.profile("kiran").idType)
    }

    @Test fun `encrypted cards of older versions are removed and others stay`() {
        run(SaveIdCard(id(), "office", AT, IdCard("office", content), IdType.PAN, "0124")); run(SavePhoto(id(), "kiran", AT, "kiran", "abc"))
        db = db.with(mapOf(
            Folders.idCards.path("kiran") to """{ "username": "kiran", "keyId": "df80561e", "sealed": "a.b.c" }""",
            Folders.profiles.write(db.profile("kiran").copy(idType = IdType.AADHAAR, idLast = "0124", idAddedAt = AT)),
        ))
        assertEquals(listOf("kiran"), db.lockedCards); assertNull(db.idCard("kiran")); assertContains(refused(RemoveLockedCards(id(), "kiran", AT)), "role")
        val op = RemoveLockedCards(id(), "owner", AT); run(op); assertEquals(emptyMap(), op.apply(db))
        assertFalse(Folders.idCards.path("kiran") in db.files); assertNull(db.profile("kiran").idType); assertEquals("abc", db.profile("kiran").photo); assertEquals(content, db.idCard("office"))
    }

    @Test fun `a pasted text says what is wrong with it`() {
        val code = SetupCode("shop/data", username = "abhi", token = "github_pat_" + "A1b2".repeat(20)).encode()
        for (good in listOf(code, "Hello,\n1. Copy this.\n\n$code", "[30/12, 5:20 pm] Shop: Hi\n\u200e$code\u200e", "*$code*", code.chunked(30).joinToString("\u200b\n"), "$code\nSent from my phone")) {
            assertNull(SetupCode.problem(good), good); assertEquals("abhi", SetupCode.parse(good)!!.username)
        }
        assertContains(SetupCode.problem(" ")!!, "Nothing"); assertContains(SetupCode.problem("Hello")!!, "no setup code"); assertContains(SetupCode.problem(code.dropLast(9))!!, "not complete")
    }

    @Test fun `setup codes of older versions still work`() {
        val old = """{"r":"a/b","b":"main","u":"owner","t":"t","v":"1:x"}"""
        assertEquals(SetupCode("a/b", username = "owner", token = "t"), SetupCode.parse("PF1." + java.util.Base64.getUrlEncoder().encodeToString(old.toByteArray())))
    }
}
