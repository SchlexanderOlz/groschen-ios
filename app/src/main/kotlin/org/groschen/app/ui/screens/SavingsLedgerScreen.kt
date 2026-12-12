package org.groschen.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import org.groschen.app.ui.components.EmptyPlaceholder
import org.groschen.app.ui.components.KeyValueLine
import org.groschen.app.ui.components.SectionHeader
import org.groschen.app.ui.components.formatEuroCents
import org.groschen.app.ui.components.toDisplayLabel
import org.groschen.app.ui.dialogs.AddSavingsEntryDialog
import org.groschen.app.ui.dialogs.CorrectionEntryDialog
import org.groschen.app.ui.dialogs.PasteBackupJsonDialog
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.core.ledger.LedgerAnalyticsEngine
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.LedgerBackupImportResult
import org.groschen.core.model.LedgerSnapshotSummary
import org.groschen.core.model.SavingsEntryKind
import org.groschen.core.model.SavingsLedgerEntry
import org.groschen.core.model.ViennaTime

@Composable
fun SavingsLedgerScreen(
    summary: LedgerSnapshotSummary,
    entries: List<SavingsLedgerEntry>,
    lastExportedJson: String?,
    lastImportResult: LedgerBackupImportResult?,
    onAddManualEntry: (amount: String, category: BenefitCategory, store: String, promo: String, bonRef: String, notes: String) -> Unit,
    onSubmitCorrection: (targetEntryId: String, newAmount: String, reason: String) -> Unit,
    onSubmitReversal: (targetEntryId: String, reason: String) -> Unit,
    onGenerateBackup: (onReady: ((String) -> Unit)?) -> Unit,
    onImportBackupJson: (String) -> Unit,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<SavingsLedgerEntry?>(null) }
    var showImportPasteDialog by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val content = pendingExportJson
        if (uri != null && content != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(content.toByteArray(Charsets.UTF_8))
                }
            }
        }
        pendingExportJson = null
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val raw = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.readText()
            }.getOrNull()
            if (!raw.isNullOrBlank()) {
                onImportBackupJson(raw)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sparbuch",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = formatEuroCents(summary.lifetimeTotalCents, summary.currency),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = "${summary.activeEntriesCount} Einträge · ${summary.distinctTripsCount} Einkäufe",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    )
                }
                Button(onClick = { showAddDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Neu")
                }
            }
        }

        val tabs = listOf("Einträge", "Statistik", "Backup")
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, label ->
                Tab(selected = selectedTab == idx, onClick = { selectedTab = idx }, text = { Text(label) })
            }
        }

        when (selectedTab) {
            0 -> SavingsEntriesTab(
                entries = entries,
                onEditEntry = { entry ->
                    if (entry.entryKind == SavingsEntryKind.SAVINGS_RECORD) {
                        editingEntry = entry
                    }
                },
            )
            1 -> SavingsStatsTab(summary = summary)
            2 -> SavingsBackupTab(
                lastExportedJson = lastExportedJson,
                lastImportResult = lastImportResult,
                onExportFile = {
                    onGenerateBackup { exported ->
                        pendingExportJson = exported
                        exportFileLauncher.launch("groschen-backup.json")
                    }
                },
                onPreviewExport = { onGenerateBackup(null) },
                onCopyExport = { json -> clipboard.setText(AnnotatedString(json)) },
                onImportFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain")) },
                onImportPaste = { showImportPasteDialog = true },
            )
        }
    }

    if (showAddDialog) {
        AddSavingsEntryDialog(
            onDismiss = { showAddDialog = false },
            onSave = { amount, cat, store, promo, bonRef, notes ->
                onAddManualEntry(amount, cat, store, promo, bonRef, notes)
                showAddDialog = false
            },
        )
    }

    editingEntry?.let { entry ->
        val effectiveCents = remember(entry, entries) {
            LedgerAnalyticsEngine.effectiveAmountCentsForEntry(entry.entryId, entries)
        }
        CorrectionEntryDialog(
            entry = entry,
            currentEffectiveCents = effectiveCents,
            onDismiss = { editingEntry = null },
            onSubmitCorrection = { newAmount, reason ->
                onSubmitCorrection(entry.entryId, newAmount, reason)
                editingEntry = null
            },
            onSubmitReversal = { reason ->
                onSubmitReversal(entry.entryId, reason)
                editingEntry = null
            },
        )
    }

    if (showImportPasteDialog) {
        PasteBackupJsonDialog(
            onDismiss = { showImportPasteDialog = false },
            onImport = { raw ->
                onImportBackupJson(raw)
                showImportPasteDialog = false
            },
        )
    }
}

