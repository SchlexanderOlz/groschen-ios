package org.groschen.app.ui.screens

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class BackupFilesTest {

    @Test
    fun theSuggestedNameAndTheAcceptedTypesAreTheOnesTheAndroidAppUsed() {
        assertEquals("groschen-backup.json", "$BACKUP_FILE_BASE_NAME.$BACKUP_FILE_EXTENSION")
        assertEquals(setOf("json", "txt"), BACKUP_IMPORT_EXTENSIONS)
    }

    @Test
    fun aSuccessfulWriteHandsTheContentToTheFileAndReportsNothing() = runTest {
        var written: String? = null
        val problem = writeBackupFile("""{"entries":[]}""") { written = it }
        assertNull(problem)
        assertEquals("""{"entries":[]}""", written)
    }

    @Test
    fun aFailedWriteIsReportedInGermanAndNeverSwallowed() = runTest {
        val problem = writeBackupFile("{}") { throw IllegalStateException("disk full") }
        assertEquals(BackupFileMessages.EXPORT_WRITE_FAILED, problem)
        assertTrue(problem!!.contains("fehlgeschlagen"))
    }

    @Test
    fun aWriteWithoutContentIsReportedBecauseTheChosenFileStaysEmpty() = runTest {
        var called = false
        val problem = writeBackupFile(null) { called = true }
        assertEquals(BackupFileMessages.EXPORT_CONTENT_LOST, problem)
        assertEquals(false, called)
    }

    @Test
    fun cancellationDuringTheWritePropagates() = runTest {
        assertFailsWith<CancellationException> {
            writeBackupFile("{}") { throw CancellationException("left the screen") }
        }
    }

    @Test
    fun aSuccessfulReadReturnsTheText() = runTest {
        assertEquals(BackupFileRead.Content("""{"a":1}"""), readBackupFile { """{"a":1}""" })
    }

    @Test
    fun aFailedReadIsReportedInGerman() = runTest {
        val result = readBackupFile { throw IllegalStateException("no access") }
        assertEquals(BackupFileRead.Failed(BackupFileMessages.IMPORT_READ_FAILED), result)
    }

    @Test
    fun anEmptyOrBlankFileIsReportedInsteadOfDoingNothing() = runTest {
        assertEquals(BackupFileRead.Failed(BackupFileMessages.IMPORT_EMPTY), readBackupFile { "" })
        assertEquals(BackupFileRead.Failed(BackupFileMessages.IMPORT_EMPTY), readBackupFile { " \n\t " })
    }

    @Test
    fun cancellationDuringTheReadPropagates() = runTest {
        assertFailsWith<CancellationException> {
            readBackupFile { throw CancellationException("left the screen") }
        }
    }

    /** Leaving the screen cancels its scope. A backup that is being written must still be written completely. */
    @Test
    fun `leaving the screen does not interrupt a write that has begun`() = runTest {
        val begun = CompletableDeferred<Unit>()
        val mayFinish = CompletableDeferred<Unit>()
        var written = ""
        val job = launch {
            writeBackupFile("{backup}") { content ->
                begun.complete(Unit)
                mayFinish.await()
                written = content
            }
        }
        begun.await()
        job.cancel()
        mayFinish.complete(Unit)
        job.join()

        assertEquals("{backup}", written)
    }
}
