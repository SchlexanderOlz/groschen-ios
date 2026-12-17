package org.groschen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

/** Pins what the redaction regexes do, so that Kotlin/Native's regex engine is held to the JVM's behaviour. */
class RedactorTest {

    @Test
    fun bearerTokens() {
        assertEquals("Bearer [REDACTED]", Redactor.redactText("Bearer aaa.bbb.ccc"))
        assertEquals("bearer [REDACTED]", Redactor.redactText("bearer abcDEF123"))
        assertEquals("BEARER\t[REDACTED]", Redactor.redactText("BEARER\tabc-def_ghi=="))
    }

    @Test
    fun rawJwts() {
        assertEquals("see [REDACTED] here", Redactor.redactText("see eyJhbGciOi.eyJzdWIi.sigPart here"))
        assertEquals("xeyJa.b.c stays", Redactor.redactText("xeyJa.b.c stays"))
    }

    @Test
    fun keyValueSecrets() {
        assertEquals("password=[REDACTED]&page=2", Redactor.redactText("password=hunter2&page=2"))
        assertEquals("Token: [REDACTED], next", Redactor.redactText("Token: abc, next"))
        assertEquals("sessionSecret = [REDACTED]", Redactor.redactText("sessionSecret = s3cr3t"))
        assertEquals("loginID=[REDACTED]}", Redactor.redactText("loginID=bob}"))
        assertEquals("nothing to hide: 5", Redactor.redactText("nothing to hide: 5"))
    }

    @Test
    fun userPaths() {
        assertEquals("GET /users/[REDACTED_CDC_ID]/jokers", Redactor.redactText("GET /users/abc-1/jokers"))
        assertEquals("/Users/[REDACTED_CDC_ID]?x=1", Redactor.redactText("/Users/abc-1?x=1"))
    }

    @Test
    fun urls() {
        assertEquals(
            "https://h/users/[REDACTED_CDC_ID]/jokers?token=[REDACTED]&page=2&email=[REDACTED]",
            Redactor.redactUrl("https://h/users/u1/jokers?token=abc&page=2&email=a@b.at"),
        )
        assertEquals("https://h/p?flag&page=2", Redactor.redactUrl("https://h/p?flag&page=2"))
        assertEquals("https://h/p", Redactor.redactUrl("https://h/p?"))
        assertEquals("https://h/p", Redactor.redactUrl("https://h/p"))
    }

    @Test
    fun headers() {
        val redacted = Redactor.redactHeaders(
            mapOf(
                "Authorization" to "Bearer a.b.c",
                " Cookie " to "s=1",
                "Accept" to "text/plain",
                "X-Note" to "password=zz",
            )
        )
        assertEquals(
            mapOf(
                "Authorization" to "[REDACTED]",
                " Cookie " to "[REDACTED]",
                "Accept" to "text/plain",
                "X-Note" to "password=[REDACTED]",
            ),
            redacted,
        )
    }

    @Test
    fun sensitiveKeys() {
        for (key in listOf("uid", "UID", " Email ", "androidId", "sessionToken", "refresh_token", "x-CDCID", "Phone")) {
            assertTrue(Redactor.isSensitiveKey(key), "key '$key'")
        }
        for (key in listOf("title", "id", "url", "count", "")) {
            assertFalse(Redactor.isSensitiveKey(key), "key '$key'")
        }
    }

    @Test
    fun jsonStructure() {
        val input = Json.parseToJsonElement(
            """{"url":"https://h/users/9/x?sig=1&a=2","n":1,"flag":true,"list":["Bearer q.w.e",5,null],"auid":{"a":1}}"""
        )
        val expected = Json.parseToJsonElement(
            """{"url":"https://h/users/[REDACTED_CDC_ID]/x?sig=[REDACTED]&a=2","n":1,"flag":true,"list":["Bearer [REDACTED]",5,null],"auid":"[REDACTED]"}"""
        )
        assertEquals(expected, Redactor.redactJsonElement(input))
    }

    @Test
    fun fingerprintShape() {
        val fingerprint = Redactor.nonReversibleIdentityFingerprint("anything")
        assertEquals(11, fingerprint.length)
        assertTrue(fingerprint.startsWith("ID-"))
        assertTrue(fingerprint.drop(3).all { it in '0'..'9' || it in 'A'..'F' }, fingerprint)
    }
}
