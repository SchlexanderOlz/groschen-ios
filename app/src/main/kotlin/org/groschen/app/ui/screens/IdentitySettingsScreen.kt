package org.groschen.app.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.ledger.PersonalSavingsLedgerRepository
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.ViennaTime
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.identity.IdentityLifecycleManager
import org.groschen.spar.identity.IdentityStatusSnapshot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdentitySettingsScreen(
    identityStatus: IdentityStatusSnapshot,
    interopConfig: SparInteropConfig,
    identityHistory: List<IdentityHistoryRecord>,
    isBusy: Boolean,
    onBack: () -> Unit,
    onOpenDevMode: () -> Unit,
    onOnboardAnonymous: (termsAccepted: Boolean, customLabel: String) -> Unit,
    onDiscardStagedOnboarding: () -> Unit,
    onLoginStored: () -> Unit,
    onLogout: () -> Unit,
    onResetLocalIdentity: () -> Unit,
    onDeleteRemoteAccount: (confirmationPhrase: String) -> Unit,
    onSetSparNetworkEnabled: (Boolean) -> Unit,
    onSaveInteropKeys: (domain: String, apiKey: String, jwtKey: String, aesKey: String, pepper: String) -> Unit,
    onWipePersonalArchive: (confirmationPhrase: String) -> Unit,
) {
    var showOnboardDialog by remember { mutableStateOf(false) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var showRemoteDeleteDialog by remember { mutableStateOf(false) }
    var showArchiveWipeDialog by remember { mutableStateOf(false) }
    var showInteropKeysDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Identität & Datenschutz") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
                actions = {
                    IconButton(onClick = onOpenDevMode) {
                        Icon(Icons.Default.BugReport, contentDescription = "Entwickler- & Forschungsmodus")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Current Identity Status
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Aktive SPAR-Identität", style = MaterialTheme.typography.titleLarge)
                            if (isBusy) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                        Text("Status: ${identityStatus.lifecycleState.name}", style = MaterialTheme.typography.bodyMedium)
                        Text("Kontomodus: ${identityStatus.accountMode.name}", style = MaterialTheme.typography.bodyMedium)
                        identityStatus.identityLabel?.let { Text("Bezeichnung: $it") }
                        identityStatus.cdcFingerprint?.let { Text("CDC-Fingerabdruck (nicht umkehrbar): $it", style = MaterialTheme.typography.labelMedium) }
                        identityStatus.auidFingerprint?.let { Text("SPAR-ID-Fingerabdruck: $it", style = MaterialTheme.typography.labelMedium) }
                        identityStatus.lastAuthenticatedAtEpochMs?.let {
                            Text(
                                text = "Letzte Aktivität: ${ViennaTime.formatViennaDateTime(it)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "Serverzeit: ${if (identityStatus.isServerClockSynced) "synchronisiert (Abweichung ${identityStatus.serverClockSkewMs} ms)" else "lokale Gerätezeit"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(Modifier.height(6.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(6.dp))

                        // Crash-safe onboarding recovery banner
                        if (identityStatus.hasStagedRecoveryCredentials) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = StatusWarning.copy(alpha = 0.14f)),
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Unterbrochene Einrichtung erkannt: Zwischengespeicherte Zugangsdaten können sicher fortgesetzt oder verworfen werden.",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { showOnboardDialog = true }, enabled = !isBusy) {
                                            Text("Fortsetzen")
                                        }
                                        OutlinedButton(onClick = onDiscardStagedOnboarding, enabled = !isBusy) {
                                            Text("Verwerfen")
                                        }
                                    }
                                }
                            }
                        }

                        // Action buttons strictly separating Onboarding, Login, Logout, Reset, and Remote Deletion
                        if (!identityStatus.hasStoredCredentials && !identityStatus.hasActiveCdcSession) {
                            Button(
                                onClick = { showOnboardDialog = true },
                                enabled = !isBusy && identityStatus.sparNetworkEnabled && identityStatus.hasCdcInteropConfigured,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Neue anonyme SPAR-Identität einrichten")
                            }
                            if (!identityStatus.hasCdcInteropConfigured) {
                                Text(
                                    text = "Hinweis: Hinterlege zuerst die SAP CDC Interop-Schlüssel im Abschnitt unten.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = StatusWarning,
                                )
                            }
                        }

                        if (identityStatus.lifecycleState == AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED ||
                            identityStatus.lifecycleState == AuthLifecycleState.SESSION_EXPIRED_OR_INVALID
                        ) {
                            Button(
                                onClick = onLoginStored,
                                enabled = !isBusy && identityStatus.sparNetworkEnabled,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Mit gespeicherten Zugangsdaten anmelden")
                            }
                        }

                        if (identityStatus.hasActiveCdcSession) {
                            FilledTonalButton(
                                onClick = onLogout,
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Abmelden (Lokaler Logout)")
                            }
                        }

                        if (identityStatus.hasStoredCredentials || identityStatus.hasActiveCdcSession) {
                            OutlinedButton(
                                onClick = { showResetConfirmDialog = true },
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Lokale Zugangsdaten zurücksetzen (Archiv bleibt erhalten)")
                            }
                        }
                    }
                }
            }

            // 2. Privacy & Modular SPAR Network Control
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text("Datenschutz & Interop", style = MaterialTheme.typography.titleLarge)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("SPAR-Netzwerkintegration aktiv", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Deaktivieren für 100% lokalen Nur-Archiv-Modus ohne Serververbindungen.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = identityStatus.sparNetworkEnabled,
                                onCheckedChange = onSetSparNetworkEnabled,
                            )
                        }

                        HorizontalDivider()

                        Text(
                            text = "• Keine Werbe-, Tracking- oder Analyse-SDKs\n" +
                                "• Kein SP-Device-Id / ANDROID_ID in API-Anfragen\n" +
                                "• Zugangsdaten per AndroidKeyStore AES-256-GCM geschützt\n" +
                                "• Android Cloud-Backup für Tresor deaktiviert (allowBackup=false)\n" +
                                "• Lebenszeit-Spararchiv bleibt standardmäßig ausschließlich lokal",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        OutlinedButton(
                            onClick = { showInteropKeysDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Interop-Schlüssel konfigurieren " +
                                    "(CDC: ${if (interopConfig.hasCdcCredentialsConfigured) "OK" else "Fehlt"}, " +
                                    "TOTP: ${if (interopConfig.hasTotpCryptoConfigured) "OK" else "Fehlt"})"
                            )
                        }
                    }
                }
            }

            // 3. Identity History Archive
            item {
                Text("Identitätshistorie (${identityHistory.size})", style = MaterialTheme.typography.titleMedium)
            }
            if (identityHistory.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "Noch keine Identitäten protokolliert",
                        body = "Sobald du eine SPAR-Identität verbindest, dokumentiert Groschen hier nicht-umkehrbare Fingerabdrücke samt zugeordneter Ersparnis.",
                    )
                }
            } else {
                items(identityHistory, key = { it.localIdentityId }) { rec ->
                    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "${rec.label} (${rec.status.name})",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Fingerabdruck: ${rec.cdcFingerprint} • ${rec.importedReceiptCount} Bons • ${EuroAmount(rec.associatedSavingsCents).formatAustrian()}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "Erstellt: ${ViennaTime.formatViennaDateTime(rec.createdAtEpochMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 4. Separate Explicit Danger Zone (Remote Deletion vs Local Archive Wipe)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = StatusDanger.copy(alpha = 0.08f)),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Irreversible Löschaktionen",
                            style = MaterialTheme.typography.titleMedium,
                            color = StatusDanger,
                            fontWeight = FontWeight.Bold,
                        )
                        if (identityStatus.hasActiveCdcSession) {
                            OutlinedButton(
                                onClick = { showRemoteDeleteDialog = true },
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.DeleteForever, contentDescription = null, tint = StatusDanger)
                                Spacer(Modifier.width(8.dp))
                                Text("Remote-SPAR-Konto löschen (DELETE users/{cdcId})", color = StatusDanger)
                            }
                        }
                        OutlinedButton(
                            onClick = { showArchiveWipeDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, tint = StatusDanger)
                            Spacer(Modifier.width(8.dp))
                            Text("Gesamtes lokales Spararchiv unwiderruflich löschen", color = StatusDanger)
                        }
                    }
                }
            }
        }
    }

    // Dialog: Anonymous Onboarding
    if (showOnboardDialog) {
        var label by remember { mutableStateOf("SPAR-Begleitkonto") }
        var termsAccepted by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showOnboardDialog = false },
            title = { Text("Anonyme SPAR-Identität einrichten") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Erstellt explizit ein eigenes anonymes SAP-CDC-Konto (mit absturzsicher vorgemerkten UUIDs) und ruft die zugehörige SPAR-ID ab.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("Lokale Bezeichnung") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = termsAccepted, onCheckedChange = { termsAccepted = it })
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Ich stimme den Nutzungsbedingungen der SPAR-App (preferences.terms.app) zu. Werbung/Tracking bleiben deaktiviert.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onOnboardAnonymous(termsAccepted, label)
                        showOnboardDialog = false
                    },
                    enabled = termsAccepted,
                ) {
                    Text("Einrichten")
                }
            },
            dismissButton = { TextButton(onClick = { showOnboardDialog = false }) { Text("Abbrechen") } },
        )
    }

    // Dialog: Local Identity Reset
    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            title = { Text("Lokale Identität zurücksetzen?") },
            text = {
                Text(
                    "Es werden ausschließlich die lokal gespeicherten SPAR-Zugangsdaten und die SPAR-ID gelöscht. " +
                        "Das Remote-Konto bei SPAR wird NICHT gelöscht, und dein gesamtes persönliches Lebenszeit-Spararchiv bleibt 100% erhalten."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onResetLocalIdentity()
                        showResetConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusDanger),
                ) {
                    Text("Lokal zurücksetzen")
                }
            },
            dismissButton = { TextButton(onClick = { showResetConfirmDialog = false }) { Text("Abbrechen") } },
        )
    }

    // Dialog: Explicit Remote Account Deletion
    if (showRemoteDeleteDialog) {
        var phrase by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRemoteDeleteDialog = false },
            title = { Text("Remote-SPAR-Konto löschen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Diese Aktion sendet DELETE users/{cdcId} an SPAR und löscht das Remote-Konto dauerhaft. " +
                            "Dein lokales Groschen-Spararchiv bleibt erhalten. Tippe zur Bestätigung exakt: ${IdentityLifecycleManager.REMOTE_DELETE_CONFIRMATION_PHRASE}"
                    )
                    OutlinedTextField(
                        value = phrase,
                        onValueChange = { phrase = it },
                        label = { Text("Bestätigungscode") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteRemoteAccount(phrase)
                        showRemoteDeleteDialog = false
                    },
                    enabled = phrase.trim() == IdentityLifecycleManager.REMOTE_DELETE_CONFIRMATION_PHRASE,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusDanger),
                ) {
                    Text("Remote löschen")
                }
            },
            dismissButton = { TextButton(onClick = { showRemoteDeleteDialog = false }) { Text("Abbrechen") } },
        )
    }

    // Dialog: Explicit Personal Archive Wipe
    if (showArchiveWipeDialog) {
        var phrase by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showArchiveWipeDialog = false },
            title = { Text("Persönliches Spararchiv löschen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Löscht unwiderruflich alle Ersparniseinträge, Kassenbons und Identitätshistorien auf diesem Gerät. " +
                            "Tippe zur Bestätigung exakt: ${PersonalSavingsLedgerRepository.ARCHIVE_WIPE_CONFIRMATION_PHRASE}"
                    )
                    OutlinedTextField(
                        value = phrase,
                        onValueChange = { phrase = it },
                        label = { Text("Bestätigungscode") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onWipePersonalArchive(phrase)
                        showArchiveWipeDialog = false
                    },
                    enabled = phrase.trim() == PersonalSavingsLedgerRepository.ARCHIVE_WIPE_CONFIRMATION_PHRASE,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusDanger),
                ) {
                    Text("Archiv löschen")
                }
            },
            dismissButton = { TextButton(onClick = { showArchiveWipeDialog = false }) { Text("Abbrechen") } },
        )
    }

    // Dialog: Runtime Interop Keys (Stored encrypted in AndroidKeyStore vault)
    if (showInteropKeysDialog) {
        var domain by remember { mutableStateOf(interopConfig.cdcApiDomain) }
        var apiKey by remember { mutableStateOf(interopConfig.cdcApiKey) }
        var jwtKey by remember { mutableStateOf(interopConfig.cdcJwtApiKey) }
        var aesKey by remember { mutableStateOf(interopConfig.totpAesKeyUtf8) }
        var pepper by remember { mutableStateOf(interopConfig.totpPepperUtf8) }

        AlertDialog(
            onDismissRequest = { showInteropKeysDialog = false },
            title = { Text("Interop-Schlüssel (Tresor)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Schlüssel werden niemals im Quellcode gespeichert, sondern lokal mit AndroidKeyStore AES-256-GCM verschlüsselt.",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    OutlinedTextField(
                        value = domain,
                        onValueChange = { domain = it },
                        label = { Text("SAP CDC Domain") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("CDC API Key (KEY_A)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = jwtKey,
                        onValueChange = { jwtKey = it },
                        label = { Text("CDC JWT API Key (KEY_B)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = aesKey,
                        onValueChange = { aesKey = it },
                        label = { Text("TOTP AES-256 Schlüssel (32 Zeichen)") },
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
                Button(
                    onClick = {
                        onSaveInteropKeys(domain, apiKey, jwtKey, aesKey, pepper)
                        showInteropKeysDialog = false
                    },
                ) {
                    Text("Verschlüsselt speichern")
                }
            },
            dismissButton = { TextButton(onClick = { showInteropKeysDialog = false }) { Text("Abbrechen") } },
        )
    }
}
