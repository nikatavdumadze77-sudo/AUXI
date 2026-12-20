# AUXI for Android

AUXI is a native Kotlin and Jetpack Compose app for local Android-to-Android file sharing. Send and Receive are the only primary destinations. The dark interface uses the supplied cover as the adaptive launcher artwork and keeps the supplied logo inside the app.

## Build

Requirements: JDK 17, Android SDK Platform 37, and Android Build Tools 36.0.0.

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. It uses Android's debug signing key and is intended for development and device evaluation.

## Implemented

- Foreground BLE scan/advertising plus Wi-Fi Direct DNS-SD discovery; peers appear only when the same AUXI ID is seen by both transports.
- Persistent random AUXI device ID and independently editable, persisted public display name.
- P-256 ECDH session keys, discovery fingerprint checks, HMAC key confirmation, directional AES-GCM records with sequence-based nonces, and a six-digit comparison code that both users must confirm before file bytes transfer.
- Multi-file Android document selection; Storage Access Framework destination selection; bounded streaming, chunk acknowledgements, cancellation, progress, duplicate-name handling, SHA-256 verification, and local history.
- Dark-first AUXI design system, edge-to-edge layout with hidden status bar, inset-aware two-part navigation, adaptive launcher artwork, and locally bundled fonts.

## Discovery recovery finding

The two-phone discovery failure could not be tied to device logs because no phones are attached. A code and platform review found that the Wi-Fi Direct DNS-SD path depends on Android Location Mode and that discovery errors could be overwritten by later BLE success callbacks, leaving a misleading ongoing-search state. AUXI now checks Location Mode before starting that path, exposes a direct Settings action, preserves the error, and reports Wi-Fi Direct connection timeouts. Android documents the Location Mode prerequisite for Wi-Fi Direct service discovery and Android 13+ Nearby Wi-Fi permission requirements in its [Wi-Fi Direct discovery guidance](https://developer.android.com/develop/connectivity/wifi/nsd-wifi-direct).

This is the highest-probability code-level cause found, not a confirmed diagnosis of the original phones. Wi-Fi Direct negotiation can vary by device/vendor. Either phone can now host the local socket according to the negotiated group-owner role; two-phone testing is still required.

## Automated checks and device validation

Unit tests cover manifests, empty files, size and count bounds, ordered chunks and acknowledgements, streamed SHA-256, transfer state transitions, BLE/Wi-Fi ID matching, ECDH/HMAC confirmation, matching pair codes, encrypted stream directions, and modified ciphertext rejection. Build and test results are reported with the APK deliverable.

For two-device validation, install the same APK on both phones; enable Bluetooth, Wi-Fi, and Location Mode; grant Nearby devices/Wi-Fi permissions; open Receive on one phone and Find on the other; select a file and connect; compare and confirm the six-digit code on both; accept and choose a destination folder; then verify the received file and History entry. Also try multiple files, an empty file, an existing filename, cancellation, and a retry after switching discovery off and on.

No Android phone or emulator is connected for this work session. Real-device discovery, pairing, transfer, adaptive-icon launcher rendering, and screenshot inspection have not been verified here. NFC pairing, a foreground transfer service, transfer resume, and persistent cryptographic device trust are not implemented. Treat this as a functional prototype, not a security-audited release.
