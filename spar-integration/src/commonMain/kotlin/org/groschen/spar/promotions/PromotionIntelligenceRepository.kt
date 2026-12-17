package org.groschen.spar.promotions

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.io.files.Path
import kotlinx.serialization.json.Json
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.CheckoutJokerProperties
import org.groschen.core.model.JokerBenefit
import org.groschen.core.model.PromotionChangeEvent
import org.groschen.core.model.PromotionChangeKind
import org.groschen.core.model.RabattmarkerlState
import org.groschen.core.model.StatusAuthority
import org.groschen.core.model.ViennaTime
import org.groschen.core.model.VoucherBenefit
import org.groschen.core.model.VoucherHintSettings
import org.groschen.spar.notifications.ExpiryReminderScheduler
import org.groschen.spar.storage.deleteStoredFile
import org.groschen.spar.storage.readStoredFile
import org.groschen.spar.storage.storedFileSizeOrNull
import org.groschen.spar.storage.writeStoredFileAtomically
import org.groschen.spar.util.runCatchingExceptCancellation

@Serializable
data class PromotionArchiveState(
    val activeJokers: List<JokerBenefit> = emptyList(),
    val historicalJokers: List<JokerBenefit> = emptyList(),
    val activeVouchers: List<VoucherBenefit> = emptyList(),
    val historicalVouchers: List<VoucherBenefit> = emptyList(),
    val voucherHintSettings: VoucherHintSettings? = null,
    val rabattmarkerlState: RabattmarkerlState? = null,
    val checkoutProperties: CheckoutJokerProperties = CheckoutJokerProperties(),
    val officialJokerTermsText: String? = null,
    val changeTimeline: List<PromotionChangeEvent> = emptyList(),
    val lastRefreshedAtEpochMs: Long? = null,
    val lastRefreshIdentityFingerprint: String? = null,
    val qrCodeCheckoutFlag: Boolean = false,
) {
    val unredeemedActiveJokerCount: Int
        get() = activeJokers.count { it.isActiveUnredeemed }

    fun expiringSoonSummary(nowEpochMs: Long, withinHours: Long = 36L): List<String> {
        val alerts = mutableListOf<String>()
        val expiringJokers = activeJokers.count {
            it.isActiveUnredeemed && ViennaTime.isExpiringWithinHours(it.validToIso, nowEpochMs, withinHours)
        }
        if (expiringJokers > 0) {
            alerts += "$expiringJokers aktive SPAR-Joker laufen innerhalb von $withinHours Std. ab"
        }
        val expiringVouchers = activeVouchers.count {
            !it.isPreview && ViennaTime.isExpiringWithinHours(it.validToIso, nowEpochMs, withinHours)
        }
        if (expiringVouchers > 0) {
            alerts += "$expiringVouchers Gutscheine laufen innerhalb von $withinHours Std. ab"
        }
        return alerts
    }
}

/**
 * Persistent Promotion & Benefit Intelligence repository.
 *
 * Strictly enforces promotion truthfulness rules:
 * - Never invents eligibility rules.
 * - Never claims a benefit was redeemed unless `redeemed == true` or `redeemedDateIso != null`
 *   is confirmed by the server.
 * - Never assumes a missing promotion implies user ineligibility.
 * - Preserves all previously observed Jokers and vouchers in [PromotionArchiveState.historicalJokers]
 *   and [PromotionArchiveState.historicalVouchers] when they disappear, expire, or are redeemed.
 * - Explicitly tags every status and change event with [StatusAuthority.SERVER_CONFIRMED] vs
 *   [StatusAuthority.LOCALLY_INFERRED].
 */
