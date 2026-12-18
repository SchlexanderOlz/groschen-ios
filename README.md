# Groschen

Groschen is an unofficial, privacy-focused companion for SPAR Austria and a local savings tracker, for Android and iOS. It is not affiliated with or endorsed by SPAR Österreichische Warenhandels-AG.

## What it does

- **Local savings ledger** (Room SQLite): tracks your total savings across shopping trips in exact euro cents, with monthly/yearly/promotion/source breakdowns, non-destructive corrections, and JSON export/import. Works offline and stays intact if you log out or reset your SPAR account.
- **SPAR-Code checkout screen**: renders the 15-second rotating Code 128 barcode (`"267" + auid + TOTP`) with server clock sync, automatic screen brightness/wake lock, and the Joker auto-redemption / manual 0–4 toggle.
- **Jokers, vouchers & Rabattmarkerl**: fetches active Jokers, vouchers, per-item details, and Rabattmarkerl status, keeps a local history of changes, and schedules local expiry reminders (Android: a WorkManager check, iOS: one local notification per benefit, 36 hours before it expires).
- **Receipts**: fetches the read-only `GET users/{cdcId}/receiptsanddeposits` endpoint, archives receipts locally with duplicate detection, and lets you log paper receipts manually.
- **Privacy**: no ad SDKs, no analytics, no Firebase/FCM, no `SP-Device-Id` header, no cloud backup of the app's data, and credentials stored in an AES-256-GCM encrypted file. The key is kept in the `AndroidKeyStore` or in the iOS Keychain (this device only, not synced). Includes a redacted API log in Developer Mode.
- **Your backup is the JSON export**: neither platform backs up the savings ledger by itself, so export it from time to time.

## Project structure

Kotlin Multiplatform with Compose Multiplatform. Almost everything is common code; only what touches the system exists once per platform.

- `:core:model` — domain models, integer-cent `EuroAmount`, `Europe/Vienna` time helpers, and redaction.
- `:core:barcode` — `ServerTimeClock`, `SparCodeGenerator` (AES-GCM + 15s HMAC-SHA1 TOTP), and the `Code128Barcode` encoder with its whole-pixel `BarcodeGeometry`.
- `:core:ledger` — Room database, analytics, duplicate detection, and JSON backup/restore. Has no dependency on `:spar-integration`.
- `:spar-integration` — SAP CDC OAuth1 auth, 24h JWT refresh, encrypted credential vault, SPAR ID Service, promotions, receipts, and expiry reminders. HTTP through Ktor (OkHttp on Android, `NSURLSession` on iOS).
- `:shared` — the Material 3 UI, view model and app container. `PlatformServices` hands in what differs between the platforms. Builds the framework `GroschenShared` for iOS.
- `:androidApp` — Android application shell: `MainActivity`, `GroschenApplication`, manifest and resources.
- `iosApp/` — iOS application shell in SwiftUI. [XcodeGen](https://github.com/yonaskolb/XcodeGen) generates the Xcode project from `iosApp/project.yml`; the project itself is not tracked.

## Building for Android

Requires Android Studio / Android SDK (`compileSdk 37.1`, `minSdk 28`) and the included Gradle Wrapper:

```bash
./gradlew clean testAndroidHostTest :androidApp:assembleDebug
```

The debug APK is written to `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

### Installing via ADB

```bash
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

If multiple devices are connected (e.g. Waydroid + a USB phone), pass `-s <serial>` from `adb devices -l`.

### Build flags

```bash
# Override applicationId before any public build (default: org.example.groschen)
./gradlew :androidApp:assembleRelease -Pgroschen.applicationId=your.domain.groschen

# Build with SPAR network integration disabled by default
./gradlew :androidApp:assembleDebug -Pgroschen.sparIntegrationDefaultEnabled=false
```

## Building for iOS

Needs a Mac with Xcode 26, JDK 21 and XcodeGen (`brew install xcodegen`). The app runs on iPhones with iOS 16 or later.

```bash
cd iosApp
xcodegen generate
open Groschen.xcodeproj
```

Xcode builds the shared Kotlin framework through Gradle as part of the app build, so the first build takes a while. The bundle id is set in one place, `PRODUCT_BUNDLE_IDENTIFIER` in `iosApp/project.yml`. Ids that could be taken for a SPAR app are refused.

On Linux and Windows the shared code can be compiled for iOS, but not linked or run:

```bash
./gradlew :shared:compileKotlinIosSimulatorArm64
```

### TestFlight with Codemagic

`codemagic.yaml` holds one workflow, `ios-testflight`. It signs the app and uploads it for internal testers only. It never starts by itself. Needed once:

1. The bundle id from `iosApp/project.yml` registered as an App ID at developer.apple.com (Certificates, Identifiers & Profiles > Identifiers). The app needs no extra capabilities.
2. An app record in App Store Connect with that bundle id.
3. This repository added as an app in Codemagic, in the team that holds the App Store Connect API key named in `codemagic.yaml` under `integrations`.
4. A variable group `code-signing` with the secret `CERTIFICATE_PRIVATE_KEY` that this app can see: either a group under the team's global variables that allows this app, or a group added to this app. Codemagic never shows a saved secret again, so a group that lives only in another app cannot be copied. If you still have the key of an existing distribution certificate, use it. Otherwise create a new RSA 2048 key (`ssh-keygen -t rsa -b 2048 -m PEM -f groschen_distribution_key -q -N ""`) and paste it into the group: the first build then creates a new distribution certificate. Apple allows only three, so check the count under Certificates first, and never revoke one that another app uses.
5. Internal testers in TestFlight.

Then start the workflow by hand in Codemagic. The build contains no SPAR keys: enter them in the app (see below).

## Continuous integration

GitHub Actions (`.github/workflows/ci.yml`) runs the Android tests and builds the debug APK on every push. The iOS job runs only when the message of the pushed commit contains `[ios]`. It runs the shared tests on the simulator, builds the app, opens four screens with a screenshot of each, checks the Keychain, and builds the device archive without signing. The screenshots are attached to the run.

## Interop keys (for SPAR API & checkout barcode)

No proprietary keys are committed to this repository. Without keys, Groschen still works as a standalone offline savings & receipt tracker.

To enable SPAR login and SPAR-Code generation in local builds, either enter the keys in the app under **Einstellungen → API- & Code-Schlüssel**, or add them to your gitignored `local.properties`:

```properties
spar.cdc.domain=eu2.gigya.com
spar.cdc.apiKey=...
spar.cdc.jwtApiKey=...
spar.totp.aesKey=...
spar.totp.pepper=...
```

## Current limitations

- **Checkout scanner testing**: Code 128 output has been verified against `zxing-cpp` and an optical scanline decoder, not yet on a physical phone at an actual SPAR checkout scanner.
- **Populated receipts & active Rabattmarkerl**: live testing so far observed an empty `receipt: []` list and no active Rabattmarkerl campaign (`404` / public `204`).
- **iOS**: not yet used with a real SPAR login or on a physical iPhone.
- **Licensing**: no `LICENSE` file has been chosen yet; decide on a license and replace the placeholder `applicationId` before public distribution. Licences of included third-party material are in `THIRD_PARTY_NOTICES.md`.
