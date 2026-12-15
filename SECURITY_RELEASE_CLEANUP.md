# Security and release cleanup

## Changes in this PR

- **Android backup:** `android:allowBackup="false"` is retained in the application manifest. Android device/cloud backup is disabled for app data, including profile, identity and application records.
- **Encrypted local storage:** all values in the app's local preferences now use AndroidX EncryptedSharedPreferences with AES-256 key/value encryption and an Android Keystore-backed master key. This covers profile/NID/passport details, saved application data and any Teletalk credentials stored in app preferences. On first launch after update, existing values are copied from the old preference file into the encrypted file, then the old plaintext preference file is cleared.
- **Do Not Disturb:** the permission remains because the optional “silent override” notification setting uses it. The app only opens Android's DND access screen when the user explicitly enables that option; ordinary notification settings do not request it.
- **Unfinished AI feature:** AI Career Assistant is hidden from navigation and its entry point is guarded by a feature flag that defaults to `false`.
- **Google Sign-In:** Google sign-in buttons are hidden behind a feature flag defaulting to `false` until Firebase Google Authentication is configured and verified. Email/password sign-in remains available.
- **Release hardening:** release builds enable R8 code shrinking/obfuscation and resource shrinking. ABI splits produce optimized APKs for `armeabi-v7a`, `arm64-v8a` and `x86_64`, plus a universal APK.
- **Signing:** release signing reads the keystore path and credentials from environment variables. The release workflow expects the matching GitHub Actions secrets and never commits a keystore or passwords. See the release workflow before publishing.

## Validation notes

The app's existing UI layout is intentionally unchanged. A successful CI build verifies compilation and packaging, but a real-device upgrade test is still needed to confirm one-time preference migration and encrypted data access on the target Android versions. Keep the same release keystore for future updates so users can install upgrades over existing versions.
