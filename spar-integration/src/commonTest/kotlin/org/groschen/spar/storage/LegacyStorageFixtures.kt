package org.groschen.spar.storage

/**
 * Files written by the Android code as it was BEFORE the storage moved to common code (phase 6, task 23).
 * Invented data and an invented test key only: no real account, no real key.
 * They must stay byte for byte as they are: the new code has to read them completely.
 */
object LegacyStorageFixtures {
    /** Invented AES-256 test key: byte i is `(i * 7 + 3) and 0xFF`. */
    val testKey: ByteArray = ByteArray(32) { (it * 7 + 3).toByte() }

    /** One envelope `[iv length][iv][ciphertext+tag]` of [ENVELOPE_PLAINTEXT], made with [testKey] by `JvmAesGcmCipherProvider`. */
    const val ENVELOPE_BASE64: String =
        "DNPUumHJ5nYO6LebcWH3YLUBDlyavCL7ATQq/RWbV8kkhTGj5KNkTurBsMfGZkseQWU04cqzJGmumQ=="

    const val ENVELOPE_PLAINTEXT: String = "Fixture-Umlaut \u00e4\u00f6\u00fc \u00df \uD83D\uDE00"

    /** The whole vault file as `EncryptedFileCredentialVault.save` wrote it, encrypted with [testKey]. */
    const val VAULT_FILE_BASE64: String =
        "DPFCRtUhZz9fDIFYuZ1h6uRreJm1CLubrA78yS9zHNgLpjGdoxvrSiFP99vaa7y05+VamGr80Ub3+1RXuEpF4hjidqcm1/0i42oN" +
        "6E+ZU4+wgwq/cNm0dMBOXnbvcVXgq18Bh3X+sjictOgkZ82536h+WiT17ypJ6aoQ5d3Aq37owqnI5eJGHybnnZ8kO6MOhG9dgW+2" +
        "AQndttOU07G93FcDxVeiWlHUtepKlY0nvlvx3vioeGUvt9NSnQbWGCfC7/EugzGfIB6KYZZrD8fYIHr9+w8aPlUfnzeGI+Cq2l0A" +
        "IOLrzS36Neiqijsk+KzA1JbcXe/nC/ORr29sr/o4df7U4Nhf33plEuKKXJZBwa5LYWM60b/jcYbgvncaaX8rCqlMkDF8ITPoKOtW" +
        "7oeKaNcb5W0myrR8dSQk9Lq5sJxNG2EArOOiddR3onaucccss+lpGyDm3FTxSa+zbpd5tYY6Rs7qmv7zDOp83Lk7uaHiIUnPH6mY" +
        "GXGTal1lOzJOnAbSFuPDoOjasAtlPrJeVQpBc+zajSawMm5pmOfHhBU8BIgvwFilwH0Ys9Ltwj2FWFvsNq5RfYWApkt9+8EiiPXG" +
        "2dOrTLYVlY8dMtZaApJ2/k9IFMuB8JVbVjNaw6x1JPqTSSHxduj472vPRcbDKqW6oeHeeTq/T8UF1/PZRJ/ukUK5yzfUHpaAJgLO" +
        "P1tz0ZKifZPID2SfcI+ikePllrOFHtaW9jyj4yNWDYjyOznNRX9K7KPkCCVS4TFr6k56d1DOmLvnRafuXVit3o0JgHBqqHZeFuF/" +
        "igL1e5cIGNPl92+mIXlh9KyPoVlUcO3v9pVC8nEs/EP4wW0rkmdDuHsd32ZU/F05Ejb0YznD8B4nFQgbGmOfQjToYbjSeSq7sKZ/" +
        "HsMQa3IiuyeoVqQQF0e8K8hMKDQUUAexpInBzUSfUiRgIdQYQOChjWJPyjwsh+GEAAGi6PQmkkR+t3gaskum34wQg7u8U/tZ0Fro" +
        "HNFOfaw750MVoMxQ8BnB1KiIaG0ObzUZtMphEBR2hUZr0XanHZnmVVTI4ntnt4gn+zPpT1MMYEsUhSqVgRLgJ1IBqojkRdQAFp0+" +
        "7TUzPiSe0PpEqMEiig6ei7iUdJTx/hmHl/YN0S/f2bFc4ZKVJlKfz7OE4NXtiW6bN/4juqErmnqqMm/mjb+BhX1I5jOM4O8SXkUU" +
        "aCVPIPO11u+K4iJ6PaKxKB/h5g3UAhvQDqFjg+dn1mOQx8lU/+BSlrk35qitfAWuON+ABT4Z"

