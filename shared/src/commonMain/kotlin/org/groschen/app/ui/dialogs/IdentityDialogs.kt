package org.groschen.app.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.groschen.app.secureKeyStoreName
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.core.ledger.PersonalSavingsLedgerRepository
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.identity.IdentityLifecycleManager

@Composable
internal fun AnonymousOnboardingDialog(
    onDismiss: () -> Unit,
    onConfirm: (termsAccepted: Boolean, customLabel: String) -> Unit,
) {
    var label by remember { mutableStateOf("SPAR-Konto") }
    var termsAccepted by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("SPAR-Konto einrichten") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Erstellt ein neues anonymes SPAR-Konto und ruft deine SPAR-ID für Joker, Gutscheine und den Kassa-Code ab.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Name (nur lokal)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = termsAccepted, onCheckedChange = { termsAccepted = it })
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Nutzungsbedingungen der SPAR-App akzeptieren (Werbung & Tracking bleiben aus).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(termsAccepted, label) },
                enabled = termsAccepted,
            ) {
                Text("Einrichten")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun LocalResetConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lokales Konto zurücksetzen?") },
        text = {
            Text(
                "Entfernt die gespeicherten Zugangsdaten und deine SPAR-ID von diesem Gerät. " +
                    "Das Konto bei SPAR selbst wird nicht gelöscht, und dein Sparbuch bleibt vollständig erhalten."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = StatusDanger),
            ) {
                Text("Zurücksetzen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun RemoteDeleteConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: (phrase: String) -> Unit,
) {
    var phrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("SPAR-Konto dauerhaft löschen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Löscht das Konto direkt bei SPAR (DELETE users/{cdcId}). " +
                        "Dein lokales Sparbuch bleibt erhalten. Zur Bestätigung bitte ${IdentityLifecycleManager.REMOTE_DELETE_CONFIRMATION_PHRASE} eingeben:"
                )
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { Text("Bestätigung") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(phrase) },
                enabled = phrase.trim() == IdentityLifecycleManager.REMOTE_DELETE_CONFIRMATION_PHRASE,
                colors = ButtonDefaults.buttonColors(containerColor = StatusDanger),
            ) {
                Text("Endgültig löschen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun ArchiveWipeConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: (phrase: String) -> Unit,
) {
    var phrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sparbuch löschen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Löscht alle gespeicherten Ersparnisse, Kassenbons und Kontoeinträge auf diesem Gerät unwiderruflich. " +
                        "Zur Bestätigung bitte ${PersonalSavingsLedgerRepository.ARCHIVE_WIPE_CONFIRMATION_PHRASE} eingeben:"
                )
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { Text("Bestätigung") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(phrase) },
                enabled = phrase.trim() == PersonalSavingsLedgerRepository.ARCHIVE_WIPE_CONFIRMATION_PHRASE,
                colors = ButtonDefaults.buttonColors(containerColor = StatusDanger),
            ) {
                Text("Alles löschen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun InteropKeysDialog(
    currentConfig: SparInteropConfig,
    onDismiss: () -> Unit,
    onSave: (domain: String, apiKey: String, jwtKey: String, aesKey: String, pepper: String) -> Unit,
) {
    var domain by remember { mutableStateOf(currentConfig.cdcApiDomain) }
    var apiKey by remember { mutableStateOf(currentConfig.cdcApiKey) }
    var jwtKey by remember { mutableStateOf(currentConfig.cdcJwtApiKey) }
    var aesKey by remember { mutableStateOf(currentConfig.totpAesKeyUtf8) }
    var pepper by remember { mutableStateOf(currentConfig.totpPepperUtf8) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("API- & Code-Schlüssel") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = interopKeysStorageNote(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = domain,
                    onValueChange = { domain = it },
                    label = { Text("CDC Domain") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("CDC API Key (A)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = jwtKey,
                    onValueChange = { jwtKey = it },
                    label = { Text("CDC JWT Key (B)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = aesKey,
                    onValueChange = { aesKey = it },
                    label = { Text("TOTP AES-Key (32 Zeichen)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pepper,
                    onValueChange = { pepper = it },
                    label = { Text("TOTP Pepper (16 Zeichen)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(domain, apiKey, jwtKey, aesKey, pepper) }) {
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

/** The sentence above the key fields. The place of the key depends on the platform (Android Keystore, iOS Keychain). */
internal fun interopKeysStorageNote(): String = "Wird lokal verschlüsselt $secureKeyStoreName gespeichert."
