package org.groschen.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NoEncryption
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.groschen.app.ui.theme.CheckoutCardSurface
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusWarning
import org.groschen.core.barcode.BarcodeGeometry
import org.groschen.core.barcode.Code128Barcode
import org.groschen.core.barcode.SparCodeGenerator
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.CheckoutJokerProperties
import org.groschen.core.model.SparCodeReadiness
import org.groschen.spar.identity.IdentityStatusSnapshot

@Composable
fun SparCodeScreen(
    identityStatus: IdentityStatusSnapshot,
    activeJokerCount: Int,
    checkoutProperties: CheckoutJokerProperties,
    isUpdatingCheckoutProps: Boolean,
    evaluateReadiness: () -> SparCodeReadiness,
    onUpdateCheckoutJokerSettings: (autoRedemption: Boolean, selectedCount: Int) -> Unit,
    onOpenIdentitySettings: () -> Unit,
    onReauthenticate: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var screenshotWarningVisible by remember { mutableStateOf(false) }

    // Refresh countdown and 15-second TOTP locally without network calls.
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(identityStatus) {
        while (true) {
            tick += 1L
            delay(250L)
        }
    }

    val readiness = remember(tick, identityStatus) { evaluateReadiness() }
    val isCodeVisible = readiness is SparCodeReadiness.Ready

    // Boost brightness and keep screen awake while the barcode is visible at checkout.
    DisposableEffect(activity, isCodeVisible) {
        val window = activity?.window
        if (window != null && isCodeVisible) {
            val prevBrightness = window.attributes.screenBrightness
            val prevKeepOn = (window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
            val lp = window.attributes
            if (prevBrightness < 0.9f) {
                lp.screenBrightness = 0.9f
                window.attributes = lp
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose {
                val restoreLp = window.attributes
                restoreLp.screenBrightness = prevBrightness
                window.attributes = restoreLp
                if (!prevKeepOn) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        } else {
            onDispose {}
        }
    }

    // Android 14+ screenshot callback so users know a static screenshot expires after 15 seconds.
    DisposableEffect(activity, isCodeVisible) {
        if (activity != null && isCodeVisible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callback = Activity.ScreenCaptureCallback { screenshotWarningVisible = true }
            val registered = runCatching {
                activity.registerScreenCaptureCallback(activity.mainExecutor, callback)
                true
            }.getOrDefault(false)
            onDispose {
                if (registered) {
                    runCatching { activity.unregisterScreenCaptureCallback(callback) }
                }
            }
        } else {
            onDispose {}
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (screenshotWarningVisible) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                    colors = CardDefaults.cardColors(containerColor = StatusWarning.copy(alpha = 0.16f)),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StatusWarning)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Der SPAR-Code ändert sich alle 15 Sekunden. Screenshots funktionieren an der Kassa nicht.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        item {
            when (readiness) {
                is SparCodeReadiness.Ready -> CheckoutBarcodeCard(
                    readiness = readiness,
                    activeJokerCount = activeJokerCount,
                    checkoutProperties = checkoutProperties,
                    isUpdatingProps = isUpdatingCheckoutProps,
                    onUpdateCheckoutJokerSettings = onUpdateCheckoutJokerSettings,
                )
                else -> CheckoutUnavailableCard(
                    readiness = readiness,
                    onOpenIdentitySettings = onOpenIdentitySettings,
                    onReauthenticate = onReauthenticate,
                )
            }
        }
    }
}

@Composable
private fun CheckoutBarcodeCard(
    readiness: SparCodeReadiness.Ready,
    activeJokerCount: Int,
    checkoutProperties: CheckoutJokerProperties,
    isUpdatingProps: Boolean,
    onUpdateCheckoutJokerSettings: (autoRedemption: Boolean, selectedCount: Int) -> Unit,
) {
    val progress = (readiness.remainingMillis.toFloat() / SparCodeGenerator.TOTP_STEP_MILLIS.toFloat())
        .coerceIn(0f, 1f)
    val remainingSec = ((readiness.remainingMillis + 999L) / 1000L).coerceIn(1L, 15L)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = CheckoutCardSurface, contentColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Mein SPAR-Code",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    text = "${remainingSec}s",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.85f),
                )
            }

            Spacer(Modifier.height(14.dp))

            // High-contrast white barcode frame with 1.76:1 proportions and >=12X quiet zones.
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = Color.White,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Crossfade(
                        targetState = readiness.scannablePayload,
                        animationSpec = tween(durationMillis = 100),
                        label = "spar_code_crossfade",
                    ) { payload ->
                        val encoded = remember(payload) {
                            Code128Barcode.encode(payload, Code128Barcode.DEFAULT_QUIET_ZONE_MODULES)
                        }
                        // Bars are whole-pixel rectangles, pure black on pure white, with an integer module width
                        // (see BarcodeGeometry): no scaling or filtering that could blur or distort a module.
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1.76f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White)
                                .semantics {
                                    contentDescription = "SPAR-Code Barcode"
                                    role = Role.Image
                                },
                        ) {
                            val widthPx = size.width.toInt()
                            val heightPx = size.height.toInt()
                            if (widthPx > 0 && heightPx > 0) {
                                val layout = BarcodeGeometry.layout(encoded.modules, widthPx, heightPx)
                                for (bar in layout.bars) {
                                    drawRect(
                                        color = Color.Black,
                                        topLeft = Offset(bar.x.toFloat(), bar.y.toFloat()),
                                        size = Size(bar.width.toFloat(), bar.height.toFloat()),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Display plain customer number (AUID), never the TOTP digits.
                    Text(
                        text = readiness.displayAuid,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        letterSpacing = 2.5.sp,
                        color = Color.Black,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(50)),
                color = Color(0xFFE2B567),
                trackColor = Color.White.copy(alpha = 0.22f),
            )

            if (readiness.isOfflineCachedSession) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Offline — Code wird mit lokaler Gerätezeit berechnet",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFFFE0A3),
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Familiar Joker auto-redemption & manual 0..4 selection below the barcode.
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Color.White.copy(alpha = 0.12f),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Joker automatisch einlösen",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                            Text(
                                text = "$activeJokerCount verfügbar",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                        Switch(
                            checked = checkoutProperties.promoAutoRedemption,
                            enabled = !isUpdatingProps,
                            onCheckedChange = { auto ->
                                onUpdateCheckoutJokerSettings(
                                    auto,
                                    if (auto) 0 else checkoutProperties.numberOfSelectedJokers.coerceIn(0, 4),
                                )
                            },
                        )
                    }

                    if (!checkoutProperties.promoAutoRedemption) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Anzahl der Joker:",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.9f),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            (0..4).forEach { count ->
                                FilterChip(
                                    selected = checkoutProperties.numberOfSelectedJokers == count,
                                    enabled = !isUpdatingProps,
                                    onClick = { onUpdateCheckoutJokerSettings(false, count) },
                                    label = { Text("$count") },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class UnavailableStateUi(
    val icon: ImageVector,
    val title: String,
    val message: String,
    val showReauth: Boolean,
    val isError: Boolean = false,
)

@Composable
private fun CheckoutUnavailableCard(
    readiness: SparCodeReadiness,
    onOpenIdentitySettings: () -> Unit,
    onReauthenticate: () -> Unit,
) {
    val ui = when (readiness) {
        SparCodeReadiness.IntegrationDisabled -> UnavailableStateUi(
            icon = Icons.Default.NoEncryption,
            title = "Offline-Modus aktiv",
            message = "Aktiviere die SPAR-Verbindung in den Einstellungen, um den SPAR-Code anzuzeigen.",
            showReauth = false,
        )
        is SparCodeReadiness.SessionInvalid -> UnavailableStateUi(
            icon = Icons.Default.ErrorOutline,
            title = "Sitzung abgelaufen",
            message = "Bitte melde dich erneut an, damit ein aktueller SPAR-Code erstellt werden kann.",
            showReauth = true,
            isError = true,
        )
        is SparCodeReadiness.NotAuthenticated -> UnavailableStateUi(
            icon = Icons.Default.Lock,
            title = when (readiness.lifecycleState) {
                AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED -> "Abgemeldet"
                AuthLifecycleState.ONBOARDING_RECOVERY_PENDING -> "Einrichtung unvollständig"
                else -> "Kein SPAR-Konto verbunden"
            },
            message = "Verbinde dein SPAR-Konto in den Einstellungen, um deinen Kassa-Code zu verwenden.",
            showReauth = readiness.lifecycleState == AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED,
        )
        SparCodeReadiness.MissingSparId -> UnavailableStateUi(
            icon = Icons.Default.WarningAmber,
            title = "SPAR-ID fehlt",
            message = "Dein Konto ist angemeldet, aber die SPAR-ID konnte noch nicht geladen werden.",
            showReauth = true,
        )
        is SparCodeReadiness.MissingTotpInteropConfig -> UnavailableStateUi(
            icon = Icons.Default.Key,
            title = "Code-Schlüssel fehlen",
            message = "Kundennummer ${readiness.displayAuid} ist vorhanden. Hinterlege den TOTP AES-Key und Pepper in den Einstellungen.",
            showReauth = false,
        )
        is SparCodeReadiness.CryptoVerificationFailed -> UnavailableStateUi(
            icon = Icons.Default.ErrorOutline,
            title = "Entschlüsselung fehlgeschlagen",
            message = "Prüfe den TOTP AES-Key in den Einstellungen.",
            showReauth = false,
            isError = true,
        )
        is SparCodeReadiness.Ready -> return
    }

    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp),
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = ui.icon,
                contentDescription = null,
                tint = if (ui.isError) StatusDanger else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(text = ui.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                text = ui.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (ui.showReauth) {
                    Button(onClick = onReauthenticate) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Anmelden")
                    }
                }
                Button(onClick = onOpenIdentitySettings) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Einstellungen")
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
