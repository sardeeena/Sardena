# Build modernization — December 2026

This document records the first isolated build-toolchain modernization tranche. It is not a release-readiness declaration.

## Baseline

- Repository: `sardeeena/Sardena`
- Baseline main commit: `877c30969cee15df254e92870bcc3ae1b44e461e`
- Work branch: `modernize/2026-stable-platform`
- Room remains on the 2.x namespace and existing schema/migrations are unchanged.
- Godot remains at 4.8.0 stable; the Godot editor and Android export-template archives are now SHA-256 checked in CI.

## Updated stable versions

| Component | Version |
|---|---:|
| Android Gradle Plugin | 9.5.3 |
| Gradle wrapper | 9.9.4 |
| Kotlin / Compose compiler plugin | 2.5.0 |
| KSP | 2.3.16 |
| Compose BOM | 2026.12.00 |
| AndroidX Core KTX | 1.20.0 |
| Lifecycle | 2.11.1 |
| Activity Compose | 1.13.1 |
| Navigation Compose | 2.10.2 |
| Room | 2.8.5 |
| WorkManager | 2.12.0 |
| DataStore Preferences | 1.3.0 |
| Coroutines | 1.11.0 |
| OkHttp | 5.5.1 |
| Robolectric | 4.18.1 |
| Fragment | 1.9.2 |
| Core SplashScreen | 1.2.0 |

Versions are fixed, not dynamic. The Android/Kotlin/Gradle combination must still pass the repository's full CI before it can be considered accepted. Kotlin 2.5.0 documents full Gradle compatibility through 9.8.1 and notes that newer Gradle versions may work with deprecation warnings; therefore Gradle 9.9.4 is deliberately a CI validation gate, not an assumed compatible result.

## CI supply-chain changes

- GitHub Actions references are pinned to immutable commit SHAs for checkout, setup-java, setup-android, Gradle setup, and artifact upload.
- Godot 4.8 Linux editor and export-template downloads are checked against SHA-256 digests published with the official GitHub release assets.
- Gradle distribution checksum verification is enabled in the wrapper properties.

## Explicitly not changed

- Application ID, version code/name, signing configuration, Owner credentials, or repository secrets.
- Room schema, database migration chain, backup format, or production data.
- Godot version or project assets.
- Supabase, Hostinger, or any production deployment configuration.

## Acceptance gates still required

1. Resolve plugin and dependency graphs on the CI runner.
2. Run all unit, migration, Robolectric, lint, Godot export, Android instrumentation, and APK build steps.
3. Review warnings and all dependency advisories.
4. Validate release minification and an AAB without changing signing material.
5. Complete the security and workflow remediation audit in a separate reviewed tranche.
