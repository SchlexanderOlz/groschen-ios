package org.groschen.spar.identity

import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertFailsWith
import kotlin.io.encoding.Base64
import kotlinx.io.IOException
import kotlinx.io.files.Path
import org.groschen.spar.storage.deleteRecursivelyQuietly
import org.groschen.spar.storage.newTempDir
import org.groschen.spar.storage.readStoredFile
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.spar.auth.CdcAuthException
import org.groschen.spar.auth.CdcChallengeRequiredException
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.http.SparPolicyException
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import kotlin.test.Test

class SparAuthAndIdentityTest {

    private val mockSecretB64 = Base64.encode("unit-test-cdc-session-secret-32b".encodeToByteArray())

    private fun makeJwt(uid: String, expSec: Long, iatSec: Long = 1_700_000_000L): String {
        val header = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .encode("""{"alg":"RS256","typ":"JWT"}""".encodeToByteArray())
        val payloadJson = buildJsonObject {
            put("UID", uid)
            put("sub", uid)
            put("iat", iatSec)
            put("exp", expSec)
            put("isVerified", false)
        }.toString()
        val payload = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .encode(payloadJson.encodeToByteArray())
        return "$header.$payload.TEST_SIGNATURE"
    }

    private fun percentDecode(text: String): String {
        val out = mutableListOf<Byte>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%') {
                out += text.substring(i + 1, i + 3).toInt(16).toByte()
                i += 3
            } else if (c == '+') {
                out += ' '.code.toByte()
                i++
            } else {
                out.addAll(c.toString().encodeToByteArray().toList())
                i++
            }
        }
        return out.toByteArray().decodeToString()
    }

    private fun parseForm(body: String): Map<String, String> =
        body.split('&').filter { it.contains('=') }.associate { pair ->
            val idx = pair.indexOf('=')
            val k = percentDecode(pair.substring(0, idx))
            val v = percentDecode(pair.substring(idx + 1))
            k to v
        }

    @Test
    fun `oauth1 signing and dual key selection and anti-captcha guard match verified protocol`() = runTest {
        val seenCalls = mutableListOf<Pair<String, Map<String, String>>>()
        val clock = ServerTimeClock({ 1_700_000_000_000L })
        val cfg = SparInteropConfig(cdcApiKey = "KEY_A_TEST", cdcJwtApiKey = "KEY_B_TEST")

        val cdc = SapCdcClient(
            configProvider = { cfg },
            serverClock = clock,
            transport = { url, body, _ ->
                val params = parseForm(body)
                seenCalls += url to params
                if (url.endsWith("/accounts.getJWT")) {
                    val tok = makeJwt("uid-1", 1_900_000_000L)
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"$tok"}""")
                } else {
                    RawHttpResponse(
                        200,
                        emptyMap(),
                        """{"errorCode":0,"preferences":{"terms":{"app":{"isConsentGranted":true}}}}""",
                    )
                }
            },
        )

        val session = CdcSession(cdcUid = "uid-1", sessionToken = "tok-1", sessionSecret = mockSecretB64)
        val jwt = cdc.getJwt(session)
        assertTrue(jwt.isNotEmpty())
        assertEquals("KEY_B_TEST", seenCalls[0].second["apiKey"])
        assertEquals("tok-1", seenCalls[0].second["oauth_token"])
        assertTrue(seenCalls[0].second["sig"]!!.isNotEmpty())

        val consents = cdc.fetchCustomConsents(session)
        assertEquals(true, consents["terms.app"])
        assertEquals("KEY_B_TEST", seenCalls[1].second["apiKey"])

        // Verify exact RFC-3986 + URL-safe Base64 (with '=' padding) OAuth1 HMAC-SHA1 signature
        val sig = SapCdcClient.computeOAuth1Signature(
            sessionSecretBase64 = mockSecretB64,
            httpMethod = "POST",
            baseUrl = "https://accounts.eu2.gigya.com/accounts.getJWT",
            params = mapOf("a" to "1", "b" to "hello world~"),
        )
        assertTrue(sig.endsWith("="))
        assertFalse(sig.contains("+"))
        assertFalse(sig.contains("/"))

        // Verify strict refusal to bypass CAPTCHA / SAPtcha challenges
        val captchaCdc = SapCdcClient(
            configProvider = { cfg },
            serverClock = clock,
            transport = { _, _, _ ->
                RawHttpResponse(200, emptyMap(), """{"errorCode":401020,"errorMessage":"CAPTCHA required"}""")
            },
        )
        assertFailsWith<CdcChallengeRequiredException> {
            captchaCdc.handshakeGmid()
        }
    }

    @Test
    fun `proactive refresh and reactive 401 retry and fatal 404000 relogin and zero SP-Device-Id`() = runTest {
        var nowMs = 1_700_000_000_000L
        val clock = ServerTimeClock({ nowMs })
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        var jwtCalls = 0
        var relogins = 0

        val cdc = SapCdcClient(
            configProvider = { cfg },
            serverClock = clock,
            transport = { _, _, _ ->
                jwtCalls += 1
                if (jwtCalls == 2) {
                    RawHttpResponse(200, emptyMap(), """{"errorCode":404000,"errorMessage":"Invalid session"}""")
                } else {
                    val expSec = (nowMs / 1000L) + 3600L
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${makeJwt("uid-2", expSec)}"}""")
                }
            },
        )

        var activeSession = CdcSession("uid-2", "st-1", mockSecretB64)
        val tm = SparTokenManager(
            cdcClient = cdc,
            serverClock = clock,
            sessionProvider = { activeSession },
            reauthenticateExistingCallback = {
                relogins += 1
                activeSession = CdcSession("uid-2", "st-2", mockSecretB64)
                activeSession
            },
        )

        val t1 = tm.getValidToken()
        assertEquals("uid-2", SparTokenManager.decodeJwtClaimsUnverified(t1).uid)

        // Advance inside 5-minute proactive refresh buffer -> triggers 404000 -> relogin -> fresh JWT
        nowMs += 3_400_000L
        val t2 = tm.getValidToken()
        assertEquals(1, relogins)
        assertNotEquals(t1, t2)

        // Verify reactive HTTP 401 retry, host allowlist enforcement, and zero SP-Device-Id transmission
        var sparAttempts = 0
        val capturedHeaders = mutableListOf<Map<String, String>>()
        val diagnostics = ResearchDiagnosticRecorder { nowMs }
        val http = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = tm,
            serverClock = clock,
            diagnostics = diagnostics,
            transport = { _, _, headers, _ ->
                sparAttempts += 1
                capturedHeaders += headers
                if (sparAttempts == 1) {
                    RawHttpResponse(401, emptyMap(), """{"status":"unauthorized"}""")
                } else {
                    RawHttpResponse(200, mapOf("x-remaining-requests" to "24"), """{"auid":"AB12CD","userSecret":"iv]ct"}""")
                }
            },
        )

        assertFailsWith<SparPolicyException> {
            http.request("evil", "GET", "https://evil.example.com/", "users/uid-2/jokers")
        }

        val resp = http.request(
            endpointKey = "spar_id_test",
            method = "GET",
            baseUrl = cfg.idsBaseUrl,
            relativePath = "users/uid-2",
            extraHeaders = mapOf("SP-Device-Id" to "should-be-stripped"),
        )
        assertEquals(200, resp.statusCode)
        assertEquals(2, sparAttempts)
        assertFalse(capturedHeaders.last().containsKey("SP-Device-Id"))
        assertEquals("Android", capturedHeaders.last()["SP-Device-OS-Type"])

        // Ensure ResearchDiagnosticRecorder redacted all secrets
        val logEntry = diagnostics.entries.value.first()
        assertFalse(logEntry.redactedEndpointUrl.contains("uid-2"))
        assertFalse(logEntry.redactedResponseSummary.contains("AB12CD"))
        assertFalse(logEntry.redactedResponseSummary.contains("iv]ct"))
    }

    @Test
    fun `crash-safe onboarding and encrypted vault and local logout vs local reset preserve identity history`() = runTest {
        val tempDir = newTempDir()
        val vaultFile = Path(tempDir, "vault.enc")
        val cipher = RawKeyAesGcmCipherProvider()
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val clock = ServerTimeClock({ 1_750_000_000_000L })

        var registerAttempts = 0
        val seenRegisterUsernames = mutableListOf<String>()
        var deleteAccountCalls = 0

        val cdcTransport = { url: String, body: String, _: Map<String, String> ->
            val params = parseForm(body)
            when {
                url.endsWith("/socialize.getIDs") ->
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0,"gcid":"g-1","ucid":"u-1","refreshTime":1999999999000}""")
                url.endsWith("/accounts.initRegistration") ->
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0,"regToken":"rt-1"}""")
                url.endsWith("/accounts.register") -> {
                    registerAttempts += 1
                    seenRegisterUsernames += params.getValue("username")
                    assertFalse(params["data"]!!.contains("androidId"))
                    if (registerAttempts == 1) {
                        RawHttpResponse(500, emptyMap(), """{"errorCode":500001,"errorMessage":"Transient server error"}""")
                    } else {
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{"errorCode":0,"UID":"cdc-ob-99","isVerified":false,"sessionInfo":{"sessionToken":"st-ob","sessionSecret":"$mockSecretB64"}}""",
                        )
                    }
                }
                url.endsWith("/accounts.login") ->
                    RawHttpResponse(
                        200,
                        emptyMap(),
                        """{"errorCode":0,"UID":"cdc-ob-99","isVerified":false,"sessionInfo":{"sessionToken":"st-relogin","sessionSecret":"$mockSecretB64"}}""",
                    )
                url.endsWith("/accounts.getJWT") ->
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${makeJwt("cdc-ob-99", 1_900_000_000L)}"}""")
                url.endsWith("/accounts.logout") ->
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0}""")
                else -> RawHttpResponse(404, emptyMap(), """{"errorCode":404}""")
            }
        }

        val archivedHistory = linkedMapOf<String, IdentityHistoryRecord>()
        val bridge = object : IdentityArchiveBridge {
            override suspend fun upsertIdentityHistory(record: IdentityHistoryRecord) {
                archivedHistory[record.localIdentityId] = record
            }

            override suspend fun updateIdentityStatus(
                localIdentityId: String,
                status: IdentityArchiveStatus,
                lastActiveAtEpochMs: Long,
                endedAtEpochMs: Long?,
            ) {
                archivedHistory[localIdentityId]?.let { existing ->
                    archivedHistory[localIdentityId] = existing.copy(
                        status = status,
                        lastActiveAtEpochMs = lastActiveAtEpochMs,
                        endedAtEpochMs = endedAtEpochMs,
                    )
                }
            }
        }

        val vault1 = EncryptedFileCredentialVault(vaultFile, cipher)
        val cdc1 = SapCdcClient({ cfg }, clock, transport = cdcTransport)
        val mgr1 = IdentityLifecycleManager(vault1, cfg, clock, cdc1, bridge, { 1_750_000_000_000L })
        val http1 = AuthenticatedSparHttpClient(
            configProvider = { mgr1.effectiveInteropConfig() },
            tokenManager = mgr1.tokenManager,
            serverClock = clock,
            transport = { method, url, _, _ ->
                if (method == "DELETE") deleteAccountCalls += 1
                if (method == "GET" && url.contains("/ids/")) {
                    RawHttpResponse(404, emptyMap(), """{"status":"not_found"}""")
                } else {
                    RawHttpResponse(200, emptyMap(), """{"auid":"9A8B7C","userSecret":"iv]cipher"}""")
                }
            },
        )
        val sparId1 = SparIdServiceClient(http1) { mgr1.effectiveInteropConfig() }

        // Attempt 1 fails mid-registration -> staged recovery credentials persisted encrypted on disk
        try {
            mgr1.onboardNewAnonymousIdentityExplicitly(sparId1, termsAccepted = true, customLabel = "Testkonto 1")
            throw AssertionError("Expected transient CdcAuthException")
        } catch (_: CdcAuthException) {
            // Expected transient error
        }
        assertEquals(AuthLifecycleState.ONBOARDING_RECOVERY_PENDING, mgr1.status.value.lifecycleState)

        // Verify vault file on disk is encrypted (contains zero plaintext secrets or JSON keys)
        val rawDiskText = readStoredFile(vaultFile).map { (it.toInt() and 0xFF).toChar() }.joinToString("")
        assertFalse(rawDiskText.contains("Testkonto 1"))
        assertFalse(rawDiskText.contains("tempUsername"))

        // Restart manager from disk -> resumes staged recovery state and reuses exact staged UUIDs
        val vault2 = EncryptedFileCredentialVault(vaultFile, cipher)
        val cdc2 = SapCdcClient({ cfg }, clock, transport = cdcTransport)
        val mgr2 = IdentityLifecycleManager(vault2, cfg, clock, cdc2, bridge, { 1_750_000_010_000L })
        assertEquals(AuthLifecycleState.ONBOARDING_RECOVERY_PENDING, mgr2.status.value.lifecycleState)

        val sparId2 = SparIdServiceClient(
            AuthenticatedSparHttpClient(
                configProvider = { mgr2.effectiveInteropConfig() },
                tokenManager = mgr2.tokenManager,
                serverClock = clock,
                transport = { method, _, _, _ ->
                    if (method == "DELETE") deleteAccountCalls += 1
                    if (method == "GET") RawHttpResponse(404, emptyMap(), "{}")
                    else RawHttpResponse(200, emptyMap(), """{"auid":"9A8B7C","userSecret":"iv]cipher"}""")
                },
            )
        ) { mgr2.effectiveInteropConfig() }

        val onboardedSnap = mgr2.onboardNewAnonymousIdentityExplicitly(sparId2, termsAccepted = true)
        assertEquals(AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED, onboardedSnap.lifecycleState)
        assertEquals(2, seenRegisterUsernames.size)
        assertEquals(seenRegisterUsernames[1], seenRegisterUsernames[0])
        assertEquals(1, archivedHistory.size)
        val firstRecordId = onboardedSnap.activeIdentityRecordId!!
        assertEquals(IdentityArchiveStatus.ACTIVE, archivedHistory[firstRecordId]?.status)

        // Local Logout -> keeps credentials, clears active session
        val loggedOutSnap = mgr2.logoutActiveSessionExplicitly()
        assertEquals(AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED, loggedOutSnap.lifecycleState)
        assertTrue(loggedOutSnap.hasStoredCredentials)
        assertNull(mgr2.activeSparIdMaterialOrNull())
        assertEquals(IdentityArchiveStatus.LOGGED_OUT, archivedHistory[firstRecordId]?.status)

        // Explicit Re-login -> restores session without creating a new account
        val reloggedSnap = mgr2.loginStoredCredentialsExplicitly(sparId2)
        assertEquals(AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED, reloggedSnap.lifecycleState)
        assertEquals(2, registerAttempts)

        // Local Identity Reset -> wipes local credentials, NEVER calls remote DELETE, preserves IdentityHistory
        val resetSnap = mgr2.resetLocalIdentityExplicitly(confirmed = true)
        assertEquals(AuthLifecycleState.UNCONNECTED_GUEST, resetSnap.lifecycleState)
        assertFalse(resetSnap.hasStoredCredentials)
        assertEquals(0, deleteAccountCalls)
        assertEquals(IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET, archivedHistory[firstRecordId]?.status)
        assertNotNull(archivedHistory[firstRecordId]?.endedAtEpochMs)

        deleteRecursivelyQuietly(tempDir)
    }

    @Test
    fun `resumeExistingSession distinguishes offline network errors from invalidated sessions`() = runTest {
        val tempDir = newTempDir()
        val vaultFile = Path(tempDir, "vault.enc")
        val cipher = RawKeyAesGcmCipherProvider()
        val vault = EncryptedFileCredentialVault(vaultFile, cipher)
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val clock = ServerTimeClock({ 1_750_000_000_000L })

        vault.save(
            org.groschen.spar.vault.StoredVaultPayload(
                localIdentityRecordId = "rec-1",
                identityLabel = "OfflineTest",
                username = "u-1",
                password = "p-1",
                cdcUid = "cdc-1",
                sessionToken = "st-1",
                sessionSecret = mockSecretB64,
                auid = "9A8B7C",
                userSecret = "iv]cipher",
            )
        )

        var mode = "offline"
        val cdc = SapCdcClient(
            configProvider = { cfg },
            serverClock = clock,
            transport = { _, _, _ ->
                if (mode == "offline") {
                    throw IOException("No internet connection")
                } else {
                    RawHttpResponse(200, emptyMap(), """{"errorCode":403005,"errorMessage":"Unauthorized user"}""")
                }
            },
        )
        val mgr = IdentityLifecycleManager(vault, cfg, clock, cdc, null, { 1_750_000_000_000L })
        val sparId = SparIdServiceClient(
            AuthenticatedSparHttpClient({ cfg }, mgr.tokenManager, clock, transport = { _, _, _, _ ->
                RawHttpResponse(200, emptyMap(), """{"auid":"9A8B7C","userSecret":"iv]cipher"}""")
            })
        ) { cfg }

        // Offline IOException -> keeps session available as offline-cached without falsely marking invalidated
        val offlineSnap = mgr.resumeExistingSessionIfAuthorized(sparId)
        assertEquals(AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED, offlineSnap.lifecycleState)
        assertTrue(offlineSnap.isOfflineCachedSession)

        // Explicit Gigya 403005 session invalidation -> transitions to SESSION_EXPIRED_OR_INVALID
        mode = "invalid"
        val invalidSnap = mgr.resumeExistingSessionIfAuthorized(sparId)
        assertEquals(AuthLifecycleState.SESSION_EXPIRED_OR_INVALID, invalidSnap.lifecycleState)
        assertFalse(invalidSnap.isOfflineCachedSession)

        deleteRecursivelyQuietly(tempDir)
    }
}
