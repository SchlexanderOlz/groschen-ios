@file:OptIn(ExperimentalObjCRefinement::class)

package org.groschen.app.ui

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import org.groschen.app.ui.icons.GroschenIcons
import org.groschen.app.ui.screens.BenefitsScreen
import org.groschen.app.ui.screens.DashboardScreen
import org.groschen.app.ui.screens.DeveloperModeScreen
import org.groschen.app.ui.screens.IdentitySettingsScreen
import org.groschen.app.ui.screens.ReceiptsScreen
import org.groschen.app.ui.screens.SavingsLedgerScreen
import org.groschen.app.ui.screens.SparCodeScreen

internal enum class GroschenDestination(
    val route: String,
    val label: String,
    val icon: ImageVector?,
    val showInBottomBar: Boolean,
) {
    DASHBOARD("dashboard", "Start", GroschenIcons.Home, true),
    SPAR_CODE("spar_code", "Code", GroschenIcons.QrCode2, true),
    BENEFITS("benefits", "Vorteile", GroschenIcons.LocalOffer, true),
    SAVINGS("savings", "Sparbuch", GroschenIcons.AccountBalanceWallet, true),
    RECEIPTS("receipts", "Bons", GroschenIcons.ReceiptLong, true),
    IDENTITY_SETTINGS("identity_settings", "Identität", null, false),
    DEV_MODE("dev_mode", "Diagnose", null, false);

    companion object {
        /** [requested] when it is the route of a destination, otherwise the dashboard (also for `null`). */
        fun startRoute(requested: String?): String =
            entries.firstOrNull { it.route == requested }?.route ?: DASHBOARD.route
    }
}

