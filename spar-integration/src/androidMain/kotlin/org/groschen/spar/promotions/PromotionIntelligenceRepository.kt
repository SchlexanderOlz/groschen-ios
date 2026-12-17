package org.groschen.spar.promotions

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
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
class PromotionIntelligenceRepository(
    private val storageFile: File,
    private val promotionsService: SparPromotionsService,
    private val serverClock: ServerTimeClock,
    private val maxTimelineEvents: Int = 250,
) {
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<PromotionArchiveState> = _state.asStateFlow()

    fun refreshAllForIdentity(cdcUid: String, identityFingerprint: String): PromotionArchiveState {
        val nowMs = serverClock.nowEpochMillis()
        val features = runCatching { promotionsService.fetchFeatureFlags(cdcUid) }
            .getOrDefault(FeatureFlagsSnapshot())
        val props = runCatching { promotionsService.fetchCheckoutProperties(cdcUid) }
            .getOrDefault(_state.value.checkoutProperties)
        val jokersResult = promotionsService.fetchJokersOverview(cdcUid)
        val vouchersResult = promotionsService.fetchVouchersOverview(cdcUid)
        val rabattState = promotionsService.fetchRabattmarkerlStatus(
            cdcUid = cdcUid,
            digitalCollectingPropertyEnabled = props.digitalRabattmarkerl,
        )
        val termsText = _state.value.officialJokerTermsText
            ?: runCatching { promotionsService.fetchOfficialJokerTermsPlainText() }.getOrNull()

        return synchronized(lock) {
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
                checkoutProperties = props,
                officialJokerTermsText = termsText,
                changeTimeline = (newEvents + prev.changeTimeline).take(maxTimelineEvents),
                lastRefreshedAtEpochMs = nowMs,
                lastRefreshIdentityFingerprint = identityFingerprint,
                qrCodeCheckoutFlag = features.qrCodeCheckout,
            )
            persistLocked(nextState)
            nextState
        }
    }

    fun loadJokerDetail(cdcUid: String, jokerId: String): JokerBenefit {
        val current = _state.value.activeJokers.firstOrNull { it.id == jokerId }
            ?: _state.value.historicalJokers.firstOrNull { it.id == jokerId }
            ?: throw IllegalArgumentException("Unbekannte Joker-ID: $jokerId")
        val detailed = promotionsService.fetchJokerDetail(cdcUid, current)
        synchronized(lock) {
            val prev = _state.value
            val next = prev.copy(
                activeJokers = prev.activeJokers.map { if (it.id == jokerId) detailed else it },
                historicalJokers = prev.historicalJokers.map { if (it.id == jokerId) detailed else it },
            )
            persistLocked(next)
        }
        return detailed
    }

    fun loadVoucherDetail(cdcUid: String, voucherId: String): VoucherBenefit {
        val current = _state.value.activeVouchers.firstOrNull { it.id == voucherId }
            ?: _state.value.historicalVouchers.firstOrNull { it.id == voucherId }
            ?: throw IllegalArgumentException("Unbekannte Gutschein-ID: $voucherId")
        val detailed = promotionsService.fetchVoucherDetail(cdcUid, current)
        synchronized(lock) {
            val prev = _state.value
            val next = prev.copy(
                activeVouchers = prev.activeVouchers.map { if (it.id == voucherId) detailed else it },
                historicalVouchers = prev.historicalVouchers.map { if (it.id == voucherId) detailed else it },
            )
            persistLocked(next)
        }
        return detailed
    }

    fun updateCheckoutJokerSelection(
        cdcUid: String,
        autoRedemption: Boolean,
        selectedJokersCount: Int,
    ): CheckoutJokerProperties {
        val updated = promotionsService.updateCheckoutJokerSelection(
            cdcUid = cdcUid,
            promoAutoRedemption = autoRedemption,
            numberOfSelectedJokers = selectedJokersCount,
        )
        synchronized(lock) {
            persistLocked(_state.value.copy(checkoutProperties = updated))
        }
        return updated
    }

    fun clearPromotionCacheOnly() = synchronized(lock) {
        if (storageFile.exists()) storageFile.delete()
        _state.value = PromotionArchiveState()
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
                    eventId = UUID.randomUUID().toString(),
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
                        eventId = UUID.randomUUID().toString(),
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
                        eventId = UUID.randomUUID().toString(),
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
                        eventId = UUID.randomUUID().toString(),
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
                        eventId = UUID.randomUUID().toString(),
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
                        eventId = UUID.randomUUID().toString(),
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
                    eventId = UUID.randomUUID().toString(),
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
                    eventId = UUID.randomUUID().toString(),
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
                        eventId = UUID.randomUUID().toString(),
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
        ViennaTime.parseIsoToInstantOrNull(iso)?.let { ViennaTime.formatViennaDateTime(it.toEpochMilli()) } ?: iso

    private fun loadFromDisk(): PromotionArchiveState {
        if (!storageFile.exists() || storageFile.length() == 0L) return PromotionArchiveState()
        return runCatching {
            json.decodeFromString<PromotionArchiveState>(storageFile.readText(Charsets.UTF_8))
        }.getOrDefault(PromotionArchiveState())
    }

    private fun persistLocked(next: PromotionArchiveState) {
        storageFile.parentFile?.mkdirs()
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(json.encodeToString(next), Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(json.encodeToString(next), Charsets.UTF_8)
            tmp.delete()
        }
        _state.value = next
    }
}