    /** The promotions archive file as `PromotionIntelligenceRepository` wrote it (two refreshes and one detail load). */
    const val ARCHIVE_JSON: String =
        """{"activeJokers":[{"id":"j_1","promotionType":"joker4","validFromIso":"2026-12-06T23:00:00Z","validToIso":"2026-12-12T22:59:59Z","isScratched":true,"redeemed":true,"redeemedDateIso":"2026-12-10T15:00:00Z","transferType":1,"imageUrl":null,"detailTitle":"Fixture Joker Äpfel","detailDescription":"","conditionsText":"Fixture Bedingungen für 1 Stück","validAtText":"SPAR, EUROSPAR","validAtTypes":["spar","eurospar"],"statusAuthority":"SERVER_CONFIRMED","lifecycleNote":null}],"historicalJokers":[{"id":"j_2","promotionType":"joker4","validFromIso":"2026-12-06T23:00:00Z","validToIso":"2026-12-20T22:59:59Z","isScratched":false,"redeemed":false,"redeemedDateIso":null,"transferType":1,"imageUrl":"https://cdn.example.invalid/joker.png","detailTitle":null,"detailDescription":null,"conditionsText":null,"validAtText":null,"validAtTypes":[],"statusAuthority":"LOCALLY_INFERRED","lifecycleNote":"Nicht mehr in Serverantwort gelistet (kein Einlösenachweis)."}],"activeVouchers":[{"id":"v1","title":"Fixture Gutschein Müsli","description":"","priceText":"","priceDescription":"","validFromIso":"2026-12-06T23:00:00Z","validToIso":"2026-12-15T22:59:59Z","redeemableCount":100,"validAtTypes":["spar"],"validAtText":null,"isScratched":false,"isPreview":false,"order":3,"promotionType":"voucher","thumbnailUrl":null,"detailImageUrl":null,"conditionsText":null,"statusAuthority":"SERVER_CONFIRMED"}],"historicalVouchers":[],"voucherHintSettings":{"hintBoxTitle":"Fixture Hinweis","hintBoxText":"Fixture Text","teaserVerticalText":null},"rabattmarkerlState":{"type":"org.groschen.core.model.RabattmarkerlState.NoActiveCampaign","httpStatus":404,"serverMessage":"nicht gefunden","publicInfoReturned204":true,"digitalCollectingPropertyEnabled":false,"observedAtEpochMs":1796905365000},"checkoutProperties":{"printBon":true,"promoAutoRedemption":true,"numberOfSelectedJokers":2,"digitalRabattmarkerl":false},"officialJokerTermsText":"Fixture Joker-Bedingungen.","changeTimeline":[{"eventId":"6d290aee-a67d-4d35-abc8-bf68f18f1f8a","category":"JOKER","promotionId":"j_1","title":"Fixture Joker Äpfel","changeKind":"REDEEMED_SERVER_CONFIRMED","authority":"SERVER_CONFIRMED","summary":"Einlösung vom Server bestätigt am 10.12.2026 16:00","observedAtEpochMs":1796905365000,"identityFingerprint":"ID-FIXTURE01"},{"eventId":"65e94cf6-716c-4b06-a89a-ee80b556049b","category":"JOKER","promotionId":"j_1","title":"Fixture Joker Äpfel","changeKind":"SCRATCH_STATE_CHANGED","authority":"SERVER_CONFIRMED","summary":"Rubbelstatus geändert: false -> true.","observedAtEpochMs":1796905365000,"identityFingerprint":"ID-FIXTURE01"},{"eventId":"f2503289-461d-4c63-9f7f-1ba9f3d048db","category":"JOKER","promotionId":"j_2","title":"-25% SPAR-Joker (joker4)","changeKind":"DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE","authority":"LOCALLY_INFERRED","summary":"Lokal beobachtet: Nicht mehr in Serverantwort vor Ablaufdatum — kein Server-Einlösenachweis vorhanden.","observedAtEpochMs":1796905365000,"identityFingerprint":"ID-FIXTURE01"},{"eventId":"a0ada74c-6c7a-427b-aeba-304a9e55b3c5","category":"JOKER","promotionId":"j_1","title":"-25% SPAR-Joker (joker4)","changeKind":"NEWLY_OBSERVED","authority":"SERVER_CONFIRMED","summary":"Vom Server neu zugewiesen (gültig bis 12.12.2026 23:59).","observedAtEpochMs":1796905365000,"identityFingerprint":"ID-FIXTURE01"},{"eventId":"034e3e9a-8124-4162-9a9c-36e5b5436289","category":"JOKER","promotionId":"j_2","title":"-25% SPAR-Joker (joker4)","changeKind":"NEWLY_OBSERVED","authority":"SERVER_CONFIRMED","summary":"Vom Server neu zugewiesen (gültig bis 20.12.2026 23:59).","observedAtEpochMs":1796905365000,"identityFingerprint":"ID-FIXTURE01"},{"eventId":"8407d2d3-ff1e-407e-b33f-ae9abb9dcf13","category":"VOUCHER","promotionId":"v1","title":"Fixture Gutschein Müsli","changeKind":"NEWLY_OBSERVED","authority":"SERVER_CONFIRMED","summary":"Gutschein vom Server gelistet (gültig bis 15.12.2026 23:59).","observedAtEpochMs":1796905365000,"identityFingerprint":"ID-FIXTURE01"}],"lastRefreshedAtEpochMs":1796905365000,"lastRefreshIdentityFingerprint":"ID-FIXTURE01","qrCodeCheckoutFlag":false}"""
}