@HiddenFromObjC
@Composable
fun GroschenApp(
    viewModel: GroschenViewModel,
    /** The route to open first; anything that is not a [GroschenDestination] route opens the dashboard. */
    startRoute: String? = null,
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val identityStatus by viewModel.identityStatus.collectAsStateWithLifecycle()
    val interopConfig by viewModel.interopConfig.collectAsStateWithLifecycle()
    val promotionsState by viewModel.promotionsState.collectAsStateWithLifecycle()
    val ledgerSummary by viewModel.ledgerSummary.collectAsStateWithLifecycle()
    val ledgerEntries by viewModel.ledgerEntries.collectAsStateWithLifecycle()
    val archivedReceipts by viewModel.archivedReceipts.collectAsStateWithLifecycle()
    val identityHistory by viewModel.identityHistory.collectAsStateWithLifecycle()
    val diagnosticsEntries by viewModel.diagnosticsEntries.collectAsStateWithLifecycle()
    val opState by viewModel.opState.collectAsStateWithLifecycle()
    val selectedJokerDetail by viewModel.selectedJokerDetail.collectAsStateWithLifecycle()
    val selectedVoucherDetail by viewModel.selectedVoucherDetail.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.userMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val bottomDestinations = remember { GroschenDestination.entries.filter { it.showInBottomBar } }
    val showBottomBar = bottomDestinations.any { it.route == currentRoute }

    fun navigateTopLevel(dest: GroschenDestination) {
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomDestinations.forEach { dest ->
                        NavigationBarItem(
                            selected = currentRoute == dest.route,
                            onClick = { navigateTopLevel(dest) },
                            icon = {
                                dest.icon?.let { Icon(it, contentDescription = dest.label) }
                            },
                            label = { Text(dest.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = GroschenDestination.startRoute(startRoute),
            // consumed, so that screens with their own top bar do not leave room for the status bar again
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
        ) {
            composable(GroschenDestination.DASHBOARD.route) {
                DashboardScreen(
                    identityStatus = identityStatus,
                    promotionsState = promotionsState,
                    ledgerSummary = ledgerSummary,
                    recentEntries = ledgerEntries,
                    isRefreshing = opState.isRefreshingPromotions,
                    onOpenSparCode = { navigateTopLevel(GroschenDestination.SPAR_CODE) },
                    onOpenBenefits = { navigateTopLevel(GroschenDestination.BENEFITS) },
                    onOpenSavings = { navigateTopLevel(GroschenDestination.SAVINGS) },
                    onOpenSettings = { navController.navigate(GroschenDestination.IDENTITY_SETTINGS.route) },
                    onOpenDevMode = { navController.navigate(GroschenDestination.DEV_MODE.route) },
                    onRefreshPromotions = { viewModel.refreshPromotions() },
                )
            }

            composable(GroschenDestination.SPAR_CODE.route) {
                SparCodeScreen(
                    identityStatus = identityStatus,
                    activeJokerCount = promotionsState.unredeemedActiveJokerCount,
                    checkoutProperties = promotionsState.checkoutProperties,
                    isUpdatingCheckoutProps = opState.isUpdatingCheckoutProps,
                    evaluateReadiness = { viewModel.evaluateSparCodeReadiness() },
                    onUpdateCheckoutJokerSettings = { auto, count ->
                        viewModel.updateCheckoutJokerSettings(auto, count)
                    },
                    onOpenIdentitySettings = {
                        navController.navigate(GroschenDestination.IDENTITY_SETTINGS.route)
                    },
                    onReauthenticate = { viewModel.loginStoredCredentials() },
                )
            }

            composable(GroschenDestination.BENEFITS.route) {
                BenefitsScreen(
                    identityStatus = identityStatus,
                    promotionsState = promotionsState,
                    nowEpochMs = viewModel.currentServerNowEpochMs(),
                    isRefreshing = opState.isRefreshingPromotions,
                    isLoadingDetail = opState.isLoadingDetail,
                    selectedJokerDetail = selectedJokerDetail,
                    selectedVoucherDetail = selectedVoucherDetail,
                    onRefresh = { viewModel.refreshPromotions() },
                    onOpenJokerDetail = { viewModel.openJokerDetail(it) },
                    onDismissJokerDetail = { viewModel.dismissJokerDetail() },
                    onOpenVoucherDetail = { viewModel.openVoucherDetail(it) },
                    onDismissVoucherDetail = { viewModel.dismissVoucherDetail() },
                )
            }

            composable(GroschenDestination.SAVINGS.route) {
                SavingsLedgerScreen(
                    summary = ledgerSummary,
                    entries = ledgerEntries,
                    lastExportedJson = opState.lastBackupExportJson,
                    lastImportResult = opState.lastBackupImportResult,
                    onAddManualEntry = { amt, cat, store, promo, bonRef, notes ->
                        viewModel.addManualSavingsEntry(amt, cat, store, promo, bonRef, notes)
                    },
                    onSubmitCorrection = { targetId, newAmt, reason ->
                        viewModel.submitTraceableCorrection(targetId, newAmt, reason)
                    },
                    onSubmitReversal = { targetId, reason ->
                        viewModel.submitReversal(targetId, reason)
                    },
                    onGenerateBackup = { onReady -> viewModel.generateBackupJson(onReady) },
                    onImportBackupJson = { raw -> viewModel.importBackupJson(raw) },
                    onBackupFileProblem = { message -> viewModel.reportBackupFileProblem(message) },
                )
            }

            composable(GroschenDestination.RECEIPTS.route) {
                ReceiptsScreen(
                    identityStatus = identityStatus,
                    receipts = archivedReceipts,
                    isSyncing = opState.isSyncingReceipts,
                    lastSyncNote = opState.lastReceiptSyncNote,
                    onSyncReceipts = { viewModel.syncReceiptsFromServer() },
                    onArchiveManualReceipt = { ref, store, gross, savings, notes ->
                        viewModel.archiveManualReceipt(ref, store, gross, savings, notes)
                    },
                    onConfirmDistinct = { id, overrideAmt ->
                        viewModel.confirmFlaggedReceiptDistinct(id, overrideAmt)
                    },
                    onImportSavings = { id, amt, cat, promo, notes ->
                        viewModel.importSavingsFromReceipt(id, amt, cat, promo, notes)
                    },
                )
            }

            composable(GroschenDestination.IDENTITY_SETTINGS.route) {
                IdentitySettingsScreen(
                    identityStatus = identityStatus,
                    interopConfig = interopConfig,
                    identityHistory = identityHistory,
                    isBusy = opState.isIdentityBusy,
                    onBack = { navController.popBackStack() },
                    onOpenDevMode = { navController.navigate(GroschenDestination.DEV_MODE.route) },
                    onOnboardAnonymous = { accepted, label ->
                        viewModel.onboardAnonymousIdentity(accepted, label)
                    },
                    onDiscardStagedOnboarding = { viewModel.discardStagedOnboarding() },
                    onLoginStored = { viewModel.loginStoredCredentials() },
                    onLogout = { viewModel.logoutActiveSession() },
                    onResetLocalIdentity = { viewModel.resetLocalIdentityConfirmed() },
                    onDeleteRemoteAccount = { phrase -> viewModel.deleteRemoteAccountExplicitly(phrase) },
                    onSetSparNetworkEnabled = { enabled -> viewModel.setSparNetworkEnabled(enabled) },
                    onSaveInteropKeys = { domain, apiKey, jwtKey, aesKey, pepper ->
                        viewModel.updateInteropKeys(domain, apiKey, jwtKey, aesKey, pepper)
                    },
                    onWipePersonalArchive = { phrase -> viewModel.wipePersonalArchiveExplicitly(phrase) },
                )
            }

            composable(GroschenDestination.DEV_MODE.route) {
                DeveloperModeScreen(
                    tokenStatusSummary = viewModel.currentTokenStatusSummary(),
                    entries = diagnosticsEntries,
                    onBack = { navController.popBackStack() },
                    onClearLogs = { viewModel.clearDiagnostics() },
                )
            }
        }
    }
}
