package org.groschen.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.vinceglb.filekit.readString
import io.github.vinceglb.filekit.writeString
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The suggested file name of an export is `groschen-backup.json`. */
internal const val BACKUP_FILE_BASE_NAME = "groschen-backup"
internal const val BACKUP_FILE_EXTENSION = "json"

/** What the import dialog offers: JSON files and plain text files (`application/json`, `text/plain` before). */
internal val BACKUP_IMPORT_EXTENSIONS: Set<String> = setOf("json", "txt")

/** The German texts shown when a backup file could not be written or read. */
internal object BackupFileMessages {
    const val EXPORT_WRITE_FAILED =
        "Backup-Export fehlgeschlagen: Die Datei konnte nicht geschrieben werden. Es wurde kein Backup gespeichert."
    const val EXPORT_CONTENT_LOST =
        "Backup-Export fehlgeschlagen: Der Inhalt des Backups ist nicht mehr vorhanden, die Datei ist leer. " +
            "Bitte noch einmal exportieren."
    const val IMPORT_READ_FAILED = "Backup-Import fehlgeschlagen: Die Datei konnte nicht gelesen werden."
    const val IMPORT_EMPTY = "Backup-Import fehlgeschlagen: Die Datei ist leer."
    const val DIALOG_FAILED = "Der Dateidialog konnte nicht geöffnet werden."
}

internal sealed interface BackupFileRead {
    data class Content(val raw: String) : BackupFileRead
    data class Failed(val message: String) : BackupFileRead
}

/**
 * Writes [content] with [write] into the file the user chose. Returns `null` when it worked, otherwise the German
 * text to show. A backup the user believes in and that was never written is data loss, so nothing is swallowed here.
 * Cancellation is not a failure and propagates, but it never interrupts a write that has begun: leaving the screen
 * must not leave half a backup behind.
 */
internal suspend fun writeBackupFile(content: String?, write: suspend (String) -> Unit): String? {
    if (content == null) return BackupFileMessages.EXPORT_CONTENT_LOST
    return try {
        withContext(NonCancellable) { write(content) }
        null
    } catch (exc: Exception) {
        if (exc is CancellationException) throw exc
        BackupFileMessages.EXPORT_WRITE_FAILED
    }
}

/** Reads the chosen file with [read]. A failure or an empty file is a [BackupFileRead.Failed] with the German text. */
internal suspend fun readBackupFile(read: suspend () -> String): BackupFileRead {
    val raw = try {
        read()
    } catch (exc: Exception) {
        if (exc is CancellationException) throw exc
        return BackupFileRead.Failed(BackupFileMessages.IMPORT_READ_FAILED)
    }
    return if (raw.isBlank()) BackupFileRead.Failed(BackupFileMessages.IMPORT_EMPTY) else BackupFileRead.Content(raw)
}

internal class BackupFileHandler(
    /** Opens the save dialog for [json] (`groschen-backup.json`). */
    val export: (json: String) -> Unit,
    /** Opens the file picker for an import. */
    val pickImport: () -> Unit,
)

/**
 * The file dialogs of the backup tab, the same on Android and iOS (FileKit). A cancelled dialog changes nothing, the
 * exported text stays in the view model. A failed write or read goes to [onProblem] with a German text.
 */
@Composable
internal fun rememberBackupFileHandler(
    onImportBackupJson: (String) -> Unit,
    onProblem: (String) -> Unit,
): BackupFileHandler {
    val scope = rememberCoroutineScope()
    val currentOnImport by rememberUpdatedState(onImportBackupJson)
    val currentOnProblem by rememberUpdatedState(onProblem)
    var pendingExportJson by remember { mutableStateOf<String?>(null) }

    val saver = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
        onError = { currentOnProblem(BackupFileMessages.DIALOG_FAILED) },
    ) { file ->
        val content = pendingExportJson
        pendingExportJson = null
        if (file != null) {
            // Undispatched: the write begins before the screen can be left.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                writeBackupFile(content) { file.writeString(it) }?.let { currentOnProblem(it) }
            }
        }
    }

    val picker = rememberFilePickerLauncher(
        type = FileKitType.File(BACKUP_IMPORT_EXTENSIONS),
        onError = { currentOnProblem(BackupFileMessages.DIALOG_FAILED) },
    ) { file ->
        if (file != null) {
            scope.launch {
                when (val read = readBackupFile { file.readString() }) {
                    is BackupFileRead.Content -> currentOnImport(read.raw)
                    is BackupFileRead.Failed -> currentOnProblem(read.message)
                }
            }
        }
    }

    return remember(saver, picker) {
        BackupFileHandler(
            export = { json ->
                pendingExportJson = json
                saver.launch(suggestedName = BACKUP_FILE_BASE_NAME, defaultExtension = BACKUP_FILE_EXTENSION)
            },
            pickImport = { picker.launch() },
        )
    }
}