@OptIn(ExperimentalUuidApi::class)
class PromotionIntelligenceRepository(
    private val storageFile: Path,
    private val promotionsService: SparPromotionsService,
    private val serverClock: ServerTimeClock,
    private val maxTimelineEvents: Int = 250,
    /**
     * Context for the blocking file I/O of the persist block. Production passes `Dispatchers.IO` so the
     * file is never written on the main thread; the default keeps the caller's context.
     */
    private val ioContext: CoroutineContext = EmptyCoroutineContext,
    /**
     * Told about the archive after every successful refresh and after clearing, so a platform can keep its
     * local expiry reminders in step. A failure here never fails the refresh.
     */
    private val reminderScheduler: ExpiryReminderScheduler = ExpiryReminderScheduler.None,
) {
    /**
     * Mutual exclusion for the merge-and-persist blocks. They contain no network call, so the lock is
     * never held while waiting for the server. [Mutex] is not reentrant: nothing inside `withLock`
     * may take the lock again.
     */
    private val lock = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<PromotionArchiveState> = _state.asStateFlow()

    suspend fun refreshAllForIdentity(cdcUid: String, identityFingerprint: String): PromotionArchiveState {
        val nowMs = serverClock.nowEpochMillis()
        // Everything read from `_state` before or between the network calls can be stale by the time the
        // merge runs (another coroutine may have persisted in the meantime). Fallbacks are therefore only
        // *decided* here and resolved against the current state inside the lock below.
        val features = runCatchingExceptCancellation { promotionsService.fetchFeatureFlags(cdcUid) }
            .getOrDefault(FeatureFlagsSnapshot())
        val fetchedProps = runCatchingExceptCancellation { promotionsService.fetchCheckoutProperties(cdcUid) }
            .getOrNull()
        val jokersResult = promotionsService.fetchJokersOverview(cdcUid)
        val vouchersResult = promotionsService.fetchVouchersOverview(cdcUid)
        val rabattState = promotionsService.fetchRabattmarkerlStatus(
            cdcUid = cdcUid,
            digitalCollectingPropertyEnabled = (fetchedProps ?: _state.value.checkoutProperties).digitalRabattmarkerl,
        )
        val fetchedTerms = if (_state.value.officialJokerTermsText == null) {
            runCatchingExceptCancellation { promotionsService.fetchOfficialJokerTermsPlainText() }.getOrNull()
        } else {
            null
        }

        val refreshed = lock.withLock {
            val prev = _state.value
            val sameIdentity = prev.lastRefreshIdentityFingerprint == null ||
                prev.lastRefreshIdentityFingerprint == identityFingerprint

            val newEvents = mutableListOf<PromotionChangeEvent>()

            val (mergedActiveJokers, mergedHistJokers) = reconcileJokers(
                previousActive = prev.activeJokers,
                previousHistorical = prev.historicalJokers,
                incoming = jokersResult.jokers,
                sameIdentityContext = sameIdentity,
                identityFingerprint = identityFingerprint,
                nowMs = nowMs,
                eventsOut = newEvents,
            )

            val (mergedActiveVouchers, mergedHistVouchers) = reconcileVouchers(
                previousActive = prev.activeVouchers,
                previousHistorical = prev.historicalVouchers,
                incoming = vouchersResult.vouchers,
                sameIdentityContext = sameIdentity,
                identityFingerprint = identityFingerprint,
                nowMs = nowMs,
                eventsOut = newEvents,
            )

            val nextState = prev.copy(
                activeJokers = mergedActiveJokers,
                historicalJokers = mergedHistJokers,
                activeVouchers = mergedActiveVouchers,
                historicalVouchers = mergedHistVouchers,
                voucherHintSettings = vouchersResult.hintSettings ?: prev.voucherHintSettings,
                rabattmarkerlState = rabattState,
                checkoutProperties = fetchedProps ?: prev.checkoutProperties,
                officialJokerTermsText = prev.officialJokerTermsText ?: fetchedTerms,
                changeTimeline = (newEvents + prev.changeTimeline).take(maxTimelineEvents),
                lastRefreshedAtEpochMs = nowMs,
                lastRefreshIdentityFingerprint = identityFingerprint,
                qrCodeCheckoutFlag = features.qrCodeCheckout,
            )
            persistLocked(nextState)
            nextState
        }
        rescheduleReminders(refreshed)
        return refreshed
    }

    suspend fun loadJokerDetail(cdcUid: String, jokerId: String): JokerBenefit {
        val current = _state.value.activeJokers.firstOrNull { it.id == jokerId }
            ?: _state.value.historicalJokers.firstOrNull { it.id == jokerId }
            ?: throw IllegalArgumentException("Unbekannte Joker-ID: $jokerId")
        val detailed = promotionsService.fetchJokerDetail(cdcUid, current)
        lock.withLock {
            val prev = _state.value
            val next = prev.copy(
                activeJokers = prev.activeJokers.map { if (it.id == jokerId) detailed else it },
                historicalJokers = prev.historicalJokers.map { if (it.id == jokerId) detailed else it },
            )
            persistLocked(next)
        }
        return detailed
    }

    suspend fun loadVoucherDetail(cdcUid: String, voucherId: String): VoucherBenefit {
        val current = _state.value.activeVouchers.firstOrNull { it.id == voucherId }
            ?: _state.value.historicalVouchers.firstOrNull { it.id == voucherId }
            ?: throw IllegalArgumentException("Unbekannte Gutschein-ID: $voucherId")
        val detailed = promotionsService.fetchVoucherDetail(cdcUid, current)
        lock.withLock {
            val prev = _state.value
            val next = prev.copy(
                activeVouchers = prev.activeVouchers.map { if (it.id == voucherId) detailed else it },
                historicalVouchers = prev.historicalVouchers.map { if (it.id == voucherId) detailed else it },
            )
            persistLocked(next)
        }
        return detailed
    }

    suspend fun updateCheckoutJokerSelection(
        cdcUid: String,
        autoRedemption: Boolean,
        selectedJokersCount: Int,
    ): CheckoutJokerProperties {
        val updated = promotionsService.updateCheckoutJokerSelection(
            cdcUid = cdcUid,
            promoAutoRedemption = autoRedemption,
            numberOfSelectedJokers = selectedJokersCount,
        )
        lock.withLock {
            persistLocked(_state.value.copy(checkoutProperties = updated))
        }
        return updated
    }

    suspend fun clearPromotionCacheOnly() {
        lock.withLock {
            withContext(ioContext) {
                deleteStoredFile(storageFile)
                _state.value = PromotionArchiveState()
            }
        }
        rescheduleReminders(PromotionArchiveState())
    }

    private suspend fun rescheduleReminders(state: PromotionArchiveState) {
        runCatchingExceptCancellation { reminderScheduler.reschedule(state) }
    }

    private fun reconcileJokers(
        previousActive: List<JokerBenefit>,
        previousHistorical: List<JokerBenefit>,
        incoming: List<JokerBenefit>,
        sameIdentityContext: Boolean,
        identityFingerprint: String,
        nowMs: Long,
        eventsOut: MutableList<PromotionChangeEvent>,
    ): Pair<List<JokerBenefit>, List<JokerBenefit>> {
        val prevById = (previousHistorical + previousActive).associateBy { it.id }
        val incomingIds = incoming.map { it.id }.toSet()

        val mergedIncoming = incoming.map { inc ->
            val prior = prevById[inc.id]
            // Retain previously fetched detail fields (conditionsText, title, validAt) across refreshes
            val enriched = if (prior != null) {
                inc.copy(
                    detailTitle = inc.detailTitle ?: prior.detailTitle,
                    detailDescription = inc.detailDescription ?: prior.detailDescription,
                    conditionsText = inc.conditionsText ?: prior.conditionsText,
                    validAtText = inc.validAtText ?: prior.validAtText,
                    validAtTypes = inc.validAtTypes.ifEmpty { prior.validAtTypes },
                )
            } else {
                inc
            }

            if (prior == null) {
                eventsOut += PromotionChangeEvent(
                    eventId = Uuid.random().toString(),
                    category = BenefitCategory.JOKER,
                    promotionId = enriched.id,
                    title = enriched.detailTitle ?: "-25% SPAR-Joker (${enriched.promotionType})",
                    changeKind = PromotionChangeKind.NEWLY_OBSERVED,
                    authority = StatusAuthority.SERVER_CONFIRMED,
                    summary = "Vom Server neu zugewiesen (gültig bis ${formatIsoForSummary(enriched.validToIso)}).",
                    observedAtEpochMs = nowMs,
                    identityFingerprint = identityFingerprint,
                )
            } else {
                if (!prior.redeemed && enriched.redeemed) {
                    eventsOut += PromotionChangeEvent(
                        eventId = Uuid.random().toString(),
                        category = BenefitCategory.JOKER,
                        promotionId = enriched.id,
                        title = enriched.detailTitle ?: "-25% SPAR-Joker (${enriched.promotionType})",
                        changeKind = PromotionChangeKind.REDEEMED_SERVER_CONFIRMED,
                        authority = StatusAuthority.SERVER_CONFIRMED,
                        summary = "Einlösung vom Server bestätigt" +
                            (enriched.redeemedDateIso?.let { " am ${formatIsoForSummary(it)}" } ?: "."),
                        observedAtEpochMs = nowMs,
                        identityFingerprint = identityFingerprint,
                    )
                }
                if (prior.isScratched != enriched.isScratched) {
                    eventsOut += PromotionChangeEvent(
                        eventId = Uuid.random().toString(),
                        category = BenefitCategory.JOKER,
                        promotionId = enriched.id,
                        title = enriched.detailTitle ?: "-25% SPAR-Joker",
                        changeKind = PromotionChangeKind.SCRATCH_STATE_CHANGED,
                        authority = StatusAuthority.SERVER_CONFIRMED,
                        summary = "Rubbelstatus geändert: ${prior.isScratched} -> ${enriched.isScratched}.",
                        observedAtEpochMs = nowMs,
                        identityFingerprint = identityFingerprint,
                    )
                }
                if (prior.validToIso != enriched.validToIso) {
                    eventsOut += PromotionChangeEvent(
                        eventId = Uuid.random().toString(),
                        category = BenefitCategory.JOKER,
                        promotionId = enriched.id,
                        title = enriched.detailTitle ?: "-25% SPAR-Joker",
                        changeKind = PromotionChangeKind.VALIDITY_OR_TERMS_UPDATED,
                        authority = StatusAuthority.SERVER_CONFIRMED,
                        summary = "Gültigkeitsende geändert auf ${formatIsoForSummary(enriched.validToIso)}.",
                        observedAtEpochMs = nowMs,
                        identityFingerprint = identityFingerprint,
                    )
                }
            }
            enriched
        }

        // Preserve any previously active Jokers that disappeared from the incoming server response
        val newlyHistorical = mutableListOf<JokerBenefit>()
        for (old in previousActive) {
            if (old.id !in incomingIds) {
                if (!sameIdentityContext) {
                    newlyHistorical += old.copy(
                        statusAuthority = StatusAuthority.LOCALLY_INFERRED,
                        lifecycleNote = "Beobachtet unter vorheriger Identität (archiviert).",
                    )
                } else if (ViennaTime.isExpired(old.validToIso, nowMs)) {
                    eventsOut += PromotionChangeEvent(
                        eventId = Uuid.random().toString(),
                        category = BenefitCategory.JOKER,
                        promotionId = old.id,
                        title = old.detailTitle ?: "-25% SPAR-Joker (${old.promotionType})",
                        changeKind = PromotionChangeKind.EXPIRED_PAST_VALID_TO,
                        authority = StatusAuthority.LOCALLY_INFERRED,
                        summary = "Lokal abgeleitet: Gültigkeitszeitraum abgelaufen (${formatIsoForSummary(old.validToIso)}); nicht mehr in Serverantwort.",
                        observedAtEpochMs = nowMs,
                        identityFingerprint = identityFingerprint,
                    )
                    newlyHistorical += old.copy(
                        statusAuthority = StatusAuthority.LOCALLY_INFERRED,
                        lifecycleNote = "Abgelaufen (kein Einlösenachweis vom Server).",
                    )
                } else {
                    eventsOut += PromotionChangeEvent(
                        eventId = Uuid.random().toString(),
                        category = BenefitCategory.JOKER,
                        promotionId = old.id,
                        title = old.detailTitle ?: "-25% SPAR-Joker (${old.promotionType})",
                        changeKind = PromotionChangeKind.DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE,
                        authority = StatusAuthority.LOCALLY_INFERRED,
                        summary = "Lokal beobachtet: Nicht mehr in Serverantwort vor Ablaufdatum — kein Server-Einlösenachweis vorhanden.",
                        observedAtEpochMs = nowMs,
                        identityFingerprint = identityFingerprint,
                    )
                    newlyHistorical += old.copy(
                        statusAuthority = StatusAuthority.LOCALLY_INFERRED,
                        lifecycleNote = "Nicht mehr in Serverantwort gelistet (kein Einlösenachweis).",
                    )
                }
            }
        }

        val combinedHistorical = (newlyHistorical + previousHistorical)
            .filter { it.id !in incomingIds }
            .distinctBy { it.id }

        return mergedIncoming to combinedHistorical
    }

    private fun reconcileVouchers(
        previousActive: List<VoucherBenefit>,
        previousHistorical: List<VoucherBenefit>,
        incoming: List<VoucherBenefit>,
        sameIdentityContext: Boolean,
        identityFingerprint: String,
        nowMs: Long,
        eventsOut: MutableList<PromotionChangeEvent>,
    ): Pair<List<VoucherBenefit>, List<VoucherBenefit>> {
        val prevById = (previousHistorical + previousActive).associateBy { it.id }
        val incomingIds = incoming.map { it.id }.toSet()

        val mergedIncoming = incoming.map { inc ->
            val prior = prevById[inc.id]
            val enriched = if (prior != null) {
                inc.copy(
                    conditionsText = inc.conditionsText ?: prior.conditionsText,
                    validAtText = inc.validAtText ?: prior.validAtText,
                    priceDescription = inc.priceDescription.ifEmpty { prior.priceDescription },
                    detailImageUrl = inc.detailImageUrl ?: prior.detailImageUrl,
                )
            } else {
                inc
            }

            if (prior == null) {
                eventsOut += PromotionChangeEvent(
                    eventId = Uuid.random().toString(),
                    category = BenefitCategory.VOUCHER,
                    promotionId = enriched.id,
                    title = enriched.title,
                    changeKind = PromotionChangeKind.NEWLY_OBSERVED,
                    authority = StatusAuthority.SERVER_CONFIRMED,
                    summary = "Gutschein vom Server gelistet (gültig bis ${formatIsoForSummary(enriched.validToIso)}).",
                    observedAtEpochMs = nowMs,
                    identityFingerprint = identityFingerprint,
                )
            } else if (prior.validToIso != enriched.validToIso || prior.redeemableCount != enriched.redeemableCount) {
                eventsOut += PromotionChangeEvent(
                    eventId = Uuid.random().toString(),
                    category = BenefitCategory.VOUCHER,
                    promotionId = enriched.id,
                    title = enriched.title,
                    changeKind = PromotionChangeKind.VALIDITY_OR_TERMS_UPDATED,
                    authority = StatusAuthority.SERVER_CONFIRMED,
                    summary = "Serverwerte geändert (einlösbar: ${prior.redeemableCount} -> ${enriched.redeemableCount}).",
                    observedAtEpochMs = nowMs,
                    identityFingerprint = identityFingerprint,
                )
            }
            enriched
        }

        val newlyHistorical = mutableListOf<VoucherBenefit>()
        for (old in previousActive) {
            if (old.id !in incomingIds) {
                if (sameIdentityContext) {
                    val expired = ViennaTime.isExpired(old.validToIso, nowMs)
                    eventsOut += PromotionChangeEvent(
                        eventId = Uuid.random().toString(),
                        category = BenefitCategory.VOUCHER,
                        promotionId = old.id,
                        title = old.title,
                        changeKind = if (expired) {
                            PromotionChangeKind.EXPIRED_PAST_VALID_TO
                        } else {
                            PromotionChangeKind.DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE
                        },
                        authority = StatusAuthority.LOCALLY_INFERRED,
                        summary = if (expired) {
                            "Lokal abgeleitet: Gutschein nach Gültigkeitsende archiviert."
                        } else {
                            "Lokal beobachtet: Gutschein nicht mehr in aktueller Serverantwort enthalten (kein Einlösenachweis)."
                        },
                        observedAtEpochMs = nowMs,
                        identityFingerprint = identityFingerprint,
                    )
                }
                newlyHistorical += old.copy(statusAuthority = StatusAuthority.LOCALLY_INFERRED)
            }
        }

        val combinedHistorical = (newlyHistorical + previousHistorical)
            .filter { it.id !in incomingIds }
            .distinctBy { it.id }

        return mergedIncoming to combinedHistorical
    }

    private fun formatIsoForSummary(iso: String): String =
        ViennaTime.parseIsoToInstantOrNull(iso)?.let { ViennaTime.formatViennaDateTime(it.toEpochMilliseconds()) } ?: iso

    private fun loadFromDisk(): PromotionArchiveState {
        val size = storedFileSizeOrNull(storageFile)
        if (size == null || size == 0L) return PromotionArchiveState()
        return runCatching {
            json.decodeFromString<PromotionArchiveState>(readStoredFile(storageFile).decodeToString())
        }.getOrDefault(PromotionArchiveState())
    }

    /**
     * Writes the archive file (atomic rename) off the caller's thread and then publishes [next].
     * Must be called with [lock] held. The state is published inside the same block as the write, so a
     * cancellation can never leave the file and the in-memory state diverged.
     */
    private suspend fun persistLocked(next: PromotionArchiveState) {
        withContext(ioContext) {
            writeStoredFileAtomically(storageFile, json.encodeToString(next).encodeToByteArray(), ownerOnly = false)
            _state.value = next
        }
    }
}
