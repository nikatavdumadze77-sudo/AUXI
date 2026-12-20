# AUXI review

## Findings and changes

- `MainActivity.onSendMore` and `onBackToMenu` cleared the selected-file list. The share handler also replaced it. These paths now retain existing selections and merge new files by identity.
- The custom picker could remove an already committed item. Committed items now remain selected until removed with the main list's X control.
- The Android 12 splash icon was transparent. The native splash now uses a padded copy of the existing AUXI logo on black. Older Android versions use a starting-window drawable.
- The device selector previously positioned satellites statically. It now draws an orbital path, moves the controls along it, pauses when a panel is open and honors reduced-motion settings. Equal IDs are consolidated in the presentation list.

## Sources

- [Android splash screens](https://developer.android.com/develop/ui/views/launch/splash-screen) documents the platform splash attributes and version-specific resources.
- [Compose animation guidance](https://developer.android.com/develop/ui/compose/animation/quick-guide) discusses avoiding recomposition during animation.

## Verification

The debug build passed and 16 focused UI unit tests passed. The tests cover selection identity, orbital coordinates, media fitting and existing UI presentation rules.

The latest APK was installed and launched on a Samsung SM-A235F. The orbital screen and file picker were displayed. Automated taps did not establish reliable panel opening, so interactive panel behavior remains unverified. No files were selected during this check. No two-device tests were performed.

## Modified files

- `app/src/main/kotlin/com/auxi/app/MainActivity.kt`
- `app/src/main/kotlin/com/auxi/app/SelectionIdentity.kt`
- `app/src/main/kotlin/com/auxi/app/ui/OrbitalDevices.kt`
- `app/src/main/kotlin/com/auxi/app/ui/AuxiScreens.kt`
- `app/src/main/kotlin/com/auxi/app/ui/CustomFilePicker.kt`
- `app/src/main/res/drawable/aux_starting_window.xml`
- `app/src/main/res/drawable-nodpi/aux_splash_logo.png`
- `app/src/main/res/values/styles.xml`
- `app/src/main/res/values-v31/styles.xml`
- `app/src/test/kotlin/com/auxi/app/ui/SelectionIdentityTest.kt`
- `app/src/test/kotlin/com/auxi/app/ui/VisualMotionTest.kt`

## Scope and remaining work

NFC, Bluetooth, Wi-Fi, TCP, permissions, authentication, encryption, transport state machines and protocol tests were outside the work performed. No root cause for the failed NFC handoff or communication reliability is established. Discovery-level identity deduplication and refresh completion remain unverified. File URI access after process death and physical UI behavior also remain unverified.
