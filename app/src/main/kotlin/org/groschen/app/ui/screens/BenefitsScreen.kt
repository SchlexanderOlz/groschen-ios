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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.components.EmptyPlaceholder
import org.groschen.app.ui.components.SectionHeader
import org.groschen.app.ui.components.SmallTag
import org.groschen.app.ui.components.formatIsoDateRange
import org.groschen.app.ui.components.toDisplayLabel
import org.groschen.app.ui.dialogs.JokerDetailDialog
import org.groschen.app.ui.dialogs.OfficialJokerTermsDialog
import org.groschen.app.ui.dialogs.VoucherDetailDialog
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.JokerBenefit
import org.groschen.core.model.PromotionChangeEvent
import org.groschen.core.model.RabattmarkerlState
import org.groschen.core.model.StatusAuthority
import org.groschen.core.model.ViennaTime
import org.groschen.core.model.VoucherBenefit
import org.groschen.spar.identity.IdentityStatusSnapshot
import org.groschen.spar.promotions.PromotionArchiveState

@Composable
fun BenefitsScreen(
    identityStatus: IdentityStatusSnapshot,
    promotionsState: PromotionArchiveState,
    nowEpochMs: Long,
    isRefreshing: Boolean,
    isLoadingDetail: Boolean,
    selectedJokerDetail: JokerBenefit?,
    selectedVoucherDetail: VoucherBenefit?,
    onRefresh: () -> Unit,
    onOpenJokerDetail: (JokerBenefit) -> Unit,
    onDismissJokerDetail: () -> Unit,
    onOpenVoucherDetail: (VoucherBenefit) -> Unit,
    onDismissVoucherDetail: () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var voucherQuery by rememberSaveable { mutableStateOf("") }
    var showOfficialTerms by remember { mutableStateOf(false) }

    val expiringAlerts = remember(promotionsState, nowEpochMs) {
        promotionsState.expiringSoonSummary(nowEpochMs, withinHours = 36L)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Vorteile",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                promotionsState.lastRefreshedAtEpochMs?.let { ts ->
                    Text(
                        text = "Stand ${ViennaTime.formatViennaDateTime(ts)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FilledTonalButton(
                onClick = onRefresh,
                enabled = !isRefreshing && identityStatus.hasActiveCdcSession && identityStatus.sparNetworkEnabled,
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("Laden")
            }
        }

        if (expiringAlerts.isNotEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = StatusWarning.copy(alpha = 0.14f)),
                shape = RoundedCornerShape(12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = StatusWarning)
                    Spacer(Modifier.width(8.dp))
                    Text(expiringAlerts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        val tabs = listOf(
            "Joker (${promotionsState.unredeemedActiveJokerCount})",
            "Gutscheine (${promotionsState.activeVouchers.size})",
            "Rabattmarkerl",
            "Verlauf",
        )
        PrimaryScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
            tabs.forEachIndexed { idx, label ->
                Tab(selected = selectedTab == idx, onClick = { selectedTab = idx }, text = { Text(label) })
            }
        }

        when (selectedTab) {
            0 -> JokersTab(
                activeJokers = promotionsState.activeJokers,
                historicalJokers = promotionsState.historicalJokers,
                hasTerms = !promotionsState.officialJokerTermsText.isNullOrBlank(),
                onOpenTerms = { showOfficialTerms = true },
                onJokerClick = onOpenJokerDetail,
            )
            1 -> VouchersTab(
                activeVouchers = promotionsState.activeVouchers,
                historicalVouchers = promotionsState.historicalVouchers,
                query = voucherQuery,
                onQueryChange = { voucherQuery = it },
                onVoucherClick = onOpenVoucherDetail,
            )
            2 -> RabattmarkerlTab(state = promotionsState.rabattmarkerlState)
            3 -> PromotionTimelineTab(events = promotionsState.changeTimeline)
        }
    }

    selectedJokerDetail?.let { joker ->
        JokerDetailDialog(joker = joker, isLoading = isLoadingDetail, onDismiss = onDismissJokerDetail)
    }
    selectedVoucherDetail?.let { voucher ->
        VoucherDetailDialog(voucher = voucher, isLoading = isLoadingDetail, onDismiss = onDismissVoucherDetail)
    }
    if (showOfficialTerms && !promotionsState.officialJokerTermsText.isNullOrBlank()) {
        OfficialJokerTermsDialog(
            termsText = promotionsState.officialJokerTermsText.orEmpty(),
            onDismiss = { showOfficialTerms = false },
        )
    }
}

@Composable
private fun JokersTab(
    activeJokers: List<JokerBenefit>,
    historicalJokers: List<JokerBenefit>,
    hasTerms: Boolean,
    onOpenTerms: () -> Unit,
    onJokerClick: (JokerBenefit) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (hasTerms) {
            item {
                TextButton(onClick = onOpenTerms) {
                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Joker-Bedingungen anzeigen")
                }
            }
        }
        if (activeJokers.isEmpty()) {
            item {
                EmptyPlaceholder(
                    title = "Keine aktiven Joker",
                    subtitle = "Tippe oben auf „Laden“, sobald dein SPAR-Konto verbunden ist.",
                )
            }
        } else {
            items(activeJokers, key = { it.id }) { joker ->
                JokerRow(joker = joker, onClick = { onJokerClick(joker) })
            }
        }
        if (historicalJokers.isNotEmpty()) {
            item { SectionHeader(title = "Ältere Joker") }
            items(historicalJokers, key = { "hist_${it.id}" }) { joker ->
                JokerRow(joker = joker, onClick = { onJokerClick(joker) })
            }
        }
    }
}

