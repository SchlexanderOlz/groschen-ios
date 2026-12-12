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
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.components.EmptyPlaceholder
import org.groschen.app.ui.components.SectionHeader
import org.groschen.app.ui.components.SmallTag
import org.groschen.app.ui.components.formatEuroCents
import org.groschen.app.ui.components.toDisplayLabel
import org.groschen.app.ui.theme.AlpinePine700
import org.groschen.app.ui.theme.MintedGold300
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.AuthLifecycleState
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
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Top header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Groschen",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Row {
                    if (identityStatus.hasActiveCdcSession && identityStatus.sparNetworkEnabled) {
                        IconButton(onClick = onRefreshPromotions, enabled = !isRefreshing) {
                            Icon(Icons.Default.Refresh, contentDescription = "Aktualisieren")
                        }
                    }
                    IconButton(onClick = onOpenDevMode) {
                        Icon(Icons.Default.BugReport, contentDescription = "Entwicklermodus")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Einstellungen")
                    }
                }
            }
        }

        // Primary checkout action card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSparCode),
                shape = RoundedCornerShape(20.dp),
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
                            text = "SPAR-Code",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = sparCodeStatusHint(identityStatus),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.82f),
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onOpenSparCode,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MintedGold300,
                                contentColor = Color(0xFF1D1505),
                            ),
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("An der Kassa zeigen", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Savings summary card
        item {
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSavings),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Gesamt erspart",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onOpenSavings) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Eintragen")
                        }
                    }
                    Text(
                        text = formatEuroCents(ledgerSummary.lifetimeTotalCents, ledgerSummary.currency),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${ledgerSummary.activeEntriesCount} Einträge · ${ledgerSummary.distinctTripsCount} Einkäufe",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Compact overview row: Jokers & Vouchers
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QuickStatCard(
                    modifier = Modifier.weight(1f),
                    label = "Joker",
                    value = promotionsState.unredeemedActiveJokerCount.toString(),
                    detail = if (promotionsState.checkoutProperties.promoAutoRedemption) {
                        "Automatisch"
                    } else {
                        "${promotionsState.checkoutProperties.numberOfSelectedJokers} gewählt"
                    },
                    onClick = onOpenBenefits,
                )
                QuickStatCard(
                    modifier = Modifier.weight(1f),
                    label = "Gutscheine",
                    value = promotionsState.activeVouchers.size.toString(),
                    detail = promotionsState.lastRefreshedAtEpochMs?.let {
                        ViennaTime.formatViennaDate(it)
                    } ?: "Nicht geladen",
                    onClick = onOpenBenefits,
                )
            }
        }

        // Compact account status row
        item {
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSettings),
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
                            text = identityStatus.identityLabel ?: "SPAR-Konto",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val detail = buildString {
                            append(identityStatus.accountMode.toDisplayLabel())
                            if (!identityStatus.sparNetworkEnabled) append(" · Offline-Modus")
                            else if (identityStatus.isOfflineCachedSession) append(" · Offline")
                        }
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SmallTag(
                        label = identityStatus.lifecycleState.toDisplayLabel(),
                        color = statusColor(identityStatus.lifecycleState, MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }

        // Recent savings list (clean divider list, no redundant nested cards)
        item {
            SectionHeader(title = "Letzte Einträge")
        }

        if (recentEntries.isEmpty()) {
            item {
                EmptyPlaceholder(
                    title = "Noch keine Einträge",
                    subtitle = "Tippe oben auf „Eintragen“, um deine erste Ersparnis festzuhalten.",
                )
            }
        } else {
            items(recentEntries.take(5), key = { it.entryId }) { entry ->
                RecentSavingsRow(entry = entry, onClick = onOpenSavings)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun QuickStatCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    detail: String,
    onClick: () -> Unit,
) {
    OutlinedCard(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(text = value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                text = detail,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentSavingsRow(
    entry: SavingsLedgerEntry,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.associatedPromotionTitle ?: entry.storeLabel ?: entry.sourceDescription,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val dateMs = entry.transactionDateEpochMs ?: entry.recordedAtEpochMs
            val meta = buildString {
                append(ViennaTime.formatViennaDate(dateMs))
                if (entry.entryKind == SavingsEntryKind.TRACEABLE_CORRECTION) {
                    append(" · Korrektur")
                } else {
                    append(" · ${entry.verificationLevel.toDisplayLabel()}")
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = formatEuroCents(entry.amountCents, entry.currency),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (entry.amountCents >= 0L) StatusSuccess else StatusDanger,
        )
    }
}

private fun sparCodeStatusHint(status: IdentityStatusSnapshot): String = when {
    !status.sparNetworkEnabled -> "Offline-Modus aktiv"
    status.lifecycleState == AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED && status.hasTotpInteropConfigured ->
        "Bereit zum Scannen"
    status.lifecycleState == AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED ->
        "Code-Schlüssel fehlen noch"
    status.lifecycleState == AuthLifecycleState.SESSION_EXPIRED_OR_INVALID ->
        "Sitzung abgelaufen — bitte neu anmelden"
    else -> "Konto in den Einstellungen verbinden"
}

private fun statusColor(state: AuthLifecycleState, defaultColor: Color): Color = when (state) {
    AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED -> StatusSuccess
    AuthLifecycleState.SESSION_EXPIRED_OR_INVALID -> StatusDanger
    AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED, AuthLifecycleState.ONBOARDING_RECOVERY_PENDING -> StatusWarning
    else -> defaultColor
}
