package org.groschen.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.theme.AlpinePine700
import org.groschen.app.ui.theme.MintedGold300
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.LedgerSnapshotSummary
import org.groschen.core.model.SavingsEntryKind
import org.groschen.core.model.SavingsLedgerEntry
import org.groschen.core.model.ViennaTime
import org.groschen.spar.identity.IdentityStatusSnapshot
import org.groschen.spar.promotions.PromotionArchiveState

@Composable
fun DashboardScreen(
    identityStatus: IdentityStatusSnapshot,
    promotionsState: PromotionArchiveState,
    ledgerSummary: LedgerSnapshotSummary,
    recentEntries: List<SavingsLedgerEntry>,
    isRefreshing: Boolean,
    onOpenSparCode: () -> Unit,
    onOpenBenefits: () -> Unit,
    onOpenSavings: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDevMode: () -> Unit,
    onRefreshPromotions: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Groschen",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Unabhängiges Spararchiv & SPAR-Begleiter",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onOpenDevMode) {
                        Icon(
                            imageVector = Icons.Default.BugReport,
                            contentDescription = "Entwickler- & Forschungsmodus",
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Identität & Einstellungen",
                        )
                    }
                }
            }
        }

        // Quick-access SPAR-Code Checkout Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSparCode),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = AlpinePine700, contentColor = Color.White),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Kassa & SPAR-Code",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = sparCodeSubtitle(identityStatus),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onOpenSparCode,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MintedGold300,
                                contentColor = Color(0xFF1D1505),
                            ),
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("SPAR-Code öffnen", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCode2,
                            contentDescription = null,
                            tint = MintedGold300,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
            }
        }

        // Lifetime Savings Hero Card (always works independently of SPAR account!)
        item {
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSavings),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Lebenszeit-Ersparnis",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "Lokal & dauerhaft",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = EuroAmount(ledgerSummary.lifetimeTotalCents).formatAustrian(),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${ledgerSummary.activeEntriesCount} Einträge • ${ledgerSummary.distinctTripsCount} Einkäufe • ${ledgerSummary.correctionEntriesCount} Korrekturen",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    FilledTonalButton(onClick = onOpenSavings) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ersparnis erfassen & Statistiken")
                    }
                }
            }
        }

        // Active Jokers & Vouchers counters
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DashboardMetricTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.LocalOffer,
                    title = "Aktive Joker",
                    value = promotionsState.unredeemedActiveJokerCount.toString(),
                    subtitle = if (promotionsState.checkoutProperties.promoAutoRedemption) {
                        "Auto-Einlösung aktiv"
                    } else {
                        "${promotionsState.checkoutProperties.numberOfSelectedJokers} manuell gewählt"
                    },
                    onClick = onOpenBenefits,
                )
                DashboardMetricTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.ConfirmationNumber,
                    title = "Gutscheine",
                    value = promotionsState.activeVouchers.size.toString(),
                    subtitle = promotionsState.lastRefreshedAtEpochMs?.let {
                        "Stand ${ViennaTime.formatViennaDateTime(it)}"
                    } ?: "Noch nicht abgerufen",
                    onClick = onOpenBenefits,
                )
            }
        }

        // Identity / Session Status Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSettings),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = identityStatusColor(identityStatus),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = identityStatusTitle(identityStatus),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        if (identityStatus.hasActiveCdcSession && identityStatus.sparNetworkEnabled) {
                            AssistChip(
                                onClick = onRefreshPromotions,
                                enabled = !isRefreshing,
                                label = { Text(if (isRefreshing) "Lädt…" else "Aktualisieren") },
                                leadingIcon = {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            append("Modus: ${identityStatus.accountMode.name}")
                            identityStatus.cdcFingerprint?.let { append(" • Konto $it") }
                            if (!identityStatus.sparNetworkEnabled) append(" • Nur-Archiv-Modus")
                            if (identityStatus.isOfflineCachedSession) append(" • Offline-Sitzung")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    identityStatus.lastErrorRedacted?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Hinweis: $err",
                            style = MaterialTheme.typography.labelMedium,
                            color = StatusWarning,
                        )
                    }
                }
            }
        }

        // Recent savings activity
        item {
            Text(
                text = "Letzte Spar-Aktivitäten",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        if (recentEntries.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        text = "Noch keine Ersparniseinträge vorhanden. Du kannst jederzeit manuelle Ersparnisse oder Kassenbons erfassen — ganz ohne SPAR-Konto.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(recentEntries.take(5), key = { it.entryId }) { entry ->
                RecentEntryRow(entry = entry, onClick = onOpenSavings)
            }
        }

        item {
            Text(
                text = "Groschen ist eine unabhängige, inoffizielle Open-Source-App und steht in keiner Verbindung zu SPAR Österreich.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun DashboardMetricTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    value: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    ElevatedCard(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(text = value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentEntryRow(
    entry: SavingsLedgerEntry,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.associatedPromotionTitle ?: entry.storeLabel ?: entry.sourceDescription,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val dateMs = entry.transactionDateEpochMs ?: entry.recordedAtEpochMs
                Text(
                    text = buildString {
                        append(ViennaTime.formatViennaDateTime(dateMs))
                        if (entry.entryKind == SavingsEntryKind.TRACEABLE_CORRECTION) append(" • Korrektur")
                        else append(" • ${entry.verificationLevel.name.lowercase().replace('_', ' ')}")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = EuroAmount(entry.amountCents, entry.currency).formatAustrian(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (entry.amountCents >= 0) StatusSuccess else StatusDanger,
            )
        }
    }
}

private fun sparCodeSubtitle(status: IdentityStatusSnapshot): String = when {
    !status.sparNetworkEnabled -> "Nur-Archiv-Modus aktiv — SPAR-Integration deaktiviert"
    status.lifecycleState == AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED && status.hasTotpInteropConfigured ->
        "15-Sekunden-TOTP Code 128 bereit für die Kassa"
    status.lifecycleState == AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED ->
        "SPAR-ID vorhanden — TOTP-Schlüssel in den Einstellungen konfigurieren"
    status.lifecycleState == AuthLifecycleState.SESSION_EXPIRED_OR_INVALID ->
        "Sitzung abgelaufen — erneute Anmeldung erforderlich"
    else -> "Konto in Identität & Einstellungen verbinden"
}

private fun identityStatusTitle(status: IdentityStatusSnapshot): String = when (status.lifecycleState) {
    AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED -> "SPAR-Identität verbunden"
    AuthLifecycleState.AUTHENTICATED_NO_SPAR_ID -> "Angemeldet (ohne SPAR-ID)"
    AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED -> "Abgemeldet (Zugang gespeichert)"
    AuthLifecycleState.ONBOARDING_RECOVERY_PENDING -> "Einrichtung unterbrochen"
    AuthLifecycleState.SESSION_EXPIRED_OR_INVALID -> "Sitzung abgelaufen / ungültig"
    AuthLifecycleState.UNCONNECTED_GUEST -> "Nicht verbunden (Lokales Archiv)"
}

private fun identityStatusColor(status: IdentityStatusSnapshot): Color = when (status.lifecycleState) {
    AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED -> StatusSuccess
    AuthLifecycleState.SESSION_EXPIRED_OR_INVALID -> StatusDanger
    AuthLifecycleState.ONBOARDING_RECOVERY_PENDING, AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED -> StatusWarning
    else -> AlpinePine700
}
