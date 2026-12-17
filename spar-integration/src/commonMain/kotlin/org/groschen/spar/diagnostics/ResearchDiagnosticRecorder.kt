package org.groschen.spar.diagnostics

import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.groschen.core.model.DtoValidationReport
import org.groschen.core.model.Redactor
import org.groschen.core.model.ResearchApiLogEntry

/**
 * Redacted in-memory diagnostic recorder for Groschen's Developer / Research Mode.
 *
 * Computes structural response diffs across successive calls to the same endpoint key while
 * scrubbing all tokens, secrets, passwords, AUIDs, and CDC UIDs prior to retention.
 */
@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
class ResearchDiagnosticRecorder(
    private val maxEntries: Int = 150,
    private val clockEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val lock = SynchronizedObject()
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true }
    private val previousSanitizedPayloads = mutableMapOf<String, JsonElement>()
    private val _entries = MutableStateFlow<List<ResearchApiLogEntry>>(emptyList())
    val entries: StateFlow<List<ResearchApiLogEntry>> = _entries.asStateFlow()

    fun recordApiCall(
        endpointKey: String,
        httpMethod: String,
        rawUrl: String,
        statusCode: Int?,
        durationMs: Long,
        remainingQuota: String?,
        rawResponseJson: String?,
        dtoValidation: DtoValidationReport?,
        authStatusSummary: String,
        rawErrorDetail: String? = null,
        retryCount: Int = 0,
    ): ResearchApiLogEntry {
        val nowMs = clockEpochMs()
        val redactedUrl = Redactor.redactUrl(rawUrl)
        val parsedSanitized: JsonElement? = rawResponseJson
            ?.takeIf { it.isNotBlank() }
            ?.let { raw ->
                runCatching { Redactor.redactJsonElement(json.parseToJsonElement(raw)) }.getOrNull()
            }

        val summaryText = when {
            parsedSanitized != null -> summarizeJson(parsedSanitized)
            !rawResponseJson.isNullOrBlank() -> Redactor.redactText(rawResponseJson).take(400)
            else -> "(empty body)"
        }

        return synchronized(lock) {
            val prev = previousSanitizedPayloads[endpointKey]
            val diffs = if (parsedSanitized != null && prev != null) {
                computeElementDiffs(prev, parsedSanitized)
            } else if (parsedSanitized != null) {
                listOf("Initial observation recorded for $endpointKey")
            } else {
                emptyList()
            }

            if (parsedSanitized != null && statusCode != null && statusCode in 200..299) {
                previousSanitizedPayloads[endpointKey] = parsedSanitized
            }

            val entry = ResearchApiLogEntry(
                logId = Uuid.random().toString(),
                timestampEpochMs = nowMs,
                timestampIsoUtc = Instant.fromEpochMilliseconds(nowMs).toString(),
                httpMethod = httpMethod.uppercase(),
                redactedEndpointUrl = redactedUrl,
                endpointKey = endpointKey,
                responseStatus = statusCode,
                durationMs = durationMs,
                remainingRateLimitQuota = remainingQuota?.let { Redactor.redactText(it) },
                redactedResponseSummary = summaryText,
                dtoValidation = dtoValidation,
                diffFromPreviousResponse = diffs,
                authAndTokenStatusSummary = Redactor.redactText(authStatusSummary),
                redactedErrorDetail = rawErrorDetail?.let { Redactor.redactText(it) },
                retryCount = retryCount,
            )

            val updated = (listOf(entry) + _entries.value).take(maxEntries)
            _entries.value = updated
            entry
        }
    }

    fun clear() = synchronized(lock) {
        previousSanitizedPayloads.clear()
        _entries.value = emptyList()
    }

    private fun summarizeJson(element: JsonElement): String {
        val raw = element.toString()
        return if (raw.length <= 750) raw else raw.take(750) + "…"
    }

    private fun computeElementDiffs(oldEl: JsonElement, newEl: JsonElement): List<String> {
        val diffs = mutableListOf<String>()
        diffWalk("", oldEl, newEl, diffs, maxDiffs = 15)
        return if (diffs.isEmpty()) listOf("No structural/value changes since previous call") else diffs
    }

    private fun diffWalk(
        path: String,
        oldEl: JsonElement,
        newEl: JsonElement,
        out: MutableList<String>,
        maxDiffs: Int,
    ) {
        if (out.size >= maxDiffs || oldEl == newEl) return
        val label = path.ifEmpty { "$" }
        when {
            oldEl is JsonObject && newEl is JsonObject -> {
                val allKeys = (oldEl.keys + newEl.keys).sorted()
                for (k in allKeys) {
                    if (out.size >= maxDiffs) return
                    val childPath = if (path.isEmpty()) k else "$path.$k"
                    val ov = oldEl[k]
                    val nv = newEl[k]
                    when {
                        ov == null && nv != null -> out += "+ Added field '$childPath'"
                        ov != null && nv == null -> out += "- Removed field '$childPath'"
                        ov != null && nv != null -> diffWalk(childPath, ov, nv, out, maxDiffs)
                    }
                }
            }
            oldEl is JsonArray && newEl is JsonArray -> {
                if (oldEl.size != newEl.size) {
                    out += "~ Array '$label' count changed: ${oldEl.size} -> ${newEl.size}"
                }
                val common = minOf(oldEl.size, newEl.size, 10)
                for (i in 0 until common) {
                    diffWalk("$label[$i]", oldEl[i], newEl[i], out, maxDiffs)
                }
            }
            oldEl is JsonPrimitive && newEl is JsonPrimitive -> {
                out += "~ Changed '$label': ${oldEl.toString().take(48)} -> ${newEl.toString().take(48)}"
            }
            else -> {
                out += "~ Type changed at '$label'"
            }
        }
    }
}
