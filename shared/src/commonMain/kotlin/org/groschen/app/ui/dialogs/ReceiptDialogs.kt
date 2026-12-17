package org.groschen.app.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.components.formatCentsForInput
import org.groschen.app.ui.components.formatEuroCents
import org.groschen.app.ui.components.toDisplayLabel
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.ArchivedReceiptRecord
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.ViennaTime

@Composable
internal fun ManualReceiptDialog(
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
        title = { Text("Kassenbon erfassen") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = store,
                    onValueChange = { store = it },
                    label = { Text("Filiale") },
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
                    label = { Text("Gesamtbetrag in € (z. B. 28,40)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = savings,
                    onValueChange = { savings = it },
                    label = { Text("Ersparnis in € (optional, z. B. 3,15)") },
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
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun ReceiptDetailDialog(
    receipt: ArchivedReceiptRecord,
    onDismiss: () -> Unit,
    onConfirmDistinct: (overrideAmount: String?) -> Unit,
    onImportSavings: (amount: String, category: BenefitCategory, promoTitle: String, notes: String) -> Unit,
) {
    var savingsAmount by remember {
        mutableStateOf(receipt.extractedSavingsCents?.let { formatCentsForInput(it) } ?: "")
    }
    var category by remember { mutableStateOf(BenefitCategory.JOKER) }
    var promoTitle by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(receipt.storeLabel ?: "Kassenbon") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val dateMs = receipt.transactionDateEpochMs ?: receipt.archivedAtEpochMs
                Text("Datum: ${ViennaTime.formatViennaDateTime(dateMs)}")
                receipt.receiptReference?.let { Text("Bon-Nr.: #$it") }
                receipt.grossTotalCents?.let {
                    Text("Summe: ${formatEuroCents(it, receipt.currency)}")
                }
                Text(
                    text = "Status: ${receipt.duplicateStatus.toDisplayLabel()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (receipt.duplicateStatus == DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE) {
                    HorizontalDivider()
                    Text(
                        text = "Ähnelt einem bestehenden Bon und wurde deshalb nicht automatisch dazugezählt.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = StatusWarning,
                    )
                    Button(onClick = { onConfirmDistinct(savingsAmount.takeIf { it.isNotBlank() }) }) {
                        Text("Als eigenen Einkauf bestätigen")
                    }
                } else if (!receipt.importedToLedger) {
                    HorizontalDivider()
                    Text("Ersparnis übernehmen", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = savingsAmount,
                        onValueChange = { savingsAmount = it },
                        label = { Text("Ersparnis in € (z. B. 2,50)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            BenefitCategory.JOKER,
                            BenefitCategory.VOUCHER,
                            BenefitCategory.MANUAL_OR_OTHER,
                        ).forEach { cat ->
                            FilterChip(
                                selected = category == cat,
                                onClick = { category = cat },
                                label = { Text(cat.toDisplayLabel()) },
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
                        Text("Übernehmen")
                    }
                }

                HorizontalDivider()
                Text("Rohdaten (redigiert)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = receipt.redactedPayloadJson,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Schließen") }
        },
    )
}
