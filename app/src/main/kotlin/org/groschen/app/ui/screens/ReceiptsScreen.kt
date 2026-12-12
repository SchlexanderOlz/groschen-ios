package org.groschen.app.ui.screens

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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.ArchivedReceiptRecord
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.ViennaTime
import org.groschen.spar.identity.IdentityStatusSnapshot

@Composable
fun ReceiptsScreen(
    identityStatus: IdentityStatusSnapshot,
    receipts: List<ArchivedReceiptRecord>,
    isSyncing: Boolean,
    lastSyncNote: String?,
    onSyncReceipts: () -> Unit,
    onArchiveManualReceipt: (ref: String, store: String, gross: String, savings: String, notes: String) -> Unit,
    onConfirmDistinct: (localReceiptId: String, overrideAmount: String?) -> Unit,
    onImportSavings: (localReceiptId: String, amount: String, category: BenefitCategory, promoTitle: String, notes: String) -> Unit,
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var selectedReceipt by remember { mutableStateOf<ArchivedReceiptRecord?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = "Kassenbon-Archiv",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Lokales Archiv & verifizierter Lese-Abruf (GET receiptsanddeposits)",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onSyncReceipts,
                    enabled = !isSyncing && identityStatus.hasActiveCdcSession && identityStatus.sparNetworkEnabled,
                    modifier = Modifier.weight(1f),
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Digital abrufen")
                }
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Bon erfassen")
                }
            }
        }

        if (!lastSyncNote.isNullOrBlank()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(
                        text = lastSyncNote,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        if (receipts.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "Noch keine Kassenbons archiviert",
                    body = "Du kannst digitale Bons über den verifizierten GET-Endpunkt abrufen oder Papier-/Kassenbons jederzeit manuell archivieren. Eine leere Serverantwort löscht niemals lokale Bons.",
                )
            }
        } else {
            items(receipts, key = { it.localReceiptId }) { receipt ->
                ReceiptRowCard(
                    receipt = receipt,
                    onClick = { selectedReceipt = receipt },
                )
            }
        }
    }

    if (showAddDialog) {
        ManualReceiptDialog(
            onDismiss = { showAddDialog = false },
            onSave = { ref, store, gross, savings, notes ->
                onArchiveManualReceipt(ref, store, gross, savings, notes)
                showAddDialog = false
            },
        )
    }

    selectedReceipt?.let { rec ->
        // Keep detail dialog updated if list changed
        val fresh = receipts.firstOrNull { it.localReceiptId == rec.localReceiptId } ?: rec
        ReceiptDetailDialog(
            receipt = fresh,
            onDismiss = { selectedReceipt = null },
            onConfirmDistinct = { override ->
                onConfirmDistinct(fresh.localReceiptId, override)
                selectedReceipt = null
            },
            onImportSavings = { amt, cat, promo, notes ->
                onImportSavings(fresh.localReceiptId, amt, cat, promo, notes)
                selectedReceipt = null
            },
        )
    }
}