@Composable
private fun SavingsEntriesTab(
    entries: List<SavingsLedgerEntry>,
    onEditEntry: (SavingsLedgerEntry) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
    ) {
        if (entries.isEmpty()) {
            item {
                EmptyPlaceholder(
                    title = "Noch keine Einträge",
                    subtitle = "Tippe oben auf „Neu“, um deine erste Ersparnis einzutragen.",
                )
            }
        } else {
            items(entries, key = { it.entryId }) { entry ->
                val isCorrection = entry.entryKind == SavingsEntryKind.TRACEABLE_CORRECTION
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isCorrection) { onEditEntry(entry) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.associatedPromotionTitle ?: entry.storeLabel ?: entry.sourceDescription,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        val dateMs = entry.transactionDateEpochMs ?: entry.recordedAtEpochMs
                        Text(
                            text = buildString {
                                append(ViennaTime.formatViennaDate(dateMs))
                                append(" · ${entry.verificationLevel.toDisplayLabel()}")
                                if (isCorrection) append(" · Korrektur")
                                entry.storeLabel?.let { append(" · $it") }
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (entry.notes.isNotBlank()) {
                            Text(
                                text = entry.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = formatEuroCents(entry.amountCents, entry.currency),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (entry.amountCents >= 0L) StatusSuccess else StatusDanger,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun SavingsStatsTab(summary: LedgerSnapshotSummary) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (summary.activeEntriesCount == 0) {
            item {
                EmptyPlaceholder(
                    title = "Noch keine Statistik",
                    subtitle = "Sobald du Einträge speicherst, erscheinen hier Monats-, Jahres- und Aktionsübersichten.",
                )
            }
            return@LazyColumn
        }

        item {
            StatsCard(title = "Pro Jahr") {
                summary.yearlyStats.forEach { yr ->
                    KeyValueLine(
                        label = "${yr.year} (${yr.tripCount} Einkäufe)",
                        value = formatEuroCents(yr.totalSavingsCents, summary.currency),
                    )
                }
            }
        }

        item {
            StatsCard(title = "Pro Monat") {
                summary.monthlyStats.take(12).forEach { m ->
                    val monthName = Month.of(m.month).getDisplayName(TextStyle.FULL, Locale.GERMAN)
                    KeyValueLine(
                        label = "$monthName ${m.year}",
                        value = formatEuroCents(m.totalSavingsCents, summary.currency),
                    )
                }
            }
        }

        item {
            StatsCard(title = "Nach Aktion") {
                summary.promotionStats.forEach { p ->
                    KeyValueLine(
                        label = "${p.promotionTitle} (${p.entryCount}×)",
                        value = formatEuroCents(p.totalSavingsCents, summary.currency),
                    )
                }
            }
        }

        item {
            StatsCard(title = "Nach Quelle") {
                summary.sourceStats.forEach { s ->
                    KeyValueLine(
                        label = "${s.verificationLevel.toDisplayLabel()} (${s.entryCount}×)",
                        value = formatEuroCents(s.totalSavingsCents, summary.currency),
                    )
                }
            }
        }

        item {
            StatsCard(title = "Letzte Einkäufe") {
                summary.recentTrips.take(15).forEach { trip ->
                    val date = trip.transactionDateEpochMs?.let { ViennaTime.formatViennaDate(it) } ?: "—"
                    KeyValueLine(
                        label = "${trip.storeLabel ?: "Einkauf"} · $date",
                        value = formatEuroCents(trip.totalSavingsCents, summary.currency),
                    )
                }
            }
        }
    }
}

@Composable
private fun SavingsBackupTab(
    lastExportedJson: String?,
    lastImportResult: LedgerBackupImportResult?,
    onExportFile: () -> Unit,
    onPreviewExport: () -> Unit,
    onCopyExport: (String) -> Unit,
    onImportFile: () -> Unit,
    onImportPaste: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(title = "Exportieren")
                    Text(
                        text = "Exportiert alle Ersparnisse, Kassenbons und deine Kontohistorie als JSON-Datei.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onExportFile) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Speichern")
                        }
                        OutlinedButton(onClick = onPreviewExport) {
                            Text("Vorschau")
                        }
                    }
                    if (!lastExportedJson.isNullOrBlank()) {
                        OutlinedButton(onClick = { onCopyExport(lastExportedJson) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Kopieren")
                        }
                        Text(
                            text = lastExportedJson.take(1000) + if (lastExportedJson.length > 1000) "\n…" else "",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        item {
            OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(title = "Importieren")
                    Text(
                        text = "Fügt fehlende Einträge hinzu, ohne bestehende Daten zu überschreiben oder doppelt zu zählen.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onImportFile) {
                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Datei wählen")
                        }
                        OutlinedButton(onClick = onImportPaste) {
                            Text("Einfügen")
                        }
                    }
                    lastImportResult?.let { res ->
                        HorizontalDivider()
                        Text(
                            text = "Importiert: ${res.importedEntriesCount} Einträge, ${res.importedReceiptsCount} Bons " +
                                "(${res.skippedDuplicateEntriesCount} Duplikate übersprungen).",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsCard(title: String, content: @Composable () -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            HorizontalDivider()
            content()
        }
    }
}
