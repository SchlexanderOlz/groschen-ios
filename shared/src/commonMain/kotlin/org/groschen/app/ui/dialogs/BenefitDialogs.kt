package org.groschen.app.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.groschen.app.ui.components.formatIsoDateRange
import org.groschen.app.ui.components.formatIsoDateTime
import org.groschen.app.ui.theme.StatusSuccess
import org.groschen.core.model.JokerBenefit
import org.groschen.core.model.VoucherBenefit

@Composable
internal fun JokerDetailDialog(
    joker: JokerBenefit,
    isLoading: Boolean,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(joker.detailTitle ?: "SPAR-Joker") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text("Gültig: ${formatIsoDateRange(joker.validFromIso, joker.validToIso)}")
                joker.validAtText?.let { Text("Märkte: $it") }
                if (joker.redeemed) {
                    val dateInfo = joker.redeemedDateIso?.let { formatIsoDateTime(it) } ?: "Ja"
                    Text(
                        text = "Eingelöst: $dateInfo",
                        color = StatusSuccess,
                        fontWeight = FontWeight.Medium,
                    )
                }
                joker.detailDescription?.takeIf { it.isNotBlank() }?.let { desc ->
                    HorizontalDivider()
                    Text(desc, style = MaterialTheme.typography.bodyMedium)
                }
                joker.conditionsText?.takeIf { it.isNotBlank() }?.let { conditions ->
                    HorizontalDivider()
                    Text("Bedingungen", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text(conditions, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Schließen") }
        },
    )
}

@Composable
internal fun VoucherDetailDialog(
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
                if (voucher.priceText.isNotBlank()) {
                    Text(
                        text = "${voucher.priceText} ${voucher.priceDescription}".trim(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text("Gültig: ${formatIsoDateRange(voucher.validFromIso, voucher.validToIso)}")
                voucher.redeemableCount?.let { Text("Einlösbar: ${it}x") }
                val markets = voucher.validAtText ?: voucher.validAtTypes.takeIf { it.isNotEmpty() }
                    ?.joinToString(", ") { it.uppercase() }
                markets?.let { Text("Märkte: $it") }

                if (voucher.description.isNotBlank()) {
                    HorizontalDivider()
                    Text(voucher.description, style = MaterialTheme.typography.bodyMedium)
                }
                voucher.conditionsText?.takeIf { it.isNotBlank() }?.let { conditions ->
                    HorizontalDivider()
                    Text("Bedingungen", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text(conditions, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Schließen") }
        },
    )
}

@Composable
internal fun OfficialJokerTermsDialog(
    termsText: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Joker-Bedingungen") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(text = termsText, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Schließen") }
        },
    )
}
