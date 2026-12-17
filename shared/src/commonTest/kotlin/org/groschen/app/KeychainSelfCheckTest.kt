package org.groschen.app

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeychainSelfCheckTest {

    private class FakeKeychain(
        val addStatus: Int = 0,
        val readStatus: Int = 0,
        val deleteStatus: Int = 0,
        val corruptOnRead: Boolean = false,
    ) : SelfCheckKeychain {
        var stored: ByteArray? = null
        val calls = mutableListOf<String>()

        override fun delete(): Int {
            calls += "delete"
            val had = stored != null
            stored = null
            return if (deleteStatus != 0) deleteStatus else if (had) 0 else ERR_SEC_ITEM_NOT_FOUND
        }

        override fun add(data: ByteArray): Int {
            calls += "add"
            if (addStatus != 0) return addStatus
            stored = data.copyOf()
            return 0
        }

        override fun read(): SelfCheckRead {
            calls += "read"
            if (readStatus != 0) return SelfCheckRead(readStatus, null)
            val data = stored?.copyOf()
            if (corruptOnRead && data != null) data[0] = (data[0] + 1).toByte()
            return SelfCheckRead(0, data)
        }
    }

    private val testBytes = ByteArray(32) { it.toByte() }

    @Test
    fun aWorkingKeychainPrintsOkAndLeavesNothingBehind() {
        val keychain = FakeKeychain()
        assertEquals("GROSCHEN_KEYCHAIN_SELFCHECK OK", KeychainSelfCheck.run(keychain, testBytes))
        assertEquals(null, keychain.stored)
        assertEquals(listOf("delete", "add", "read", "delete"), keychain.calls)
    }

    @Test
    fun aLeftoverEntryOfAnEarlierRunDoesNotMakeTheCheckFail() {
        val keychain = FakeKeychain().also { it.stored = byteArrayOf(9, 9) }
        assertEquals("GROSCHEN_KEYCHAIN_SELFCHECK OK", KeychainSelfCheck.run(keychain, testBytes))
    }

    @Test
    fun aFailedWriteReportsItsStatusAndStillTriesToClean() {
        val keychain = FakeKeychain(addStatus = -34018)
        assertEquals("GROSCHEN_KEYCHAIN_SELFCHECK FAILED -34018", KeychainSelfCheck.run(keychain, testBytes))
        assertEquals(listOf("delete", "add", "delete"), keychain.calls)
    }

    @Test
    fun aFailedReadReportsItsStatusAndDeletesTheEntry() {
        val keychain = FakeKeychain(readStatus = -25308)
        assertEquals("GROSCHEN_KEYCHAIN_SELFCHECK FAILED -25308", KeychainSelfCheck.run(keychain, testBytes))
        assertEquals(null, keychain.stored)
    }

    @Test
    fun differentBytesAreAFailureWithTheMismatchStatus() {
        val keychain = FakeKeychain(corruptOnRead = true)
        val line = KeychainSelfCheck.run(keychain, testBytes)
        assertEquals("GROSCHEN_KEYCHAIN_SELFCHECK FAILED ${KeychainSelfCheck.MISMATCH_STATUS}", line)
        assertEquals(null, keychain.stored)
    }

    @Test
    fun aFailedFinalDeleteIsAFailure() {
        val keychain = FakeKeychain(deleteStatus = -25244)
        // The first delete (stale entry) is ignored, the last one counts.
        assertEquals("GROSCHEN_KEYCHAIN_SELFCHECK FAILED -25244", KeychainSelfCheck.run(keychain, testBytes))
    }

    @Test
    fun theResultIsExactlyOneLine() {
        val line = KeychainSelfCheck.run(FakeKeychain(), testBytes)
        assertTrue(!line.contains('\n'))
    }

    @Test
    fun theTestEntryNeverUsesTheServiceNameOfTheVault() {
        assertTrue(KeychainSelfCheck.SERVICE != "org.groschen.identity-vault")
        assertTrue(KeychainSelfCheck.SERVICE.startsWith("org.groschen."))
    }

    @Test
    fun theRandomTestBytesDifferBetweenRuns() {
        val a = KeychainSelfCheck.randomTestBytes()
        val b = KeychainSelfCheck.randomTestBytes()
        assertEquals(32, a.size)
        assertTrue(!a.contentEquals(b))
        assertContentEquals(a, a.copyOf())
    }
}
