@file:OptIn(ExperimentalObjCRefinement::class)

package org.groschen.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import kotlin.coroutines.cancellation.CancellationException
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import kotlin.reflect.KClass
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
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

@HiddenFromObjC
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

@HiddenFromObjC
class GroschenViewModel(
    private val container: GroschenAppContainer,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    autoResumeOnStart: Boolean = true,
) : ViewModel() {

    val identityStatus: StateFlow<IdentityStatusSnapshot> = container.identityManager.status
    val promotionsState: StateFlow<PromotionArchiveState> = container.promotionsRepository.state
    val diagnosticsEntries: StateFlow<List<ResearchApiLogEntry>> = container.diagnosticsRecorder.entries

    /** The interop config as state: it changes with every saved key, also when [identityStatus] stays equal. */
    val interopConfig: StateFlow<SparInteropConfig> = container.identityManager.interopConfig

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

    private var foregroundResume: Job? = null

    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    init {
        if (autoResumeOnStart) {
            resumeSessionIfActive()
        }
    }

    /**
     * Called by the platform when the app comes to the foreground again. When the vault could not be read at start
     * (the phone was locked), the session resume runs again; when everything is fine it does nothing.
     */
    fun onAppForeground() {
        if (!container.identityManager.isVaultUnavailable()) return
        if (foregroundResume?.isActive == true) return
        foregroundResume = launchSessionResume()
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
        launchSessionResume()
    }

    private fun launchSessionResume(): Job =
        viewModelScope.launch {
            withContext(ioDispatcher) {
                try {
                    container.identityManager.resumeExistingSessionIfAuthorized(container.sparIdClient)
                } catch (exc: Exception) {
                    // The manager already maps failures to a status snapshot; only cancellation must propagate.
                    if (exc is CancellationException) throw exc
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
                postMessage("Konto eingerichtet.")
                refreshPromotions()
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
                postMessage("Einrichtung fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            } finally {
                _opState.value = _opState.value.copy(isIdentityBusy = false)
            }
        }
    }

    fun discardStagedOnboarding() {
        launchReporting("Verwerfen fehlgeschlagen") {
            withContext(ioDispatcher) {
                container.identityManager.discardStagedOnboardingExplicitly()
            }
            postMessage("Abgebrochene Einrichtung verworfen.")
        }
    }

    fun loginStoredCredentials() {
        viewModelScope.launch {
            _opState.value = _opState.value.copy(isIdentityBusy = true)
            try {
                withContext(ioDispatcher) {
                    container.identityManager.loginStoredCredentialsExplicitly(container.sparIdClient)
                }
                postMessage("Angemeldet.")
                refreshPromotions()
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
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
                postMessage("Abgemeldet. Dein Sparbuch bleibt erhalten.")
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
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
                postMessage("Lokales Konto zurückgesetzt. Dein Sparbuch bleibt erhalten.")
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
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
                postMessage("SPAR-Konto gelöscht. Dein lokales Sparbuch bleibt erhalten.")
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
                postMessage("Remote-Löschung fehlgeschlagen: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            } finally {
                _opState.value = _opState.value.copy(isIdentityBusy = false)
            }
        }
    }

    fun setSparNetworkEnabled(enabled: Boolean) {
        launchReporting("Umschalten fehlgeschlagen") {
            withContext(ioDispatcher) {
                container.identityManager.updateInteropSettings(sparNetworkEnabled = enabled)
            }
            postMessage(
                if (enabled) "SPAR-Verbindung aktiviert."
                else "Offline-Modus aktiv."
            )
        }
    }

    fun updateInteropKeys(
        cdcDomain: String,
        cdcApiKey: String,
        cdcJwtApiKey: String,
        totpAesKey: String,
        totpPepper: String,
    ) {
        launchReporting("Speichern fehlgeschlagen") {
            withContext(ioDispatcher) {
                container.identityManager.updateInteropSettings(
                    cdcDomain = cdcDomain,
                    cdcApiKey = cdcApiKey,
                    cdcJwtApiKey = cdcJwtApiKey,
                    totpAesKey = totpAesKey,
                    totpPepper = totpPepper,
                )
            }
            postMessage("Schlüssel gespeichert.")
        }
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                        "Abruf fehlgeschlagen (${outcome.fetchResult.errorSummary ?: "HTTP ${outcome.fetchResult.httpStatus}"})."
                    outcome.fetchResult.items.isEmpty() ->
                        "Keine digitalen Kassenbons vorhanden."
                    else -> {
                        val r = outcome.ingestionReport
                        "${r.archivedUniqueCount} neue Bons, ${r.autoImportedSavingsCount} übernommen."
                    }
                }
                _opState.value = _opState.value.copy(lastReceiptSyncNote = note)
                postMessage(note)
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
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
                        transactionDateEpochMs = Clock.System.now().toEpochMilliseconds(),
                        storeLabel = storeLabel.ifBlank { "SPAR Filiale" },
                        grossTotalCents = grossCents,
                        savingsCents = savingsCents,
                        associatedIdentityId = container.identityManager.activeLocalIdentityIdOrNull(),
                        associatedIdentityFingerprint = container.identityManager.activeIdentityFingerprintOrNull(),
                        notes = notes,
                    )
                }
                val msg = when {
                    report.flaggedDuplicateCount > 0 -> "Bon gespeichert (als mögliches Duplikat markiert)."
                    report.autoImportedSavingsCount > 0 -> "Bon gespeichert und Ersparnis übernommen."
                    else -> "Bon gespeichert."
                }
                postMessage(msg)
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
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
                if (exc is CancellationException) throw exc
                postMessage("Backup-Import fehlgeschlagen: ${exc.message}")
            }
        }
    }

    /**
     * A backup file could not be written or read (the file dialogs live in the UI). The user must see it: a backup
     * that was never written is data loss. [message] is the German text from `BackupFileMessages`.
     */
    fun reportBackupFileProblem(message: String) {
        postMessage(message)
    }

    fun wipePersonalArchiveExplicitly(confirmationPhrase: String) {
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    container.ledgerRepository.deleteAllPersonalArchiveDataExplicitly(confirmationPhrase.trim())
                }
                postMessage("Persönliches Spararchiv vollständig gelöscht.")
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
                postMessage("Archivlöschung abgelehnt: ${exc.message}")
            }
        }
    }

    // --- Developer / Research Mode ---

    fun clearDiagnostics() {
        container.diagnosticsRecorder.clear()
        postMessage("Diagnose-Protokoll geleert.")
    }

    /** Runs [block] in the view model scope; a failure becomes a message instead of an uncaught exception. */
    private fun launchReporting(failurePrefix: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (exc: Exception) {
                if (exc is CancellationException) throw exc
                postMessage("$failurePrefix: ${Redactor.redactText(exc.message ?: "Unbekannter Fehler")}")
            }
        }
    }

    private fun postMessage(msg: String) {
        _userMessages.tryEmit(msg)
    }

    class Factory(private val container: GroschenAppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T {
            require(modelClass == GroschenViewModel::class) { "Unknown view model class: $modelClass" }
            return GroschenViewModel(container) as T
        }
    }
}