@Composable
private fun ReceiptRowCard(receipt: ArchivedReceiptRecord, onClick: () -> Unit) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = receipt.storeLabel ?: "Kassenbon",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                receipt.grossTotalCents?.let { gross ->
                    Text(
                        text = EuroAmount(gross, receipt.currency).formatAustrian(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildString {
                    val dateMs = receipt.transactionDateEpochMs ?: receipt.archivedAtEpochMs
                    append(ViennaTime.formatViennaDateTime(dateMs))
                    receipt.receiptReference?.let { append(" • #$it") }
                    receipt.associatedIdentityFingerprint?.let { append(" • $it") }
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (receipt.duplicateStatus == DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = StatusWarning.copy(alpha = 0.16f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StatusWarning, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Mögliches Duplikat", style = MaterialTheme.typography.labelMedium, color = StatusWarning)
                        }
                    }
                }
                if (receipt.importedToLedger) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = StatusSuccess.copy(alpha = 0.14f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusSuccess, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = receipt.extractedSavingsCents?.let {
                                    "Importiert: ${EuroAmount(it, receipt.currency).formatAustrian()}"
                                } ?: "Ins Archiv übernommen",
                                style = MaterialTheme.typography.labelMedium,
                                color = StatusSuccess,
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = "Ersparnis offen — tippen zum Prüfen",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualReceiptDialog(
    onDismiss: () -> Unit,
    onSave: (ref: String, store: String, gross: String, savings: String, notes: String) -> Unit,
) {
    var ref by remember { mutableStateOf("") }
    var store by remember { mutableStateOf("SPAR") }
    var gross by remember { mutableStateOf("") }
    var savings by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kassenbon archivieren") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = store,
                    onValueChange = { store = it },
                    label = { Text("Filiale / Markt") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ref,
                    onValueChange = { ref = it },
                    label = { Text("Bon-Nummer (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = gross,
                    onValueChange = { gross = it },
                    label = { Text("Gesamtbetrag in € (optional, z. B. 28,40)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = savings,
                    onValueChange = { savings = it },
                    label = { Text("Bestätigte Ersparnis in € (optional, z. B. 3,15)") },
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
            Button(onClick = { onSave(ref, store, gross, savings, notes) }) {
                Text("Archivieren")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun ReceiptDetailDialog(
    receipt: ArchivedReceiptRecord,
    onDismiss: () -> Unit,
    onConfirmDistinct: (overrideAmount: String?) -> Unit,
    onImportSavings: (amount: String, category: BenefitCategory, promoTitle: String, notes: String) -> Unit,
) {
    var savingsAmount by remember {
        mutableStateOf(
            receipt.extractedSavingsCents?.let { "%.2f".format(it / 100.0).replace('.', ',') } ?: ""
        )
    }
    var category by remember { mutableStateOf(BenefitCategory.JOKER) }
    var promoTitle by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(receipt.storeLabel ?: "Kassenbon-Details") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Datum: ${ViennaTime.formatViennaDateTime(receipt.transactionDateEpochMs ?: receipt.archivedAtEpochMs)}")
                receipt.receiptReference?.let { Text("Referenz: #$it") }
                receipt.grossTotalCents?.let { Text("Einkaufssumme: ${EuroAmount(it, receipt.currency).formatAustrian()}") }
                Text("Fingerabdruck: ${receipt.contentFingerprint.take(12)}…", style = MaterialTheme.typography.labelMedium)
                Text("Status: ${receipt.duplicateStatus.name}", style = MaterialTheme.typography.labelMedium)

                if (receipt.duplicateStatus == DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE) {
                    HorizontalDivider()
                    Text(
                        text = "Dieser Bon ähnelt einem bestehenden Eintrag und wurde sicherheitshalber nicht automatisch doppelt gezählt.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = StatusWarning,
                    )
                    Button(onClick = { onConfirmDistinct(savingsAmount.takeIf { it.isNotBlank() }) }) {
                        Text("Als eigenständigen Einkauf bestätigen")
                    }
                } else if (!receipt.importedToLedger) {
                    HorizontalDivider()
                    Text("Ersparnis ins Spararchiv übernehmen", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = savingsAmount,
                        onValueChange = { savingsAmount = it },
                        label = { Text("Ersparnis in € (z. B. 2,50)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(BenefitCategory.JOKER, BenefitCategory.VOUCHER, BenefitCategory.MANUAL_OR_OTHER).forEach { cat ->
                            FilterChip(
                                selected = category == cat,
                                onClick = { category = cat },
                                label = {
                                    Text(
                                        when (cat) {
                                            BenefitCategory.JOKER -> "Joker"
                                            BenefitCategory.VOUCHER -> "Gutschein"
                                            else -> "Sonstig"
                                        }
                                    )
                                },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = promoTitle,
                        onValueChange = { promoTitle = it },
                        label = { Text("Aktion (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notiz (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { onImportSavings(savingsAmount, category, promoTitle, notes) }) {
                        Text("Ersparnis importieren")
                    }
                }

                HorizontalDivider()
                Text("Redigierte Nutzdaten:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = receipt.redactedPayloadJson,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}
