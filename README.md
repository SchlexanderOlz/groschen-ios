# Groschen

**Groschen** is an independent, privacy-focused Android companion and personal lifetime savings archive for SPAR Austria shoppers.

> **Disclaimer:** Groschen is an unofficial, independent open-source project. It is **not** developed, endorsed, affiliated with, or operated by SPAR Österreichische Warenhandels-AG. No proprietary SPAR logos, assets, or extracted secrets are included in this repository.

---

## Core Capabilities

1. **Lifetime Savings Archive (`:core:ledger`)** — Local-first Room SQLite archive storing exact integer euro cents (`EUR`), completely independent of any SPAR account.
   - Survives logout, local identity resets, offline operation, and app updates.
   - Supports manual savings, receipt-derived savings, API-confirmed savings, and immutable **traceable corrections & reversals** (never silently overwrites history).
   - Analytics anchored to `Europe/Vienna`: lifetime total, monthly & yearly rollups, per-trip summaries, per-promotion breakdown, and per-source provenance.
   - Duplicate receipt protection (idempotent on server reference; flags close timestamp matches without auto-discarding, allowing explicit distinct-purchase confirmation).
   - Portable, versioned JSON backup export & atomic transactional restore with duplicate protection.
2. **Checkout SPAR-Code (`:core:barcode`)** — Familiar high-contrast `1.76:1` ISO/IEC 15417 Code 128 checkout layout supporting both alphanumeric and numeric customer identifiers (`auid`).
   - 15-second RFC 6238 HMAC-SHA1 TOTP synchronized via HTTP `Date` server clock (`ServerTimeClock`), automatic wake lock and screen brightness boost, Android 14+ screenshot reminder, and user-controlled checkout Joker auto-redemption / manual 0–4 selection.
   - Strictly refuses to display stale, expired, or unverified barcodes.
3. **Promotion & Voucher Intelligence (`:spar-integration`)** — Active & historical SPAR-Jokers, vouchers/coupons, per-item detail lookups, Rabattmarkerl campaign status classification (distinguishing inactive campaign `404`/`204` from auth errors), local WorkManager expiry notifications, and a `SERVER_CONFIRMED` vs `LOCALLY_INFERRED` change timeline.
4. **Independent Identity Lifecycle** — Crash-safe anonymous onboarding (staged UUIDs before registration), `AndroidKeyStore` AES-256-GCM encrypted credential vault (`noBackupFilesDir`), automatic 24h JWT refresh, and explicit separation between **Local Logout**, **Local Credential Reset**, and **Remote Account Deletion**.
5. **Privacy & Developer/Research Mode** — Zero advertising or analytics SDKs, no `SP-Device-Id` (`ANDROID_ID`) transmission, HTTPS-only with `usesCleartextTraffic="false"`, `allowBackup="false"`, Ledger-Only offline toggle, and a fully redacted API diagnostics inspector (method, redacted URL, HTTP status, rate-limit quota, DTO validation, response diffs).

---

## Architecture

Five isolated Gradle modules:

- `:core:model` — Pure Kotlin JVM domain models (`EuroAmount`, `ViennaTime`, `Redactor`, Identity, Promotion, Ledger, Diagnostics).
- `:core:barcode` — `ServerTimeClock`, `SparCodeGenerator`, `Code128Barcode` encoder/renderer/optical verifier.
- `:core:ledger` — Room SQLite database, `LedgerAnalyticsEngine`, `PersonalSavingsLedgerRepository` (zero dependency on `:spar-integration`).
- `:spar-integration` — SAP CDC OAuth1 client, `SparTokenManager`, `SecureCredentialVault`, `IdentityLifecycleManager`, `SparIdServiceClient`, `SparPromotionsService`, `PromotionIntelligenceRepository`, `PromotionExpiryWorker`, `ResearchDiagnosticRecorder`.
- `:app` — Jetpack Compose + Material 3 Android application, navigation shell, ViewModel, DI container, and all user screens.

---

## Building & Testing

### Prerequisites
- Android Studio with Android SDK (`compileSdk 36`, `minSdk 28`)
- JDK 25 (or Android Studio bundled JBR) via the included Gradle Wrapper (`./gradlew`)

### Build & Run All Tests
```bash
./gradlew clean :core:model:test testDebugUnitTest assembleDebug
```

Debug APK output:
```text
app/build/outputs/apk/debug/app-debug.apk
```

### Optional Local Interop Configuration
No extracted SPAR/SAP CDC keys are committed to Git. For private local development, you may either:
- Enter them at runtime in **Identität & Datenschutz → Interop-Schlüssel** (stored encrypted in `AndroidKeyStore`), or
- Add optional untracked keys to `local.properties` (which is gitignored):
  ```properties
  spar.cdc.domain=eu2.gigya.com
  spar.cdc.apiKey=...
  spar.cdc.jwtApiKey=...
  spar.totp.aesKey=...
  spar.totp.pepper=...
  ```

### Customizing Application ID / Ledger-Only Build
Before any public or F-Droid release, override the RFC 2606 placeholder Application ID:
```bash
./gradlew assembleRelease -Pgroschen.applicationId=your.domain.groschen
```
To default SPAR network integration to OFF (Ledger-Only Mode):
```bash
./gradlew assembleDebug -Pgroschen.sparIntegrationDefaultEnabled=false
```

### Installing on Waydroid or a Physical Android Device
Start Waydroid (or connect a USB-debugging Android device), confirm it appears in `adb devices -l`, then install and launch:
```bash
waydroid session start &   # if using Waydroid
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.example.groschen/org.groschen.app.MainActivity
```

---

## Known Limitations & Unverified Hardware Items

- **Physical POS Scanner Verification Pending:** Code 128 barcodes (numeric & alphanumeric AUIDs) have been verified via an independent ISO/IEC 15417 optical scanline decoder and `zxing-cpp`, **not yet** on a physical Android phone screen at an actual SPAR checkout scanner.
- **Populated Receipts & Active Rabattmarkerl Campaigns:** Live observations saw an empty `receipt: []` array on `GET users/{cdcId}/receiptsanddeposits` and no active Rabattmarkerl campaign (`HTTP 404` / public `204`).
- **License Selection:** An explicit open-source `LICENSE` file should be added before public redistribution.
