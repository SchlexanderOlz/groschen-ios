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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    var showOfficialTermsDialog by remember { mutableStateOf(false) }

    val expiringAlerts = remember(promotionsState, nowEpochMs) {
        promotionsState.expiringSoonSummary(nowEpochMs, withinHours = 36L)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Vorteile & Aktionen",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = promotionsState.lastRefreshedAtEpochMs?.let {
                        "Zuletzt aktualisiert: ${ViennaTime.formatViennaDateTime(it)} (Wien)"
                    } ?: "Noch keine Serverdaten abgerufen",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                Text("Abrufen")
            }
        }

        if (expiringAlerts.isNotEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = StatusWarning.copy(alpha = 0.14f)),
                shape = RoundedCornerShape(14.dp),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = StatusWarning)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = expiringAlerts.joinToString(" • "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        val tabs = listOf(
            "Joker (${promotionsState.unredeemedActiveJokerCount})",
            "Gutscheine (${promotionsState.activeVouchers.size})",
            "Rabattmarkerl",
            "Verlauf (${promotionsState.changeTimeline.size})",
        )
        PrimaryScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label) },
                )
            }
        }

        when (selectedTab) {
            0 -> JokersTabContent(
                activeJokers = promotionsState.activeJokers,
                historicalJokers = promotionsState.historicalJokers,
                hasOfficialTerms = !promotionsState.officialJokerTermsText.isNullOrBlank(),
                onOpenTerms = { showOfficialTermsDialog = true },
                onJokerClick = onOpenJokerDetail,
            )
            1 -> VouchersTabContent(
                activeVouchers = promotionsState.activeVouchers,
                historicalVouchers = promotionsState.historicalVouchers,
                hintTitle = promotionsState.voucherHintSettings?.hintBoxTitle,
                hintText = promotionsState.voucherHintSettings?.hintBoxText,
                query = voucherQuery,
                onQueryChange = { voucherQuery = it },
                onVoucherClick = onOpenVoucherDetail,
            )
            2 -> RabattmarkerlTabContent(state = promotionsState.rabattmarkerlState)
            3 -> TimelineTabContent(events = promotionsState.changeTimeline)
        }
    }

    selectedJokerDetail?.let { joker ->
        JokerDetailDialog(
            joker = joker,
            isLoading = isLoadingDetail,
            onDismiss = onDismissJokerDetail,
        )
    }

    selectedVoucherDetail?.let { voucher ->
        VoucherDetailDialog(
            voucher = voucher,
            isLoading = isLoadingDetail,
            onDismiss = onDismissVoucherDetail,
        )
    }

    if (showOfficialTermsDialog && !promotionsState.officialJokerTermsText.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { showOfficialTermsDialog = false },
            title = { Text("Offizielle SPAR-Joker Bedingungen") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = promotionsState.officialJokerTermsText.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showOfficialTermsDialog = false }) { Text("Schließen") }
            },
        )
    }
}

@Composable
private fun JokersTabContent(
    activeJokers: List<JokerBenefit>,
    historicalJokers: List<JokerBenefit>,
    hasOfficialTerms: Boolean,
    onOpenTerms: () -> Unit,
    onJokerClick: (JokerBenefit) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (hasOfficialTerms) {
            item {
                FilledTonalButton(onClick = onOpenTerms) {
                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Offizielle Joker-Einlösebedingungen anzeigen")
                }
            }
        }
        if (activeJokers.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "Keine aktiven SPAR-Joker geladen",
                    body = "Tippe oben auf „Abrufen“, wenn eine SPAR-Identität verbunden ist. Groschen erfindet keine Joker-Daten ohne Serverantwort.",
                )
            }
        } else {
            items(activeJokers, key = { it.id }) { joker ->
                JokerRowCard(joker = joker, onClick = { onJokerClick(joker) })
            }
        }

        if (historicalJokers.isNotEmpty()) {
            item {
                Text(
                    text = "Archivierte / historische Joker (${historicalJokers.size})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(historicalJokers, key = { "hist_${it.id}" }) { joker ->
                JokerRowCard(joker = joker, onClick = { onJokerClick(joker) })
            }
        }
    }
}

