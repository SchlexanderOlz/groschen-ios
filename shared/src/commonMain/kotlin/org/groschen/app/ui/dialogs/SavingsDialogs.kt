package org.groschen.app.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.components.formatCentsForInput
import org.groschen.app.ui.components.formatEuroCents
import org.groschen.app.ui.components.toDisplayLabel
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.SavingsLedgerEntry

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddSavingsEntryDialog(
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
        title = { Text("Ersparnis eintragen") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("Betrag in € (z. B. 4,25)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BenefitCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.toDisplayLabel()) },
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
                    label = { Text("Bon-Nummer (optional)") },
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
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun CorrectionEntryDialog(
    entry: SavingsLedgerEntry,
    currentEffectiveCents: Long,
    onDismiss: () -> Unit,
    onSubmitCorrection: (newAmount: String, reason: String) -> Unit,
    onSubmitReversal: (reason: String) -> Unit,
) {
    var newAmount by remember { mutableStateOf(formatCentsForInput(currentEffectiveCents)) }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Eintrag korrigieren") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Aktueller Betrag: ${formatEuroCents(currentEffectiveCents, entry.currency)}. " +
                        "Änderungen werden als Korrekturbuchung gespeichert, das Original bleibt im Verlauf.",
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
                    label = { Text("Grund") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (currentEffectiveCents > 0L) {
                    OutlinedButton(
                        onClick = { onSubmitReversal(reason.ifBlank { "Storniert" }) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Stornieren (€ 0,00)", color = StatusDanger)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSubmitCorrection(newAmount, reason) }) {
                Text("Korrigieren")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun PasteBackupJsonDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    var rawJson by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup einfügen") },
        text = {
            OutlinedTextField(
                value = rawJson,
                onValueChange = { rawJson = it },
                label = { Text("JSON-Backup") },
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
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}
