package org.groschen.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.components.EmptyPlaceholder
import org.groschen.app.ui.components.SmallTag
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.model.ResearchApiLogEntry
import org.groschen.core.model.ViennaTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperModeScreen(
    tokenStatusSummary: String,
    entries: List<ResearchApiLogEntry>,
    onBack: () -> Unit,
    onClearLogs: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Entwicklermodus") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
                actions = {
                    IconButton(onClick = onClearLogs) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Leeren")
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Token-Status", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = tokenStatusSummary,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Tokens, Passwörter, UIDs und AUIDs werden automatisch redigiert.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (entries.isEmpty()) {
                item {
                    EmptyPlaceholder(
                        title = "Keine API-Aufrufe",
                        subtitle = "Redigierte Requests, HTTP-Status, DTO-Checks und Diffs erscheinen hier.",
                    )
                }
            } else {
                items(entries, key = { it.logId }) { log ->
                    ApiLogCard(log = log)
                }
            }
        }
    }
}

@Composable
private fun ApiLogCard(log: ResearchApiLogEntry) {
    val statusColor = when (log.responseStatus) {
        in 200..299 -> StatusSuccess
        404, 204 -> StatusWarning
        else -> StatusDanger
    }

    OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${log.httpMethod} ${log.endpointKey}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                SmallTag(
                    label = "${log.responseStatus ?: "ERR"} · ${log.durationMs}ms",
                    color = statusColor,
                )
            }

            Text(
                text = log.redactedEndpointUrl,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = buildString {
                    append(ViennaTime.formatViennaDateTime(log.timestampEpochMs))
                    log.remainingRateLimitQuota?.let { append(" · Quota: $it") }
                    if (log.retryCount > 0) append(" · Retries: ${log.retryCount}")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            log.dtoValidation?.let { dto ->
                HorizontalDivider()
                Text(
                    text = "DTO ${dto.dtoName}: ${if (dto.isValid) "OK" else "${dto.schemaErrors.size} Fehler"}" +
                        if (dto.extraUnmodeledFields.isNotEmpty()) " · Extra: ${dto.extraUnmodeledFields.joinToString()}" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (dto.isValid) StatusSuccess else StatusDanger,
                )
            }

            if (log.diffFromPreviousResponse.isNotEmpty()) {
                Text(
                    text = log.diffFromPreviousResponse.joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            log.redactedErrorDetail?.let { err ->
                Text(text = err, style = MaterialTheme.typography.labelMedium, color = StatusDanger)
            }

            HorizontalDivider()
            Text(
                text = log.redactedResponseSummary,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