@Composable
private fun JokerRow(joker: JokerBenefit, onClick: () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = joker.detailTitle ?: "SPAR-Joker",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SmallTag(
                    label = when {
                        joker.redeemed -> "Eingelöst"
                        joker.transferType == 2 -> "Übertragen"
                        joker.statusAuthority == StatusAuthority.LOCALLY_INFERRED -> "Archiviert"
                        else -> "Aktiv"
                    },
                    color = if (joker.redeemed) StatusSuccess else MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatIsoDateRange(joker.validFromIso, joker.validToIso),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            joker.lifecycleNote?.let { note ->
                Spacer(Modifier.height(4.dp))
                Text(text = note, style = MaterialTheme.typography.labelMedium, color = StatusWarning)
            }
        }
    }
}

@Composable
private fun VouchersTab(
    activeVouchers: List<VoucherBenefit>,
    historicalVouchers: List<VoucherBenefit>,
    query: String,
    onQueryChange: (String) -> Unit,
    onVoucherClick: (VoucherBenefit) -> Unit,
) {
    val filtered = remember(activeVouchers, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) activeVouchers
        else activeVouchers.filter {
            it.title.lowercase().contains(q) ||
                it.description.lowercase().contains(q) ||
                it.priceText.lowercase().contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                label = { Text("Suchen") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (filtered.isEmpty()) {
            item {
                EmptyPlaceholder(
                    title = if (activeVouchers.isEmpty()) "Keine Gutscheine" else "Keine Treffer",
                    subtitle = if (activeVouchers.isEmpty()) {
                        "Tippe oben auf „Laden“, um deine aktuellen Gutscheine abzurufen."
                    } else {
                        "Kein Gutschein passt zu „$query“."
                    },
                )
            }
        } else {
            items(filtered, key = { it.id }) { voucher ->
                VoucherRow(voucher = voucher, onClick = { onVoucherClick(voucher) })
            }
        }
        if (historicalVouchers.isNotEmpty() && query.isBlank()) {
            item { SectionHeader(title = "Ältere Gutscheine") }
            items(historicalVouchers.take(30), key = { "vhist_${it.id}" }) { voucher ->
                VoucherRow(voucher = voucher, onClick = { onVoucherClick(voucher) })
            }
        }
    }
}

@Composable
private fun VoucherRow(voucher: VoucherBenefit, onClick: () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = voucher.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (voucher.priceText.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${voucher.priceText} ${voucher.priceDescription}".trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildString {
                    append(formatIsoDateRange(voucher.validFromIso, voucher.validToIso))
                    if (voucher.validAtTypes.isNotEmpty()) {
                        append(" · ${voucher.validAtTypes.joinToString(", ") { it.uppercase() }}")
                    }
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RabattmarkerlTab(state: RabattmarkerlState?) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            when (state) {
                null -> EmptyPlaceholder(
                    title = "Noch nicht abgefragt",
                    subtitle = "Tippe oben auf „Laden“, um den Rabattmarkerl-Status zu prüfen.",
                )
                is RabattmarkerlState.ActiveCampaign -> OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Aktive Rabattmarkerl-Aktion", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${state.collectedAmount} Markerl",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text("Sammeln: ${formatIsoDateRange(state.collectFromIso, state.collectToIso)}")
                        Text("Einlösen: ${formatIsoDateRange(state.useFromIso, state.useToIso)}")
                    }
                }
                is RabattmarkerlState.NoActiveCampaign -> EmptyPlaceholder(
                    title = "Keine aktive Rabattmarkerl-Aktion",
                    subtitle = state.serverMessage ?: "Derzeit läuft keine Sammelaktion.",
                )
                is RabattmarkerlState.ApiOrNetworkError -> OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Abruf fehlgeschlagen", style = MaterialTheme.typography.titleMedium, color = StatusDanger)
                        Text(state.redactedError, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun PromotionTimelineTab(events: List<PromotionChangeEvent>) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
    ) {
        if (events.isEmpty()) {
            item {
                EmptyPlaceholder(
                    title = "Noch kein Verlauf",
                    subtitle = "Änderungen an deinen Jokern und Gutscheinen werden hier gesammelt.",
                )
            }
        } else {
            items(events, key = { it.eventId }) { ev ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = ev.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(8.dp))
                        SmallTag(
                            label = ev.changeKind.toDisplayLabel(),
                            color = if (ev.authority == StatusAuthority.SERVER_CONFIRMED) StatusSuccess else StatusWarning,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(ev.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = ViennaTime.formatViennaDateTime(ev.observedAtEpochMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}