@Composable
private fun JokerRowCard(joker: JokerBenefit, onClick: () -> Unit) {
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
                    text = joker.detailTitle ?: "SPAR-Joker (${joker.promotionType})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AuthorityPill(authority = joker.statusAuthority)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Gültig: ${formatIsoRange(joker.validFromIso, joker.validToIso)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusTag(
                    label = when {
                        joker.redeemed -> "Eingelöst (Server bestätigt)"
                        joker.transferType == 2 -> "Übertragen"
                        else -> "Aktiv verfügbar"
                    },
                    color = if (joker.redeemed) StatusSuccess else MaterialTheme.colorScheme.primary,
                )
                if (joker.isScratched) {
                    StatusTag(label = "Freigerubbelt", color = MaterialTheme.colorScheme.secondary)
                }
            }
            joker.lifecycleNote?.let { note ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelMedium,
                    color = StatusWarning,
                )
            }
        }
    }
}

@Composable
private fun VouchersTabContent(
    activeVouchers: List<VoucherBenefit>,
    historicalVouchers: List<VoucherBenefit>,
    hintTitle: String?,
    hintText: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    onVoucherClick: (VoucherBenefit) -> Unit,
) {
    val filteredActive = remember(activeVouchers, query) {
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
                label = { Text("Gutscheine durchsuchen") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (!hintTitle.isNullOrBlank() || !hintText.isNullOrBlank()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        if (!hintTitle.isNullOrBlank()) {
                            Text(hintTitle, style = MaterialTheme.typography.titleMedium)
                        }
                        if (!hintText.isNullOrBlank()) {
                            Text(hintText, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        if (filteredActive.isEmpty()) {
            item {
                EmptyStateCard(
                    title = if (activeVouchers.isEmpty()) "Keine Gutscheine geladen" else "Keine Treffer",
                    body = if (activeVouchers.isEmpty()) {
                        "Rufe deine aktiven Gutscheine über „Abrufen“ ab, sobald eine SPAR-Identität verbunden ist."
                    } else {
                        "Kein Gutschein entspricht dem Suchbegriff „$query“."
                    },
                )
            }
        } else {
            items(filteredActive, key = { it.id }) { v ->
                VoucherRowCard(voucher = v, onClick = { onVoucherClick(v) })
            }
        }
        if (historicalVouchers.isNotEmpty() && query.isBlank()) {
            item {
                Text(
                    text = "Historische Gutscheine (${historicalVouchers.size})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(historicalVouchers.take(30), key = { "vhist_${it.id}" }) { v ->
                VoucherRowCard(voucher = v, onClick = { onVoucherClick(v) })
            }
        }
    }
}

@Composable
private fun VoucherRowCard(voucher: VoucherBenefit, onClick: () -> Unit) {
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
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = voucher.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (voucher.priceText.isNotBlank()) {
                        Text(
                            text = "${voucher.priceText} ${voucher.priceDescription}".trim(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                AuthorityPill(authority = voucher.statusAuthority)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Gültig: ${formatIsoRange(voucher.validFromIso, voucher.validToIso)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (voucher.validAtTypes.isNotEmpty()) {
                Text(
                    text = "Märkte: ${voucher.validAtTypes.joinToString(", ") { it.uppercase() }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RabattmarkerlTabContent(state: RabattmarkerlState?) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            when (state) {
                null -> EmptyStateCard(
                    title = "Rabattmarkerl noch nicht abgefragt",
                    body = "Tippe auf „Abrufen“, um den aktuellen Sammelaktionsstatus zu prüfen.",
                )
                is RabattmarkerlState.ActiveCampaign -> ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text("Aktive Rabattmarkerl-Aktion", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "${state.collectedAmount} gesammelte Markerl",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("Sammelzeitraum: ${formatIsoRange(state.collectFromIso, state.collectToIso)}")
                        Text("Einlösezeitraum: ${formatIsoRange(state.useFromIso, state.useToIso)}")
                        Text(
                            text = "Digitales Sammeln aktiviert: ${if (state.digitalCollectingEnabled) "Ja" else "Nein"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                is RabattmarkerlState.NoActiveCampaign -> Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "Keine aktive Rabattmarkerl-Aktion",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = state.serverMessage ?: "Derzeit läuft keine aktive Rabattmarkerl-Sammelaktion.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Statusklassifikation: HTTP ${state.httpStatus}" +
                                (if (state.publicInfoReturned204) " + public/rabattmarkerl/info HTTP 204" else "") +
                                " — kein Authentifizierungsfehler.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Property digitalRabattmarkerl: ${if (state.digitalCollectingPropertyEnabled) "aktiv" else "inaktiv"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                is RabattmarkerlState.ApiOrNetworkError -> Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = StatusDanger.copy(alpha = 0.12f)),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text("API- oder Netzwerkfehler", style = MaterialTheme.typography.titleLarge, color = StatusDanger)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "HTTP ${state.httpStatus ?: "—"}: ${state.redactedError}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineTabContent(events: List<PromotionChangeEvent>) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (events.isEmpty()) {
            item {
                EmptyStateCard(
                    title = "Noch keine Änderungen protokolliert",
                    body = "Bei wiederholten Abrufen dokumentiert Groschen alle beobachteten Änderungen getrennt nach Server-Bestätigung und lokaler Ableitung.",
                )
            }
        } else {
            items(events, key = { it.eventId }) { ev ->
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = ev.title,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            AuthorityPill(authority = ev.authority)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(text = ev.summary, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${ViennaTime.formatViennaDateTime(ev.observedAtEpochMs)} • ${ev.changeKind.name}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JokerDetailDialog(
    joker: JokerBenefit,
    isLoading: Boolean,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(joker.detailTitle ?: "SPAR-Joker Details") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                AuthorityPill(authority = joker.statusAuthority)
                Text("Typ: ${joker.promotionType}", style = MaterialTheme.typography.bodyMedium)
                Text("Gültig: ${formatIsoRange(joker.validFromIso, joker.validToIso)}")
                joker.validAtText?.let { Text("Einlösbar bei: $it") }
                if (joker.redeemed) {
                    Text(
                        text = "Eingelöst: ${joker.redeemedDateIso?.let { formatSingleIso(it) } ?: "Ja (Server bestätigt)"}",
                        color = StatusSuccess,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                joker.detailDescription?.takeIf { it.isNotBlank() }?.let {
                    HorizontalDivider()
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                joker.conditionsText?.takeIf { it.isNotBlank() }?.let {
                    HorizontalDivider()
                    Text("Bedingungen (vom Server):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

@Composable
private fun VoucherDetailDialog(
    voucher: VoucherBenefit,
    isLoading: Boolean,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(voucher.title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                AuthorityPill(authority = voucher.statusAuthority)
                if (voucher.priceText.isNotBlank()) {
                    Text(
                        text = "${voucher.priceText} ${voucher.priceDescription}".trim(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text("Gültig: ${formatIsoRange(voucher.validFromIso, voucher.validToIso)}")
                voucher.redeemableCount?.let { Text("Einlösbar: ${it}x") }
                voucher.validAtText?.let { Text("Einlösbar bei: $it") }
                    ?: if (voucher.validAtTypes.isNotEmpty()) {
                        Text("Märkte: ${voucher.validAtTypes.joinToString(", ") { it.uppercase() }}")
                    } else Unit
                if (voucher.description.isNotBlank()) {
                    HorizontalDivider()
                    Text(voucher.description, style = MaterialTheme.typography.bodyMedium)
                }
                voucher.conditionsText?.takeIf { it.isNotBlank() }?.let {
                    HorizontalDivider()
                    Text("Einlösebedingungen (vom Server):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

@Composable
internal fun AuthorityPill(authority: StatusAuthority) {
    val isServer = authority == StatusAuthority.SERVER_CONFIRMED
    Surface(
        shape = RoundedCornerShape(50),
        color = if (isServer) StatusSuccess.copy(alpha = 0.14f) else StatusWarning.copy(alpha = 0.16f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isServer) {
                Icon(Icons.Default.Verified, contentDescription = null, tint = StatusSuccess, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = if (isServer) "Server bestätigt" else "Lokal abgeleitet",
                style = MaterialTheme.typography.labelMedium,
                color = if (isServer) StatusSuccess else StatusWarning,
            )
        }
    }
}

@Composable
private fun StatusTag(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
internal fun EmptyStateCard(title: String, body: String) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatSingleIso(iso: String): String =
    ViennaTime.parseIsoToInstantOrNull(iso)?.let { ViennaTime.formatViennaDateTime(it.toEpochMilli()) } ?: iso

private fun formatIsoRange(fromIso: String, toIso: String): String =
    "${formatSingleIso(fromIso)} – ${formatSingleIso(toIso)}"
