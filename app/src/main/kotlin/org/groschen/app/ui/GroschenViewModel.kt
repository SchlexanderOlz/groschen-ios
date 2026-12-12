package org.groschen.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.groschen.app.GroschenAppContainer
import org.groschen.core.model.ArchivedReceiptRecord
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.JokerBenefit
import org.groschen.core.model.LedgerBackupImportResult
import org.groschen.core.model.LedgerSnapshotSummary
import org.groschen.core.model.Redactor
import org.groschen.core.model.ResearchApiLogEntry
import org.groschen.core.model.SavingsLedgerEntry
import org.groschen.core.model.SparCodeReadiness
import org.groschen.core.model.VoucherBenefit
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.identity.IdentityStatusSnapshot
import org.groschen.spar.promotions.PromotionArchiveState

data class UiOperationState(
    val isRefreshingPromotions: Boolean = false,
    val isSyncingReceipts: Boolean = false,
    val isIdentityBusy: Boolean = false,
    val isUpdatingCheckoutProps: Boolean = false,
    val isLoadingDetail: Boolean = false,
    val lastReceiptSyncNote: String? = null,
    val lastBackupExportJson: String? = null,
    val lastBackupImportResult: LedgerBackupImportResult? = null,
)

class GroschenViewModel(
    private val container: GroschenAppContainer,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    autoResumeOnStart: Boolean = true,
) : ViewModel() {

    val identityStatus: StateFlow<IdentityStatusSnapshot> = container.identityManager.status
    val promotionsState: StateFlow<PromotionArchiveState> = container.promotionsRepository.state
    val diagnosticsEntries: StateFlow<List<ResearchApiLogEntry>> = container.diagnosticsRecorder.entries

    val ledgerEntries: StateFlow<List<SavingsLedgerEntry>> = container.ledgerRepository.entries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val archivedReceipts: StateFlow<List<ArchivedReceiptRecord>> = container.ledgerRepository.receipts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val ledgerSummary: StateFlow<LedgerSnapshotSummary> = container.ledgerRepository.snapshotSummary
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            LedgerSnapshotSummary(
                lifetimeTotalCents = 0L,
                activeEntriesCount = 0,
                correctionEntriesCount = 0,
                distinctTripsCount = 0,
                flaggedDuplicateReceiptsCount = 0,
                monthlyStats = emptyList(),
                yearlyStats = emptyList(),
                categoryStats = emptyList(),
                recentTrips = emptyList(),
            ),
        )

    val identityHistory: StateFlow<List<IdentityHistoryRecord>> = container.ledgerRepository.enrichedIdentityHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _opState = MutableStateFlow(UiOperationState())
    val opState: StateFlow<UiOperationState> = _opState.asStateFlow()

    private val _selectedJokerDetail = MutableStateFlow<JokerBenefit?>(null)
    val selectedJokerDetail: StateFlow<JokerBenefit?> = _selectedJokerDetail.asStateFlow()

    private val _selectedVoucherDetail = MutableStateFlow<VoucherBenefit?>(null)
    val selectedVoucherDetail: StateFlow<VoucherBenefit?> = _selectedVoucherDetail.asStateFlow()

    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    init {
        if (autoResumeOnStart) {
            resumeSessionIfActive()
        }
    }

    fun currentInteropConfig(): SparInteropConfig = container.identityManager.effectiveInteropConfig()

    fun currentTokenStatusSummary(): String = container.identityManager.tokenManager.redactedStatusSummary()

    fun currentServerNowEpochMs(): Long = container.serverClock.nowEpochMillis()

    /**
     * Pure local evaluation of the active 15-second SPAR-Code (zero network requests).
     */
    fun evaluateSparCodeReadiness(): SparCodeReadiness {
        val status = identityStatus.value
        val cfg = container.identityManager.effectiveInteropConfig()
        val material = container.identityManager.activeSparIdMaterialOrNull()
        return container.sparCodeGenerator.evaluateReadiness(
            sparIntegrationEnabled = cfg.sparNetworkEnabled,
            lifecycleState = status.lifecycleState,
            auid = material?.first,
            encryptedUserSecret = material?.second,
            aesKeyUtf8 = cfg.totpAesKeyUtf8,
            pepperUtf8 = cfg.totpPepperUtf8,
            isOfflineCachedSession = status.isOfflineCachedSession,
            renderAsQrCode = promotionsState.value.qrCodeCheckoutFlag,
        )
    }

    // --- Identity Lifecycle ---

    fun resumeSessionIfActive() {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                runCatching {
                    container.identityManager.resumeExistingSessionIfAuthorized(container.sparIdClient)
                }
            }
        }
    }

    fun onboardAnonymousIdentity(termsAccepted: Boolean, customLabel: String) {
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isIdentityBusy = true)
            try {
                withContext(ioDispatcher) {
                    container.identityManager.onboardNewAnonymousIdentityExplicitly(
                        sparIdClient = container.sparIdClient,
                        termsAccepted = termsAccepted,
                        customLabel = customLabel,
                    )
                }
                postMessage("Anonyme SPAR-Identität eingerichtet und SPAR-ID bereitgestellt.")
                refreshPromotions()
            } catch (exc: Exception) {
                postMessage("Einrichtung fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            } finally {
                _opState.value = _opState.value.copy(isIdentityBusy = false)
            }
        }
    }

    fun discardStagedOnboarding() {
        container.identityManager.discardStagedOnboardingExplicitly()
        postMessage("Abgebrochene Einrichtung verworfen.")
    }

    fun loginStoredCredentials() {
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isIdentityBusy = true)
            try {
                withContext(ioDispatcher) {
                    container.identityManager.loginStoredCredentialsExplicitly(container.sparIdClient)
                }
                postMessage("Erfolgreich mit gespeicherten Zugangsdaten angemeldet.")
                refreshPromotions()
            } catch (exc: Exception) {
                postMessage("Anmeldung fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            } finally {
                _opState.value = _opState.value.copy(isIdentityBusy = false)
            }
        }
    }

    fun logoutActiveSession() {
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isIdentityBusy = true)
            try {
                withContext(ioDispatcher) {
                    container.identityManager.logoutActiveSessionExplicitly()
                }
                postMessage("Abgemeldet. Lokale Zugangsdaten und dein Spararchiv bleiben erhalten.")
            } catch (exc: Exception) {
                postMessage("Abmeldung fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            } finally {
                _opState.value = _opState.value.copy(isIdentityBusy = false)
            }
        }
    }

    fun resetLocalIdentityConfirmed() {
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isIdentityBusy = true)
            try {
                withContext(ioDispatcher) {
                    container.identityManager.resetLocalIdentityExplicitly(confirmed = true)
                    container.promotionsRepository.clearPromotionCacheOnly()
                }
                postMessage("Lokale Identität zurückgesetzt. Dein persönliches Spararchiv wurde vollständig erhalten.")
            } catch (exc: Exception) {
                postMessage("Zurücksetzen fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            } finally {
                _opState.value = _opState.value.copy(isIdentityBusy = false)
            }
        }
    }

    fun deleteRemoteAccountExplicitly(confirmationPhrase: String) {
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isIdentityBusy = true)
            try {
                withContext(ioDispatcher) {
                    container.identityManager.deleteRemoteAccountExplicitly(
                        httpClient = container.sparHttpClient,
                        confirmationPhrase = confirmationPhrase.trim(),
                    )
                    container.promotionsRepository.clearPromotionCacheOnly()
                }
                postMessage("Remote-Konto gelöscht. Dein lokales Spararchiv bleibt unverändert erhalten.")
            } catch (exc: Exception) {
                postMessage("Remote-Löschung fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            } finally {
                _opState.value = _opState.value.copy(isIdentityBusy = false)
            }
        }
    }

    fun setSparNetworkEnabled(enabled: Boolean) {
        container.identityManager.updateInteropSettings(sparNetworkEnabled = enabled)
        postMessage(
            if (enabled) "SPAR-Netzwerkintegration aktiviert."
            else "Nur-Archiv-Modus aktiv: keine Verbindungen zu SPAR-Servern."
        )
    }

    fun updateInteropKeys(
        cdcDomain: String,
        cdcApiKey: String,
        cdcJwtApiKey: String,
        totpAesKey: String,
        totpPepper: String,
    ) {
        container.identityManager.updateInteropSettings(
            cdcDomain = cdcDomain,
            cdcApiKey = cdcApiKey,
            cdcJwtApiKey = cdcJwtApiKey,
            totpAesKey = totpAesKey,
            totpPepper = totpPepper,
        )
        postMessage("Interop-Konfiguration verschlüsselt im AndroidKeyStore-Tresor gespeichert.")
    }

    // --- Promotions & Checkout Joker Properties ---

    fun refreshPromotions() {
        val cdcUid = container.identityManager.currentCdcUidOrNull()
        val fp = container.identityManager.activeIdentityFingerprintOrNull()
        if (cdcUid == null || fp == null) {
            postMessage("Bitte zuerst eine SPAR-Identität verbinden, um Vorteile abzurufen.")
            return
        }
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isRefreshingPromotions = true)
            try {
                val state = withContext(ioDispatcher) {
                    container.promotionsRepository.refreshAllForIdentity(cdcUid, fp)
                }
                postMessage(
                    "Aktualisiert: ${state.unredeemedActiveJokerCount} Joker, ${state.activeVouchers.size} Gutscheine."
                )
            } catch (exc: Exception) {
                postMessage("Abruf fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Netzwerkfehler")}")
            } finally {
                _opState.value = _opState.value.copy(isRefreshingPromotions = false)
            }
        }
    }

    fun openJokerDetail(joker: JokerBenefit) {
        _selectedJokerDetail.value = joker
        val cdcUid = container.identityManager.currentCdcUidOrNull() ?: return
        if (!currentInteropConfig().sparNetworkEnabled) return
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isLoadingDetail = true)
            try {
                val detailed = withContext(ioDispatcher) {
                    container.promotionsRepository.loadJokerDetail(cdcUid, joker.id)
                }
                _selectedJokerDetail.value = detailed
            } catch (exc: Exception) {
                postMessage("Details konnten nicht nachgeladen werden: ${Redactor.redactText(exc.message ?: "")}")
            } finally {
                _opState.value = _opState.value.copy(isLoadingDetail = false)
            }
        }
    }

    fun dismissJokerDetail() {
        _selectedJokerDetail.value = null
    }

    fun openVoucherDetail(voucher: VoucherBenefit) {
        _selectedVoucherDetail.value = voucher
        val cdcUid = container.identityManager.currentCdcUidOrNull() ?: return
        if (!currentInteropConfig().sparNetworkEnabled) return
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isLoadingDetail = true)
            try {
                val detailed = withContext(ioDispatcher) {
                    container.promotionsRepository.loadVoucherDetail(cdcUid, voucher.id)
                }
                _selectedVoucherDetail.value = detailed
            } catch (exc: Exception) {
                postMessage("Gutschein-Details nicht erreichbar: ${Redactor.redactText(exc.message ?: "")}")
            } finally {
                _opState.value = _opState.value.copy(isLoadingDetail = false)
            }
        }
    }

    fun dismissVoucherDetail() {
        _selectedVoucherDetail.value = null
    }

    fun updateCheckoutJokerSettings(autoRedemption: Boolean, selectedCount: Int) {
        val cdcUid = container.identityManager.currentCdcUidOrNull()
        if (cdcUid == null) {
            postMessage("Nur bei aktiver SPAR-Sitzung änderbar.")
            return
        }
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isUpdatingCheckoutProps = true)
            try {
                withContext(ioDispatcher) {
                    container.promotionsRepository.updateCheckoutJokerSelection(
                        cdcUid = cdcUid,
                        autoRedemption = autoRedemption,
                        selectedJokersCount = selectedCount,
                    )
                }
                postMessage(
                    if (autoRedemption) "Joker werden an der Kassa automatisch eingelöst."
                    else "Manuelle Joker-Auswahl gespeichert ($selectedCount ausgewählt)."
                )
            } catch (exc: Exception) {
                postMessage("Einstellung konnte nicht gespeichert werden: ${Redactor.redactText(exc.message ?: "")}")
            } finally {
                _opState.value = _opState.value.copy(isUpdatingCheckoutProps = false)
            }
        }
    }

    // --- Receipts ---

    fun syncReceiptsFromServer() {
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isSyncingReceipts = true)
            try {
                val outcome = withContext(ioDispatcher) {
                    container.receiptSyncCoordinator.syncVerifiedReceiptsReadOnly()
                }
                val note = when {
                    !outcome.fetchResult.succeeded ->
                        "Kassenbon-Abruf fehlgeschlagen (${outcome.fetchResult.errorSummary ?: "HTTP ${outcome.fetchResult.httpStatus}"}). Lokales Archiv unverändert."
                    outcome.fetchResult.items.isEmpty() ->
                        "GET receiptsanddeposits (HTTP ${outcome.fetchResult.httpStatus}): Server lieferte 0 digitale Bons. Bestehendes lokales Archiv bleibt unverändert."
                    else -> {
                        val r = outcome.ingestionReport
                        "${r.archivedUniqueCount} neu archiviert, ${r.autoImportedSavingsCount} mit Ersparnis importiert, ${r.flaggedDuplicateCount} Duplikat-Hinweise."
                    }
                }
                _opState.value = _opState.value.copy(lastReceiptSyncNote = note)
                postMessage(note)
            } catch (exc: Exception) {
                val msg = "Kassenbon-Sync: ${Redactor.redactText(exc.message ?: "Fehler")}"
                _opState.value = _opState.value.copy(lastReceiptSyncNote = msg)
                postMessage(msg)
            } finally {
                _opState.value = _opState.value.copy(isSyncingReceipts = false)
            }
        }
    }

    fun archiveManualReceipt(
        receiptRef: String,
        storeLabel: String,
        grossText: String,
        savingsText: String,
        notes: String,
    ) {
        val grossCents = grossText.takeIf { it.isNotBlank() }?.let { EuroAmount.parseOrNull(it)?.cents }
        val savingsCents = savingsText.takeIf { it.isNotBlank() }?.let { EuroAmount.parseOrNull(it)?.cents }
        if (grossText.isNotBlank() && grossCents == null) {
            postMessage("Ungültiger Gesamtbetrag (z. B. 24,90).")
            return
        }
        if (savingsText.isNotBlank() && (savingsCents == null || savingsCents < 0L)) {
            postMessage("Ungültiger Ersparnisbetrag (z. B. 3,45).")
            return
        }
        viewModelScope.launch {
            try {
                val report = withContext(ioDispatcher) {
                    container.ledgerRepository.archiveManualReceipt(
                        receiptReference = receiptRef,
                        transactionDateEpochMs = System.currentTimeMillis(),
                        storeLabel = storeLabel.ifBlank { "SPAR Filiale" },
                        grossTotalCents = grossCents,
                        savingsCents = savingsCents,
                        associatedIdentityId = container.identityManager.activeLocalIdentityIdOrNull(),
                        associatedIdentityFingerprint = container.identityManager.activeIdentityFingerprintOrNull(),
                        notes = notes,
                    )
                }
                val msg = when {
                    report.flaggedDuplicateCount > 0 -> "Bon archiviert und als mögliches Duplikat markiert (nicht doppelt gezählt)."
                    report.autoImportedSavingsCount > 0 -> "Bon archiviert und Ersparnis ins Spararchiv übernommen."
                    else -> "Bon im lokalen Archiv gespeichert."
                }
                postMessage(msg)
            } catch (exc: Exception) {
                postMessage("Bon konnte nicht gespeichert werden: ${exc.message}")
            }
        }
    }

    fun confirmFlaggedReceiptDistinct(localReceiptId: String, overrideAmountText: String? = null) {
        val overrideCents = overrideAmountText?.takeIf { it.isNotBlank() }?.let { EuroAmount.parseOrNull(it)?.cents }
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    container.ledgerRepository.confirmFlaggedReceiptAsDistinctPurchase(
                        localReceiptId = localReceiptId,
                        confirmedSavingsCentsOverride = overrideCents,
                    )
                }
                postMessage("Als eigenständiger Einkauf bestätigt.")
            } catch (exc: Exception) {
                postMessage("Bestätigung fehlgeschlagen: ${exc.message}")
            }
        }
    }

    fun importSavingsFromReceipt(
        localReceiptId: String,
        amountText: String,
        category: BenefitCategory,
        promotionTitle: String,
        notes: String,
    ) {
        val parsed = EuroAmount.parseOrNull(amountText)
        if (parsed == null || parsed.cents <= 0L) {
            postMessage("Bitte gültigen Ersparnisbetrag > 0,00 € eingeben.")
            return
        }
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    container.ledgerRepository.importSavingsFromArchivedReceipt(
                        localReceiptId = localReceiptId,
                        confirmedSavingsCents = parsed.cents,
                        benefitCategory = category,
                        associatedPromotionTitle = promotionTitle,
                        notes = notes,
                    )
                }
                postMessage("Ersparnis (${parsed.formatAustrian()}) aus Kassenbon übernommen.")
            } catch (exc: Exception) {
                postMessage("Import fehlgeschlagen: ${exc.message}")
            }
        }
    }

    // --- Lifetime Savings Ledger ---

    fun addManualSavingsEntry(
        amountText: String,
        category: BenefitCategory,
        storeLabel: String,
        promotionTitle: String,
        receiptReference: String,
        notes: String,
    ) {
        val parsed = EuroAmount.parseOrNull(amountText)
        if (parsed == null || parsed.cents <= 0L) {
            postMessage("Bitte einen gültigen Betrag > 0,00 € eingeben (z. B. 4,25).")
            return
        }
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    container.ledgerRepository.recordManualSavings(
                        amountCents = parsed.cents,
                        benefitCategory = category,
                        storeLabel = storeLabel,
                        receiptReference = receiptReference,
                        associatedPromotionTitle = promotionTitle,
                        associatedIdentityId = container.identityManager.activeLocalIdentityIdOrNull(),
                        associatedIdentityFingerprint = container.identityManager.activeIdentityFingerprintOrNull(),
                        notes = notes,
                    )
                }
                postMessage("${parsed.formatAustrian()} im Lebenszeit-Spararchiv gespeichert.")
            } catch (exc: Exception) {
                postMessage("Speichern fehlgeschlagen: ${exc.message}")
            }
        }
    }

    fun submitTraceableCorrection(targetEntryId: String, newAmountText: String, reason: String) {
        val parsed = EuroAmount.parseOrNull(newAmountText)
        if (parsed == null || parsed.cents < 0L) {
            postMessage("Bitte einen gültigen neuen Betrag >= 0,00 € eingeben.")
            return
        }
        if (reason.isBlank()) {
            postMessage("Bitte eine kurze Begründung für die Korrektur angeben.")
            return
        }
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    container.ledgerRepository.recordTraceableCorrection(
                        targetEntryId = targetEntryId,
                        newEffectiveAmountCents = parsed.cents,
                        reasonNotes = reason,
                    )
                }
                postMessage("Nachvollziehbare Korrektur auf ${parsed.formatAustrian()} verbucht.")
            } catch (exc: Exception) {
                postMessage("Korrektur fehlgeschlagen: ${exc.message}")
            }
        }
    }

    fun submitReversal(targetEntryId: String, reason: String) {
        if (reason.isBlank()) {
            postMessage("Bitte einen Stornogrund angeben.")
            return
        }
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    container.ledgerRepository.recordReversal(targetEntryId, reason)
                }
                postMessage("Eintrag nachvollziehbar storniert (Original bleibt im Verlauf sichtbar).")
            } catch (exc: Exception) {
                postMessage("Stornierung fehlgeschlagen: ${exc.message}")
            }
        }
    }

    fun generateBackupJson(onReady: ((String) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val exported = withContext(ioDispatcher) {
                    container.ledgerRepository.exportBackupJson()
                }
                _opState.value = _opState.value.copy(lastBackupExportJson = exported)
                onReady?.invoke(exported)
                postMessage("JSON-Backup erstellt (${exported.length} Zeichen).")
            } catch (exc: Exception) {
                postMessage("Backup-Export fehlgeschlagen: ${exc.message}")
            }
        }
    }

    fun importBackupJson(rawJson: String) {
        viewModelScope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    container.ledgerRepository.importBackupJson(rawJson)
                }
                _opState.value = _opState.value.copy(lastBackupImportResult = result)
                postMessage(
                    "Backup importiert: ${result.importedEntriesCount} Einträge neu, " +
                        "${result.skippedDuplicateEntriesCount} Duplikate übersprungen, " +
                        "${result.importedReceiptsCount} Bons neu."
                )
            } catch (exc: Exception) {
                postMessage("Backup-Import fehlgeschlagen: ${exc.message}")
            }
        }
    }

    fun wipePersonalArchiveExplicitly(confirmationPhrase: String) {
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    container.ledgerRepository.deleteAllPersonalArchiveDataExplicitly(confirmationPhrase.trim())
                }
                postMessage("Persönliches Spararchiv vollständig gelöscht.")
            } catch (exc: Exception) {
                postMessage("Archivlöschung abgelehnt: ${exc.message}")
            }
        }
    }

    // --- Developer / Research Mode ---

    fun clearDiagnostics() {
        container.diagnosticsRecorder.clear()
        postMessage("Diagnose-Protokoll geleert.")
    }

    private fun postMessage(msg: String) {
        _userMessages.tryEmit(msg)
    }

    class Factory(private val container: GroschenAppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(GroschenViewModel::class.java))
            return GroschenViewModel(container) as T
        }
    }
}
