# Groschen

Groschen is an unofficial, privacy-focused Android companion for SPAR Austria and a local savings tracker. It is not affiliated with or endorsed by SPAR Österreichische Warenhandels-AG.

## What it does

- **Local savings ledger** (Room SQLite): tracks your total savings across shopping trips in exact euro cents, with monthly/yearly/promotion/source breakdowns, non-destructive corrections, and JSON export/import. Works offline and stays intact if you log out or reset your SPAR account.
- **SPAR-Code checkout screen**: renders the 15-second rotating Code 128 barcode (`"267" + auid + TOTP`) with server clock sync, automatic screen brightness/wake lock, and the Joker auto-redemption / manual 0–4 toggle.
- **Jokers, vouchers & Rabattmarkerl**: fetches active Jokers, vouchers, per-item details, and Rabattmarkerl status, keeps a local history of changes, and schedules local expiry reminders via WorkManager.
- **Receipts**: fetches the read-only `GET users/{cdcId}/receiptsanddeposits` endpoint, archives receipts locally with duplicate detection, and lets you log paper receipts manually.
- **Privacy**: no ad SDKs, no analytics, no Firebase/FCM, no `SP-Device-Id` header, `allowBackup="false"`, and credentials stored in an `AndroidKeyStore` AES-256-GCM encrypted file in `noBackupFilesDir`. Includes a redacted API log in Developer Mode.

## Project structure

- `:core:model` — domain models, integer-cent `EuroAmount`, `Europe/Vienna` time helpers, and redaction.
- `:core:barcode` — `ServerTimeClock`, `SparCodeGenerator` (AES-GCM + 15s HMAC-SHA1 TOTP), and `Code128Barcode` encoder/renderer.
- `:core:ledger` — Room database, analytics, duplicate detection, and JSON backup/restore. Has no dependency on `:spar-integration`.
- `:spar-integration` — SAP CDC OAuth1 auth, 24h JWT refresh, encrypted credential vault, SPAR ID Service, promotions, receipts, and WorkManager expiry checks.
- `:shared` — Kotlin Multiplatform library (Android target for now): Jetpack Compose + Material 3 UI, view model and app container.
- `:androidApp` — Android application shell: `MainActivity`, `GroschenApplication`, manifest and resources.

## Building

Requires Android Studio / Android SDK (`compileSdk 37.1`, `minSdk 28`) and the included Gradle Wrapper:

```bash
./gradlew clean testAndroidHostTest :androidApp:assembleDebug
```

The debug APK is written to `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

### Interop keys (for SPAR API & checkout barcode)

No proprietary keys are committed to this repository. Without keys, Groschen still works as a standalone offline savings & receipt tracker.

To enable SPAR login and SPAR-Code generation in local builds, either enter the keys in **Einstellungen → API- & Code-Schlüssel**, or add them to your gitignored `local.properties`:

```properties
spar.cdc.domain=eu2.gigya.com
spar.cdc.apiKey=...
spar.cdc.jwtApiKey=...
spar.totp.aesKey=...
spar.totp.pepper=...
```

### Build flags

```bash
# Override applicationId before any public build (default: org.example.groschen)
./gradlew :androidApp:assembleRelease -Pgroschen.applicationId=your.domain.groschen

# Build with SPAR network integration disabled by default
./gradlew :androidApp:assembleDebug -Pgroschen.sparIntegrationDefaultEnabled=false
```

### Installing via ADB

```bash
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

If multiple devices are connected (e.g. Waydroid + a USB phone), pass `-s <serial>` from `adb devices -l`.

## Current limitations

- **Checkout scanner testing**: Code 128 output has been verified against `zxing-cpp` and an optical scanline decoder, not yet on a physical phone at an actual SPAR checkout scanner.
- **Populated receipts & active Rabattmarkerl**: live testing so far observed an empty `receipt: []` list and no active Rabattmarkerl campaign (`404` / public `204`).
- **Licensing**: no `LICENSE` file has been chosen yet; decide on a license and replace the placeholder `applicationId` before public distribution.
