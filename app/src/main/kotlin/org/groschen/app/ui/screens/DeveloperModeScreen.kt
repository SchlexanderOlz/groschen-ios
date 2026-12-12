package org.groschen.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
                title = { Text("Entwickler- & Forschungsmodus") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
                actions = {
                    IconButton(onClick = onClearLogs) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Protokoll leeren")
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
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Token- & Sitzungsstatus (redigiert)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = tokenStatusSummary,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Alle Tokens, Passwörter, Session-Secrets, CDC-UIDs, AUIDs und Cookies werden vor der Speicherung automatisch durch [REDACTED] ersetzt.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (entries.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "Keine API-Diagnosen aufgezeichnet",
                        body = "Sobald API-Aufrufe durchgeführt werden, erscheinen hier Methode, redigierte URL, Statuscode, Laufzeit, Rate-Limit-Quote, DTO-Validierung und Antwort-Diffs.",
                    )
                }
            } else {
                items(entries, key = { it.logId }) { log ->
                    DiagnosticLogCard(log = log)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticLogCard(log: ResearchApiLogEntry) {
    val statusColor = when (log.responseStatus) {
        in 200..299 -> StatusSuccess
        404, 204 -> StatusWarning
        else -> StatusDanger
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${log.httpMethod} • ${log.endpointKey}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = "HTTP ${log.responseStatus ?: "ERR"} • ${log.durationMs}ms",
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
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
                    log.remainingRateLimitQuota?.let { append(" • Quota: $it") }
                    if (log.retryCount > 0) append(" • Retries: ${log.retryCount}")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "Auth: ${log.authAndTokenStatusSummary}",
                style = MaterialTheme.typography.labelMedium,
            )

            log.dtoValidation?.let { dto ->
                HorizontalDivider()
                Text(
                    text = "DTO ${dto.dtoName}: ${if (dto.isValid) "VALID" else "ERRORS (${dto.schemaErrors.size})"}" +
                        if (dto.extraUnmodeledFields.isNotEmpty()) " • Extra: ${dto.extraUnmodeledFields.joinToString()}" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (dto.isValid) StatusSuccess else StatusDanger,
                )
                if (dto.schemaErrors.isNotEmpty()) {
                    Text(
                        text = dto.schemaErrors.joinToString("\n"),
                        style = MaterialTheme.typography.labelMedium,
                        color = StatusDanger,
                    )
                }
            }

            if (log.diffFromPreviousResponse.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = "Diff:\n" + log.diffFromPreviousResponse.joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium,
                )
            }

            log.redactedErrorDetail?.let { err ->
                Text(
                    text = "Fehler: $err",
                    style = MaterialTheme.typography.labelMedium,
                    color = StatusDanger,
                )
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
