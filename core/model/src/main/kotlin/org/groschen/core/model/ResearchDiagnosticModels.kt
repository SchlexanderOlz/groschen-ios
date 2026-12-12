package org.groschen.core.model

import kotlinx.serialization.Serializable

@Serializable
data class DtoValidationReport(
    val dtoName: String,
    val isValid: Boolean,
    val schemaErrors: List<String> = emptyList(),
    val presentExpectedFields: List<String> = emptyList(),
    val missingExpectedFields: List<String> = emptyList(),
    val extraUnmodeledFields: List<String> = emptyList(),
)

/**
 * Redacted API call diagnostic entry for Groschen's Developer / Research Mode.
 *
 * Guaranteed free of passwords, raw JWTs, session secrets, user secrets, AUIDs, and CDC UIDs.
 */
@Serializable
data class ResearchApiLogEntry(
    val logId: String,
    val timestampEpochMs: Long,
    val timestampIsoUtc: String,
    val httpMethod: String,
    val redactedEndpointUrl: String,
    val endpointKey: String,
    val responseStatus: Int?,
    val durationMs: Long,
    val remainingRateLimitQuota: String? = null,
    val redactedResponseSummary: String,
    val dtoValidation: DtoValidationReport? = null,
    val diffFromPreviousResponse: List<String> = emptyList(),
    val authAndTokenStatusSummary: String,
    val redactedErrorDetail: String? = null,
    val retryCount: Int = 0,
)
