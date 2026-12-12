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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import org.groschen.app.ui.components.KeyValueLine
import org.groschen.app.ui.components.SectionHeader
import org.groschen.app.ui.components.formatEuroCents
import org.groschen.app.ui.components.toDisplayLabel
import org.groschen.app.ui.dialogs.AnonymousOnboardingDialog
import org.groschen.app.ui.dialogs.ArchiveWipeConfirmDialog
import org.groschen.app.ui.dialogs.InteropKeysDialog
import org.groschen.app.ui.dialogs.LocalResetConfirmDialog
import org.groschen.app.ui.dialogs.RemoteDeleteConfirmDialog
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.ViennaTime
import org.groschen.spar.config.SparInteropConfig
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
    var showResetDialog by remember { mutableStateOf(false) }
    var showRemoteDeleteDialog by remember { mutableStateOf(false) }
    var showArchiveWipeDialog by remember { mutableStateOf(false) }
    var showInteropKeysDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Einstellungen") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
                actions = {
                    IconButton(onClick = onOpenDevMode) {
                        Icon(Icons.Default.BugReport, contentDescription = "Entwicklermodus")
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
            // Account section
            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("SPAR-Konto", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                        KeyValueLine("Status", identityStatus.lifecycleState.toDisplayLabel())
                        KeyValueLine("Modus", identityStatus.accountMode.toDisplayLabel())
                        identityStatus.cdcFingerprint?.let { KeyValueLine("Konto-ID", it) }
                        identityStatus.lastAuthenticatedAtEpochMs?.let {
                            KeyValueLine("Zuletzt aktiv", ViennaTime.formatViennaDateTime(it))
                        }
                        KeyValueLine(
                            "Serverzeit",
                            if (identityStatus.isServerClockSynced) "${identityStatus.serverClockSkewMs} ms Differenz" else "Gerätezeit",
                        )

                        if (identityStatus.hasStagedRecoveryCredentials) {
                            Card(colors = CardDefaults.cardColors(containerColor = StatusWarning.copy(alpha = 0.14f))) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Vorherige Einrichtung wurde unterbrochen.", style = MaterialTheme.typography.bodyMedium)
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

                        HorizontalDivider()

                        if (!identityStatus.hasStoredCredentials && !identityStatus.hasActiveCdcSession) {
                            Button(
                                onClick = { showOnboardDialog = true },
                                enabled = !isBusy && identityStatus.sparNetworkEnabled && identityStatus.hasCdcInteropConfigured,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Anonymes Konto einrichten")
                            }
                            if (!identityStatus.hasCdcInteropConfigured) {
                                Text(
                                    text = "Bitte zuerst die API-Schlüssel unten hinterlegen.",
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
                                Text("Erneut anmelden")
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
                                Text("Abmelden")
                            }
                        }

                        if (identityStatus.hasStoredCredentials || identityStatus.hasActiveCdcSession) {
                            OutlinedButton(
                                onClick = { showResetDialog = true },
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Lokales Konto zurücksetzen")
                            }
                        }
                    }
                }
            }

            // Connection & Keys section
            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("SPAR-Verbindung", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Aus für reinen Offline-Betrieb als Sparbuch.",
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

                        OutlinedButton(
                            onClick = { showInteropKeysDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            val cdcStatus = if (interopConfig.hasCdcCredentialsConfigured) "OK" else "fehlt"
                            val totpStatus = if (interopConfig.hasTotpCryptoConfigured) "OK" else "fehlt"
                            Text("API- & Code-Schlüssel (API: $cdcStatus · Code: $totpStatus)")
                        }
                    }
                }
            }

            // Identity history
            item {
                SectionHeader(title = "Bisherige Konten (${identityHistory.size})")
            }
            if (identityHistory.isEmpty()) {
                item {
                    EmptyPlaceholder(
                        title = "Keine Konten",
                        subtitle = "Verbundene Konten erscheinen hier mitsamt ihrer Ersparnis.",
                    )
                }
            } else {
                items(identityHistory, key = { it.localIdentityId }) { rec ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(rec.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                text = formatEuroCents(rec.associatedSavingsCents),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "${rec.status.toDisplayLabel()} · ${rec.cdcFingerprint} · ${rec.importedReceiptCount} Bons",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }

            // Danger zone
            item {
                SectionHeader(title = "Löschen")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (identityStatus.hasActiveCdcSession) {
                        OutlinedButton(
                            onClick = { showRemoteDeleteDialog = true },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, tint = StatusDanger)
                            Spacer(Modifier.width(8.dp))
                            Text("SPAR-Konto bei SPAR löschen", color = StatusDanger)
                        }
                    }
                    OutlinedButton(
                        onClick = { showArchiveWipeDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.DeleteForever, contentDescription = null, tint = StatusDanger)
                        Spacer(Modifier.width(8.dp))
                        Text("Lokales Sparbuch löschen", color = StatusDanger)
                    }
                }
            }

            // Subtle legal / privacy footer in Settings (not cluttering the Dashboard)
            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Groschen ist ein unabhängiges Open-Source-Projekt ohne Verbindung zu SPAR Österreich. " +
                        "Keine Tracker, keine Werbung, keine Geräte-IDs. Daten bleiben lokal auf dem Gerät.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showOnboardDialog) {
        AnonymousOnboardingDialog(
            onDismiss = { showOnboardDialog = false },
            onConfirm = { accepted, label ->
                onOnboardAnonymous(accepted, label)
                showOnboardDialog = false
            },
        )
    }
    if (showResetDialog) {
        LocalResetConfirmDialog(
            onDismiss = { showResetDialog = false },
            onConfirm = {
                onResetLocalIdentity()
                showResetDialog = false
            },
        )
    }
    if (showRemoteDeleteDialog) {
        RemoteDeleteConfirmDialog(
            onDismiss = { showRemoteDeleteDialog = false },
            onConfirm = { phrase ->
                onDeleteRemoteAccount(phrase)
                showRemoteDeleteDialog = false
            },
        )
    }
    if (showArchiveWipeDialog) {
        ArchiveWipeConfirmDialog(
            onDismiss = { showArchiveWipeDialog = false },
            onConfirm = { phrase ->
                onWipePersonalArchive(phrase)
                showArchiveWipeDialog = false
            },
        )
    }
    if (showInteropKeysDialog) {
        InteropKeysDialog(
            currentConfig = interopConfig,
            onDismiss = { showInteropKeysDialog = false },
            onSave = { domain, apiKey, jwtKey, aesKey, pepper ->
                onSaveInteropKeys(domain, apiKey, jwtKey, aesKey, pepper)
                showInteropKeysDialog = false
            },
        )
    }
}
