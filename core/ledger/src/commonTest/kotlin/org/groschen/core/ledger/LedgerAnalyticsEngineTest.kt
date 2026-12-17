package org.groschen.core.ledger

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Duplicate detection for receipts that are already archived depends on these exact fingerprints.
 * Expected values were calculated independently as the first 16 bytes (hex) of SHA-256 over the
 * canonical string `ref|minuteBucket|store|gross|savings`.
 */
class LedgerAnalyticsEngineTest {

    @Test
    fun receiptFingerprintMatchesIndependentlyCalculatedValue() {
        assertEquals(
            "7075eb1aaf0b49c87280f262a88b773e",
            LedgerAnalyticsEngine.computeReceiptFingerprint(
                receiptReference = "ref-1",
                transactionDateEpochMs = 29_166_666L * 60_000L,
                storeLabel = "interspar graz",
                grossTotalCents = 1_245L,
                extractedSavingsCents = 200L,
            ),
        )
    }

    @Test
    fun receiptFingerprintOfAllNullArgumentsMatchesIndependentlyCalculatedValue() {
        assertEquals(
            "c01c73a993fd2fa8db175201bcd5c20e",
            LedgerAnalyticsEngine.computeReceiptFingerprint(
                receiptReference = null,
                transactionDateEpochMs = null,
                storeLabel = null,
                grossTotalCents = null,
                extractedSavingsCents = null,
            ),
        )
    }
}
