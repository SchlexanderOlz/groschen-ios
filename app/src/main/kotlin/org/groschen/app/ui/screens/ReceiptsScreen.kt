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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.components.EmptyPlaceholder
import org.groschen.app.ui.components.SmallTag
import org.groschen.app.ui.components.formatEuroCents
import org.groschen.app.ui.dialogs.ManualReceiptDialog
import org.groschen.app.ui.dialogs.ReceiptDetailDialog
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.ArchivedReceiptRecord
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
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
                text = "Kassenbons",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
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
                    Text("Abrufen")
                }
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Erfassen")
                }
            }
        }

        if (!lastSyncNote.isNullOrBlank()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(12.dp),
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
                EmptyPlaceholder(
                    title = "Keine Kassenbons gespeichert",
                    subtitle = "Rufe digitale Bons ab oder erfasse einen Papierbon manuell.",
                )
            }
        } else {
            items(receipts, key = { it.localReceiptId }) { receipt ->
                ReceiptListRow(receipt = receipt, onClick = { selectedReceipt = receipt })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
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
private fun ReceiptListRow(receipt: ArchivedReceiptRecord, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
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
                    text = formatEuroCents(gross, receipt.currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = buildString {
                append(ViennaTime.formatViennaDateTime(receipt.transactionDateEpochMs ?: receipt.archivedAtEpochMs))
                receipt.receiptReference?.let { append(" · #$it") }
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (receipt.duplicateStatus == DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE) {
                SmallTag(label = "Mögliches Duplikat", color = StatusWarning)
            }
            if (receipt.importedToLedger) {
                val saved = receipt.extractedSavingsCents?.let { formatEuroCents(it, receipt.currency) }
                SmallTag(
                    label = if (saved != null) "Erspart: $saved" else "Übernommen",
                    color = StatusSuccess,
                )
            } else {
                SmallTag(label = "Ersparnis offen", color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
}
