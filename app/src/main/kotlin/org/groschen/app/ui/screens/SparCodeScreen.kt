package org.groschen.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.groschen.app.ui.theme.CheckoutCardSurface
import org.groschen.app.ui.theme.StatusDanger
import org.groschen.app.ui.theme.StatusWarning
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

    // 250ms UI tick for smooth 15-second TOTP countdown & automatic rotation (zero network calls)
    var tickCounter by remember { mutableLongStateOf(0L) }
    LaunchedEffect(identityStatus) {
        while (true) {
            tickCounter += 1L
            delay(250L)
        }
    }

    val readiness = remember(tickCounter, identityStatus) { evaluateReadiness() }
    val isCodeVisible = readiness is SparCodeReadiness.Ready

    // Keep screen awake and boost brightness to ~90% while a valid SPAR-Code is displayed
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

    // Android 14+ non-intrusive screenshot reminder matching verified checkout guidance
    DisposableEffect(activity, isCodeVisible) {
        if (activity != null && isCodeVisible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callback = Activity.ScreenCaptureCallback {
                screenshotWarningVisible = true
            }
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
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = StatusWarning.copy(alpha = 0.16f)),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StatusWarning)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Hinweis zu Screenshots: Der SPAR-Code aktualisiert sich alle 15 Sekunden. Ein Screenshot funktioniert an der Kassa nicht dauerhaft.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        // Main familiar SPAR-Code checkout card
        item {
            when (readiness) {
                is SparCodeReadiness.Ready -> {
                    CheckoutReadyCard(
                        readiness = readiness,
                        activeJokerCount = activeJokerCount,
                        checkoutProperties = checkoutProperties,
                        isUpdatingProps = isUpdatingCheckoutProps,
                        onUpdateCheckoutJokerSettings = onUpdateCheckoutJokerSettings,
                    )
                }
                else -> {
                    CheckoutUnavailableCard(
                        readiness = readiness,
                        onOpenIdentitySettings = onOpenIdentitySettings,
                        onReauthenticate = onReauthenticate,
                    )
                }
            }
        }

        // Subtle checkout & verification transparency note
        item {
            Text(
                text = "Unabhängiger Groschen Kassa-Code (ISO/IEC 15417 Code 128). Physischer Kassa-Scanner-Test wird vor erstem produktiven Einsatz empfohlen.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

@Composable
private fun CheckoutReadyCard(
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
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = if (readiness.isServerTimeSynced) "Serverzeit • ${remainingSec}s" else "Gerätezeit • ${remainingSec}s",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // High-contrast pure white inner barcode box with >=12X quiet zones and 1.76:1 proportions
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
                        val barcodeBitmap = remember(payload) {
                            Code128Barcode.renderHighContrastBitmap(
                                payload = payload,
                                moduleWidthPx = 6,
                                targetAspectRatio = 1.76f,
                                quietZoneModules = Code128Barcode.DEFAULT_QUIET_ZONE_MODULES,
                            ).asImageBitmap()
                        }
                        Image(
                            bitmap = barcodeBitmap,
                            contentDescription = "SPAR-Code Barcode für Kassa-Scanner",
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.None,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1.76f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White),
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    // Plain customer ID (AUID) below barcode — NEVER the TOTP digits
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
                    .height(5.dp)
                    .clip(RoundedCornerShape(50)),
                color = Color(0xFFE2B567),
                trackColor = Color.White.copy(alpha = 0.22f),
            )

            if (readiness.isOfflineCachedSession) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Offline-Modus: Code wird lokal mit gespeicherter SPAR-ID berechnet.",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFFFE0A3),
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Familiar Joker auto-redemption & manual count selector directly below the barcode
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
                                text = "Verfügbare Joker: $activeJokerCount (max. 4 pro Einkauf)",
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
                            text = "Anzahl der Joker manuell wählen:",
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

@Composable
private fun CheckoutUnavailableCard(
    readiness: SparCodeReadiness,
    onOpenIdentitySettings: () -> Unit,
    onReauthenticate: () -> Unit,
) {
    val (icon, title, detail, showReauthButton) = when (readiness) {
        SparCodeReadiness.IntegrationDisabled -> Quad(
            Icons.Default.NoEncryption,
            "SPAR-Integration deaktiviert",
            "Groschen läuft im lokalen Nur-Archiv-Modus. Aktiviere die SPAR-Netzwerkintegration in den Einstellungen, um den Kassa-Code zu verwenden.",
            false,
        )
        is SparCodeReadiness.SessionInvalid -> Quad(
            Icons.Default.ErrorOutline,
            "Sitzung abgelaufen oder ungültig",
            "${readiness.reason} Groschen zeigt niemals abgelaufene oder unbestätigte Barcodes als gültig an.",
            true,
        )
        is SparCodeReadiness.NotAuthenticated -> Quad(
            Icons.Default.Lock,
            when (readiness.lifecycleState) {
                AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED -> "Abgemeldet"
                AuthLifecycleState.ONBOARDING_RECOVERY_PENDING -> "Einrichtung unvollständig"
                else -> "Kein SPAR-Konto verbunden"
            },
            "Verbinde oder reaktiviere deine SPAR-Identität in den Einstellungen, damit ein gültiger 15-Sekunden-SPAR-Code erzeugt werden kann.",
            readiness.lifecycleState == AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED,
        )
        SparCodeReadiness.MissingSparId -> Quad(
            Icons.Default.WarningAmber,
            "SPAR-ID noch nicht bereitgestellt",
            "Deine Sitzung ist aktiv, aber `auid` und `userSecret` wurden noch nicht vom SPAR ID Service geladen.",
            true,
        )
        is SparCodeReadiness.MissingTotpInteropConfig -> Quad(
            Icons.Default.Key,
            "TOTP-Schlüssel nicht konfiguriert",
            "Deine Kundennummer (${readiness.displayAuid}) ist vorhanden, aber der 32-Byte AES-GCM-Schlüssel und 16-Zeichen TOTP-Pepper sind nicht hinterlegt. Groschen zeigt keinen unbestätigten Barcode an.",
            false,
        )
        is SparCodeReadiness.CryptoVerificationFailed -> Quad(
            Icons.Default.ErrorOutline,
            "Kryptografische Prüfung fehlgeschlagen",
            "Das gespeicherte userSecret konnte nicht entschlüsselt werden (${readiness.reason}). Prüfe deine TOTP-Konfiguration in den Einstellungen.",
            false,
        )
        is SparCodeReadiness.Ready -> Quad(Icons.Default.Lock, "", "", false)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (readiness is SparCodeReadiness.SessionInvalid || readiness is SparCodeReadiness.CryptoVerificationFailed) {
                    StatusDanger
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (showReauthButton) {
                    Button(onClick = onReauthenticate) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Erneut anmelden")
                    }
                }
                Button(onClick = onOpenIdentitySettings) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Identität & Schlüssel")
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
