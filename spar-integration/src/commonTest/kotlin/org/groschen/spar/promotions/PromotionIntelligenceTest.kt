package org.groschen.spar.promotions

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertIs
import kotlin.io.encoding.Base64
import kotlinx.io.files.Path
import org.groschen.spar.storage.deleteRecursivelyQuietly
import org.groschen.spar.storage.newTempDir
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.PromotionChangeKind
import org.groschen.core.model.RabattmarkerlState
import org.groschen.core.model.StatusAuthority
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient
import kotlin.test.Test

class PromotionIntelligenceTest {

    private val mockSecretB64 = Base64.encode("unit-test-cdc-session-secret-32b".encodeToByteArray())

    private fun makeJwt(uid: String, expSec: Long = 1_900_000_000L): String {
        val header = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .encode("""{"alg":"RS256","typ":"JWT"}""".encodeToByteArray())
        val payload = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .encode(
                buildJsonObject {
                    put("UID", uid)
                    put("exp", expSec)
                    put("iat", 1_700_000_000L)
                }.toString().encodeToByteArray()
            )
        return "$header.$payload.SIG"
    }

    @Test
    fun `parses live Joker and Voucher and Detail and Property and Receipt and 404 Rabattmarkerl responses and tracks diffs truthfully`() = runTest {
        var nowMs = 1_796_905_365_000L // 2026-12-10T12:22:45Z
        val clock = ServerTimeClock({ nowMs })
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val cdc = SapCdcClient(
            configProvider = { cfg },
            serverClock = clock,
            transport = { _, _, _ ->
                RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${makeJwt("cdc-p1")}"}""")
            },
        )
        val tm = SparTokenManager(cdc, clock, { CdcSession("cdc-p1", "tok", mockSecretB64) })

        var jokersPayload = """
            {
              "jokers": [
                {
                  "id": "j_1_26021201",
                  "validTo": "2026-12-12T22:59:59Z",
                  "validFrom": "2026-12-06T23:00:00Z",
                  "promotionType": "joker4",
                  "isScratched": false,
                  "redeemed": false,
                  "transferType": 1
                },
                {
                  "id": "j_2_26021201",
                  "validTo": "2026-12-12T22:59:59Z",
                  "validFrom": "2026-12-06T23:00:00Z",
                  "promotionType": "joker4",
                  "isScratched": false,
                  "redeemed": false,
                  "transferType": 1
                }
              ],
              "image": "https://cdn1.interspar.at/joker.png"
            }
        """.trimIndent()

