# KeyNode (Android source project)

Russian-language Android password-manager project scaffold, minimum Android 8 (API 26), Kotlin + Jetpack Compose + Material 3.

## Included in this project
- Compose UI for initial registration/login, vault listing/search, add/edit/delete records, theme toggle, lock/logout.
- SQLite local vault database; stored fields encrypted using AES-GCM with an AES key generated in Android Keystore.
- PIN hash derivation via PBKDF2-HMAC-SHA256 (210,000 iterations), plus recovery hash.
- Screenshot protection (`FLAG_SECURE`), backup disabled.
- BiometricPrompt login entry point (prototype; not cryptographically bound to the vault key).
- AutofillService registration (placeholder: does not yet fill or save credentials).

## Important limitations / security status
This is a **development prototype**, not an audited password manager and not ready for real secrets. The registration UI currently needs review/refinement; recovery, biometric unlock, lockout enforcement and key lifecycle must be audited and tested before production. The biometric flow in this prototype is not integrated into a crypto-bound key authorization. The AutofillService is registered but is intentionally a placeholder. Excel import/export, favicon lookup, settings for inactivity timeout, password change, encrypted export, root warning, and full automated tests are not implemented. CSV/Excel should not be treated as encrypted backups.

## Build
1. Install Android Studio (current stable), Android SDK platform 35, JDK 17 and Android Gradle Plugin support.
2. Open the `KeyNode` folder in Android Studio.
3. Allow Gradle sync; then Build > Build APK(s).
4. APK is normally available under `app/build/outputs/apk/debug/`.

No APK was built in this environment: Android SDK/Gradle build environment is not installed here.

## Storage format
SQLite database `keynode.db`, table `entries`: `id`, `title`, `site`, `username`, `password`, `note`. Stored values are ciphertext (AES-GCM). Database schema version is 1.

## Architecture direction
UI layer (Compose) -> `Vault` repository-like SQLite helper. For remote migration, replace Vault behind a repository interface and add API sync/migration strategy, versioned schema and encrypted export/import.

## Logo
`logo-reference.jpg` is the supplied logo source. It is retained as a reference asset; production launcher/adaptive icons need a separate cropped transparent vector/raster asset.
