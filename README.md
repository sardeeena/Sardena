# Sardena OPS

**Sardena OPS** is a private, local-first native Android AI company operating system built with Kotlin, Jetpack Compose, Material 3, Room SQLite, DataStore, OkHttp, WorkManager, Coroutines/Flow, and an isolated Godot 4.8 Android 3D headquarters visualization.

## Architecture Overview

- **Android Domain & Persistence (`app/src/main/java/com/example/data/`)**
  - Room database schema v5 with non-destructive migrations (`1→2→3→4→5`).
  - Encrypted `.sardena` backup/restore archives (AES-256-GCM with PBKDF2).
  - Deliverable generation (`DeliverableFileManager`): TXT, MD, CSV, JSON, HTML, PDF, and hardened OpenXML XLSX export + safe bounded XLSX import.
  - Owner authentication & secret storage (`SecurityPreferences`): PBKDF2-HMAC-SHA256 (120,000 iterations), constant-time verification, Android Keystore AES-256-GCM secret wrapping, persistent failed-attempt throttling with progressive lockout backoff, and configurable session timeout locking.
- **AI Workforce & Orchestration (`app/src/main/java/com/example/engine/`)**
  - `OrchestrationEngine`: Dynamic multi-department and multi-employee delegation (no fixed 4-department cap), dependency scheduling, resource-aware `DynamicConcurrencyController`, atomic approval binding, and independent peer QA verification.
  - `CeoExecutiveAgent`: Natural-language directive analysis, structured JSON plan validation, clarification prompts, and executive briefings built strictly from persisted Room records.
  - `ModelRouter` + `AiProvider`: OpenAI-compatible HTTP provider adapter with SSRF protections, DNS pinning, and unconditional cross-origin redirect rejection.
  - `LocalInferenceRuntime` + `LocalModelManager`: Honest Android `llama.cpp` JNI contract, GGUF magic/SHA-256 verification, single-model load guard, low-memory safety checks, and explicit backend taxonomy distinguishing `REAL_LOCAL_LLM`, `REMOTE_LLM`, and `DETERMINISTIC_OFFLINE`.
- **Virtual Headquarters (`godot_hq/` & `app/src/main/java/com/example/godot/`)**
  - Active Godot project: **`godot_hq/`** (Godot 4.8 Mobile renderer, isolated `:godot` Android process).
  - Obsolete legacy folder `godot-office/` has been removed.
  - `GodotBridgeSyncManager` enforces atomic monotonic sequencing, pre-sequenced generator advancement, stale/duplicate rejection, gap resync recovery, and a strict read-only inbound action allowlist.
  - Native Jetpack Compose `VirtualOfficeScreen` serves as an interactive fallback when the exported Godot AAR is absent.

## Building & Testing

```bash
# Requires JDK 21, Android SDK (compileSdk 37 / build-tools 37.0.0), and exported Godot AAR at app/libs/sardena_hq.aar
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug
./gradlew --no-daemon :app:assembleDebug
```

Note: `app/build.gradle.kts` requires `app/libs/sardena_hq.aar` (exported from `godot_hq/` via Godot 4.8 in CI or locally with Android export templates). See `.github/workflows/android-ci.yml` and `docs/M8_DEEP_REMEDIATION.md` for full setup details.

## Documentation

- `docs/M4_GODOT_INTEGRATION.md` — Initial bridge contract & architecture
- `docs/M5_COMMUNICATIONS.md` — Communications, membership, and peer QA gates
- `docs/M6_LIVING_3D_HEADQUARTERS.md` — Procedural office dressing & ambient idle movement
- `docs/M7_IMMERSIVE_HEADQUARTERS.md` — Godot 4.8 AAR export & articulated rigs
- `docs/M8_DEEP_REMEDIATION.md` — Security hardening, local AI architecture, workforce scaling, and honest status