        val http = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = tm,
            serverClock = clock,
            transport = { method, url, _, body ->
                when {
                    url.endsWith("/features") ->
                        RawHttpResponse(200, emptyMap(), """{"eanCodeScan":true,"designV2Enabled":true}""")
                    url.endsWith("/properties") && method == "GET" ->
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{"printBon":true,"promoAutoRedemption":true,"numberOfSelectedJokers":0,"digitalRabattmarkerl":false}""",
                        )
                    url.endsWith("/properties") && method == "POST" ->
                        RawHttpResponse(200, emptyMap(), body ?: "{}")
                    url.endsWith("/jokers") ->
                        RawHttpResponse(200, emptyMap(), jokersPayload)
                    url.contains("/promotions/jokers/j_1_26021201") ->
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{
                              "transferType": 1,
                              "id": "26021201",
                              "image": "https://cdn1.interspar.at/joker_940.png",
                              "title": "-25% Joker - einfach sparen!",
                              "description": "",
                              "validTo": "2026-12-12T22:59:59Z",
                              "validFrom": "2026-12-06T23:00:00Z",
                              "validAt": "SPAR, EUROSPAR, INTERSPAR, SPAR-Gourmet, MAXIMARKT",
                              "validAtType": ["spar","eurospar","interspar","gourmet","maximarkt"],
                              "redeemable": 1,
                              "conditionsText": "SPAR-Joker gelten auf 1 Stück eines Lebensmittel- oder Getränke-Artikels!",
                              "promotionType": "joker4",
                              "isScratched": false
                            }""",
                        )
                    url.endsWith("/promotions/vouchers") ->
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{
                              "items": [
                                {
                                  "id": "26112510",
                                  "title": "SPAR PREMIUM Radicchio Mix, 150 g",
                                  "description": "",
                                  "priceText": "",
                                  "validFrom": "2026-12-06T23:00:00Z",
                                  "validTo": "2026-12-12T22:59:59Z",
                                  "redeemable": 100,
                                  "validAtType": ["spar","eurospar","interspar","maximarkt"],
                                  "isScratched": false,
                                  "preview": false,
                                  "order": 16164,
                                  "promotionType": "voucher"
                                }
                              ],
                              "voucherSettings": {
                                "hintBoxTitle": "So funktionieren App-Gutscheine",
                                "hintBoxText": "Lassen Sie den SPAR-Code an der Kassa scannen."
                              }
                            }""",
                        )
                    url.endsWith("/promotions/vouchers/26112510") ->
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{
                              "id": "26112510",
                              "screenTitle": "Gutscheindetails",
                              "title": "SPAR PREMIUM Radicchio Mix, 150 g",
                              "description": "",
                              "priceText": "",
                              "priceDescription": "",
                              "preview": false,
                              "validFrom": "2026-12-06T23:00:00Z",
                              "validTo": "2026-12-12T22:59:59Z",
                              "validAt": "SPAR, EUROSPAR, INTERSPAR, Maximarkt",
                              "validAtType": ["spar","eurospar","interspar","maximarkt"],
                              "redeemable": 100,
                              "conditionsText": "Beim Kauf einer Packung SPAR PREMIUM Radicchio Mix, 150 g statt 1,70 mit Gutschein je Packung nur 1,29.",
                              "promotionType": "voucher",
                              "isScratched": false
                            }""",
                        )
                    url.endsWith("/rabattmarkerl/details") ->
                        RawHttpResponse(
                            404,
                            emptyMap(),
                            """{"status":"error","errors":[{"text":"Artikel nicht gefunden.","code":"404"}]}""",
                        )
                    url.contains("public/rabattmarkerl/info") ->
                        RawHttpResponse(204, emptyMap(), "")
                    url.contains("public/joker/terms/0") ->
                        RawHttpResponse(200, emptyMap(), """{"terms":"<html><body><p>Maximal 4 SPAR-Joker pro Tag.</p></body></html>"}""")
                    url.endsWith("/receiptsanddeposits") && method == "GET" ->
                        RawHttpResponse(200, emptyMap(), """{"receipt":[],"banners":{"top":[],"middle":[],"bottom":[]}}""")
                    else -> RawHttpResponse(404, emptyMap(), "{}")
                }
            },
        )

        val service = SparPromotionsService(http, { cfg }, clock)
        val tempDir = newTempDir()
        val repo = PromotionIntelligenceRepository(Path(tempDir, "promos.json"), service, clock)

        // 1. Initial refresh
        val state1 = repo.refreshAllForIdentity("cdc-p1", "ID-TEST0001")
        assertEquals(2, state1.activeJokers.size)
        assertEquals(1, state1.activeVouchers.size)
        assertTrue(state1.officialJokerTermsText!!.contains("Maximal 4 SPAR-Joker pro Tag."))

        // Rabattmarkerl HTTP 404 + public 204 is classified as NoActiveCampaign, NOT an auth/API error
        val rabatt = state1.rabattmarkerlState
        assertIs<RabattmarkerlState.NoActiveCampaign>(rabatt)
        assertTrue((rabatt as RabattmarkerlState.NoActiveCampaign).publicInfoReturned204)

        // 2. Fetch live-verified detail endpoints -> populates conditionsText & validAtText
        val detailedJoker = repo.loadJokerDetail("cdc-p1", "j_1_26021201")
        assertEquals("-25% Joker - einfach sparen!", detailedJoker.detailTitle)
        assertTrue(detailedJoker.conditionsText!!.contains("Lebensmittel- oder Getränke-Artikels"))

        val detailedVoucher = repo.loadVoucherDetail("cdc-p1", "26112510")
        assertTrue(detailedVoucher.conditionsText!!.contains("statt 1,70 mit Gutschein je Packung nur 1,29"))

        // 3. Second refresh: j_1 is SERVER_CONFIRMED redeemed=true, while j_2 disappears before validTo WITHOUT redemption evidence!
        jokersPayload = """
            {
              "jokers": [
                {
                  "id": "j_1_26021201",
                  "validTo": "2026-12-12T22:59:59Z",
                  "validFrom": "2026-12-06T23:00:00Z",
                  "promotionType": "joker4",
                  "isScratched": true,
                  "redeemed": true,
                  "redeemedDate": "2026-12-10T15:00:00Z",
                  "transferType": 1
                }
              ]
            }
        """.trimIndent()
        nowMs += 60_000L
        val state2 = repo.refreshAllForIdentity("cdc-p1", "ID-TEST0001")

        // Previously fetched detailTitle is preserved on j_1
        assertEquals("-25% Joker - einfach sparen!", state2.activeJokers.single().detailTitle)
        assertTrue(state2.activeJokers.single().redeemed)

        // j_2 is preserved in historicalJokers with LOCALLY_INFERRED authority and NEVER marked redeemed!
        assertEquals(1, state2.historicalJokers.size)
        val archivedJ2 = state2.historicalJokers.single()
        assertEquals("j_2_26021201", archivedJ2.id)
        assertFalse(archivedJ2.redeemed)
        assertEquals(StatusAuthority.LOCALLY_INFERRED, archivedJ2.statusAuthority)

        // Verify change timeline records SERVER_CONFIRMED redemption for j_1 and LOCALLY_INFERRED disappearance for j_2
        val j1RedeemEvent = state2.changeTimeline.first {
            it.promotionId == "j_1_26021201" && it.changeKind == PromotionChangeKind.REDEEMED_SERVER_CONFIRMED
        }
        assertEquals(StatusAuthority.SERVER_CONFIRMED, j1RedeemEvent.authority)

        val j2DisappearEvent = state2.changeTimeline.first {
            it.promotionId == "j_2_26021201" && it.changeKind == PromotionChangeKind.DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE
        }
        assertEquals(StatusAuthority.LOCALLY_INFERRED, j2DisappearEvent.authority)

        // 4. Verify read-only GET receiptsanddeposits
        val receiptsRes = service.fetchReceiptsReadOnly("cdc-p1")
        assertTrue(receiptsRes.succeeded)
        assertTrue(receiptsRes.items.isEmpty())

        // 5. Verify manual checkout Joker selection update (0..4 Jokers)
        val updatedProps = repo.updateCheckoutJokerSelection("cdc-p1", autoRedemption = false, selectedJokersCount = 3)
        assertFalse(updatedProps.promoAutoRedemption)
        assertEquals(3, updatedProps.numberOfSelectedJokers)


        // 6. What the refreshes persisted reads back as the very same archive
        val reopened = PromotionIntelligenceRepository(Path(tempDir, "promos.json"), service, clock)
        assertEquals(repo.state.value, reopened.state.value)
        deleteRecursivelyQuietly(tempDir)
    }

    @Test
    fun `fetchReceiptsReadOnly parses verified fields without inventing savings and redacts sensitive fields`() = runTest {
        val clock = ServerTimeClock({ 1_796_905_365_000L })
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val cdc = SapCdcClient(
            configProvider = { cfg },
            serverClock = clock,
            transport = { _, _, _ ->
                RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${makeJwt("cdc-r1")}"}""")
            },
        )
        val tm = SparTokenManager(cdc, clock, { CdcSession("cdc-r1", "tok", mockSecretB64) })
        val http = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = tm,
            serverClock = clock,
            transport = { method, url, _, _ ->
                assertEquals("GET", method)
                assertTrue(url.endsWith("/users/cdc-r1/receiptsanddeposits"))
                RawHttpResponse(
                    200,
                    emptyMap(),
                    """{
                      "receipt": [
                        {
                          "bonId": "BON-9001",
                          "purchaseDate": "2026-12-10T11:15:00Z",
                          "storeName": "EUROSPAR Wien",
                          "totalAmount": "42,80",
                          "totalSavings": 3.25,
                          "auid": "SECRET_AUID_999"
                        },
                        {
                          "bonId": "BON-9002",
                          "purchaseDate": "2026-12-10T16:40:00Z",
                          "storeName": "SPAR Graz",
                          "totalAmount": "12.50"
                        }
                      ],
                      "banners": []
                    }""",
                )
            },
        )

        val service = SparPromotionsService(http, { cfg }, clock)
        val result = service.fetchReceiptsReadOnly("cdc-r1")
        assertTrue(result.succeeded)
        assertEquals(2, result.items.size)

        val first = result.items[0]
        assertEquals("BON-9001", first.receiptReference)
        assertEquals("EUROSPAR Wien", first.storeLabel)
        assertEquals(4280L, first.grossTotalTextOrCents)
        assertEquals(325L, first.serverConfirmedSavingsCents)
        assertFalse(first.redactedItemJson.contains("SECRET_AUID_999"))

        val second = result.items[1]
        assertEquals("BON-9002", second.receiptReference)
        assertEquals(1250L, second.grossTotalTextOrCents)
        // Missing savings field must stay null (never invented!)
        assertNull(second.serverConfirmedSavingsCents)
    }
}
