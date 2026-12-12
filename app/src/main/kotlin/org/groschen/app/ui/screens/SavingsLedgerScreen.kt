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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.core.ledger.LedgerAnalyticsEngine
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.LedgerBackupImportResult
import org.groschen.core.model.LedgerSnapshotSummary
import org.groschen.core.model.SavingsEntryKind
import org.groschen.core.model.SavingsLedgerEntry
import org.groschen.core.model.SavingsVerificationLevel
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
    var pendingExportJsonForFile by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val content = pendingExportJsonForFile
        if (uri != null && content != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(content.toByteArray(Charsets.UTF_8))
                }
            }
        }
        pendingExportJsonForFile = null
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
        // Hero Lifetime Savings Header
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            shape = RoundedCornerShape(20.dp),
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
                        text = "Lebenszeit-Spararchiv",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = EuroAmount(summary.lifetimeTotalCents, summary.currency).formatAustrian(),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = "${summary.activeEntriesCount} Einträge • ${summary.distinctTripsCount} Einkäufe • ${summary.correctionEntriesCount} Korrekturen",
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
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label) },
                )
            }
        }

        when (selectedTab) {
            0 -> EntriesTab(
                entries = entries,
                onEntryClick = { entry ->
                    if (entry.entryKind == SavingsEntryKind.SAVINGS_RECORD) {
                        editingEntry = entry
                    }
                },
            )
            1 -> StatisticsTab(summary = summary)
            2 -> BackupTab(
                lastExportedJson = lastExportedJson,
                lastImportResult = lastImportResult,
                onExportToFile = {
                    onGenerateBackup { exported ->
                        pendingExportJsonForFile = exported
                        exportFileLauncher.launch("groschen-spararchiv-backup.json")
                    }
                },
                onGeneratePreview = { onGenerateBackup(null) },
                onCopyExport = { json -> clipboard.setText(AnnotatedString(json)) },
                onImportFromFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain")) },
                onImportFromPaste = { showImportPasteDialog = true },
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
        val currentEffective = remember(entry, entries) {
            LedgerAnalyticsEngine.effectiveAmountCentsForEntry(entry.entryId, entries)
        }
        CorrectionEntryDialog(
            entry = entry,
            currentEffectiveCents = currentEffective,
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
private fun EntriesTab(
    entries: List<SavingsLedgerEntry>,
    onEntryClick: (SavingsLedgerEntry) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (entries.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "Noch keine Spar-Einträge",
                    body = "Tippe oben auf „Neu“, um deine erste Ersparnis festzuhalten. Alle Einträge bleiben dauerhaft lokal gespeichert — auch nach Identitäts-Resets.",
                )
            }
        } else {
            items(entries, key = { it.entryId }) { entry ->
                val isCorrection = entry.entryKind == SavingsEntryKind.TRACEABLE_CORRECTION
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isCorrection) { onEntryClick(entry) },
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.associatedPromotionTitle ?: entry.storeLabel ?: entry.sourceDescription,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = buildString {
                                        append(ViennaTime.formatViennaDateTime(entry.transactionDateEpochMs ?: entry.recordedAtEpochMs))
                                        append(" • ${sourceLabel(entry.verificationLevel)}")
                                        entry.storeLabel?.let { append(" • $it") }
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = EuroAmount(entry.amountCents, entry.currency).formatAustrian(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (entry.amountCents >= 0L) StatusSuccess else StatusDanger,
                                )
                                if (!isCorrection) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(12.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Spacer(Modifier.width(3.dp))
                                        Text(
                                            text = "Korrigieren",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        if (isCorrection) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Nachvollziehbare Korrektur${entry.notes.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (entry.notes.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = entry.notes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatisticsTab(summary: LedgerSnapshotSummary) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Yearly summary
        item {
            StatsSectionCard(title = "Jahresübersicht (Europe/Vienna)") {
                if (summary.yearlyStats.isEmpty()) {
                    Text("Noch keine Daten", style = MaterialTheme.typography.bodyMedium)
                } else {
                    summary.yearlyStats.forEach { yr ->
                        StatKeyValueRow(
                            label = "${yr.year} (${yr.tripCount} Einkäufe)",
                            value = EuroAmount(yr.totalSavingsCents, summary.currency).formatAustrian(),
                        )
                    }
                }
            }
        }

        // Monthly summary
        item {
            StatsSectionCard(title = "Monatsübersicht (Europe/Vienna)") {
                if (summary.monthlyStats.isEmpty()) {
                    Text("Noch keine Daten", style = MaterialTheme.typography.bodyMedium)
                } else {
                    summary.monthlyStats.take(12).forEach { m ->
                        val monthName = Month.of(m.month).getDisplayName(TextStyle.FULL, Locale.GERMAN)
                        StatKeyValueRow(
                            label = "$monthName ${m.year} (${m.tripCount} Einkäufe)",
                            value = EuroAmount(m.totalSavingsCents, summary.currency).formatAustrian(),
                        )
                    }
                }
            }
        }

        // By Promotion
        item {
            StatsSectionCard(title = "Ersparnis nach Aktion / Vorteil") {
                if (summary.promotionStats.isEmpty()) {
                    Text("Noch keine Daten", style = MaterialTheme.typography.bodyMedium)
                } else {
                    summary.promotionStats.forEach { p ->
                        StatKeyValueRow(
                            label = "${p.promotionTitle} (${p.entryCount}×)",
                            value = EuroAmount(p.totalSavingsCents, summary.currency).formatAustrian(),
                        )
                    }
                }
            }
        }

        // By Record Source / Provenance
        item {
            StatsSectionCard(title = "Ersparnis nach Herkunft / Nachweis") {
                if (summary.sourceStats.isEmpty()) {
                    Text("Noch keine Daten", style = MaterialTheme.typography.bodyMedium)
                } else {
                    summary.sourceStats.forEach { s ->
                        StatKeyValueRow(
                            label = "${sourceLabel(s.verificationLevel)} (${s.entryCount}×)",
                            value = EuroAmount(s.totalSavingsCents, summary.currency).formatAustrian(),
                        )
                    }
                }
            }
        }

        // Per Shopping Trip
        item {
            StatsSectionCard(title = "Letzte Einkäufe") {
                if (summary.recentTrips.isEmpty()) {
                    Text("Noch keine Einkäufe", style = MaterialTheme.typography.bodyMedium)
                } else {
                    summary.recentTrips.take(15).forEach { trip ->
                        val dateText = trip.transactionDateEpochMs?.let { ViennaTime.formatViennaDate(it) } ?: "—"
                        StatKeyValueRow(
                            label = "${trip.storeLabel ?: "Einkauf"} • $dateText",
                            value = EuroAmount(trip.totalSavingsCents, summary.currency).formatAustrian(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupTab(
    lastExportedJson: String?,
    lastImportResult: LedgerBackupImportResult?,
    onExportToFile: () -> Unit,
    onGeneratePreview: () -> Unit,
    onCopyExport: (String) -> Unit,
    onImportFromFile: () -> Unit,
    onImportFromPaste: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Export (Versioniertes JSON)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Dein persönliches Spararchiv verlässt das Gerät niemals automatisch. Du kannst jederzeit ein portables JSON-Backup erstellen.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onExportToFile) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Als Datei speichern")
                        }
                        OutlinedButton(onClick = onGeneratePreview) {
                            Text("Vorschau")
                        }
                    }
                    if (!lastExportedJson.isNullOrBlank()) {
                        OutlinedButton(onClick = { onCopyExport(lastExportedJson) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("JSON kopieren")
                        }
                        Text(
                            text = lastExportedJson.take(1200) + if (lastExportedJson.length > 1200) "\n…" else "",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Import & Wiederherstellung", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Atomarer Import mit Duplikatschutz: Bestehende historische Einträge werden niemals überschrieben oder doppelt gezählt.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onImportFromFile) {
                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("JSON-Datei laden")
                        }
                        OutlinedButton(onClick = onImportFromPaste) {
                            Text("JSON einfügen")
                        }
                    }
                    lastImportResult?.let { res ->
                        HorizontalDivider()
                        Text(
                            text = "Letzter Import (Schema v${res.schemaVersion}):\n" +
                                "• Einträge: ${res.importedEntriesCount} neu, ${res.skippedDuplicateEntriesCount} Duplikate übersprungen\n" +
                                "• Kassenbons: ${res.importedReceiptsCount} neu, ${res.skippedDuplicateReceiptsCount} übersprungen\n" +
                                "• Identitäten: ${res.importedIdentitiesCount} neu, ${res.skippedExistingIdentitiesCount} vorhanden",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (res.warnings.isNotEmpty()) {
                            Text(
                                text = "Hinweise:\n" + res.warnings.joinToString("\n") { "- $it" },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsSectionCard(title: String, content: @Composable () -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun StatKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(text = value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AddSavingsEntryDialog(
    onDismiss: () -> Unit,
    onSave: (amount: String, category: BenefitCategory, store: String, promo: String, bonRef: String, notes: String) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(BenefitCategory.JOKER) }
    var store by remember { mutableStateOf("SPAR") }
    var promo by remember { mutableStateOf("") }
    var bonRef by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ersparnis erfassen") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("Ersparnis in € (z. B. 4,25)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        BenefitCategory.JOKER to "Joker",
                        BenefitCategory.VOUCHER to "Gutschein",
                        BenefitCategory.RABATTMARKERL to "Markerl",
                        BenefitCategory.MANUAL_OR_OTHER to "Sonstig",
                    ).forEach { (cat, label) ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = store,
                    onValueChange = { store = it },
                    label = { Text("Filiale (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = promo,
                    onValueChange = { promo = it },
                    label = { Text("Aktion / Vorteil (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = bonRef,
                    onValueChange = { bonRef = it },
                    label = { Text("Kassenbon-Referenz (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notiz (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(amount, category, store, promo, bonRef, notes) }) {
                Text("Speichern")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun CorrectionEntryDialog(
    entry: SavingsLedgerEntry,
    currentEffectiveCents: Long,
    onDismiss: () -> Unit,
    onSubmitCorrection: (newAmount: String, reason: String) -> Unit,
    onSubmitReversal: (reason: String) -> Unit,
) {
    var newAmount by remember {
        mutableStateOf("%.2f".format(currentEffectiveCents / 100.0).replace('.', ','))
    }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nachvollziehbare Korrektur") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Aktueller effektiver Betrag: ${EuroAmount(currentEffectiveCents, entry.currency).formatAustrian()}\n" +
                        "Der Originaleintrag bleibt im Verlauf unverändert; Groschen bucht automatisch die exakte Differenz.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = newAmount,
                    onValueChange = { newAmount = it },
                    label = { Text("Neuer Betrag in €") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Begründung (Pflichtfeld)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (currentEffectiveCents > 0L) {
                    OutlinedButton(
                        onClick = { onSubmitReversal(reason.ifBlank { "Manuelle Stornierung" }) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Vollständig stornieren (auf € 0,00)", color = StatusDanger)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSubmitCorrection(newAmount, reason) }) {
                Text("Korrektur buchen")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun PasteBackupJsonDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    var rawJson by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup-JSON einfügen") },
        text = {
            OutlinedTextField(
                value = rawJson,
                onValueChange = { rawJson = it },
                label = { Text("Groschen Backup JSON") },
                minLines = 6,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onImport(rawJson) }, enabled = rawJson.isNotBlank()) {
                Text("Importieren")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

private fun sourceLabel(level: SavingsVerificationLevel): String = when (level) {
    SavingsVerificationLevel.SERVER_CONFIRMED -> "API-bestätigt"
    SavingsVerificationLevel.RECEIPT_DERIVED -> "Kassenbon"
    SavingsVerificationLevel.MANUALLY_ENTERED -> "Manuell"
}
