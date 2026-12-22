# Sardena OPS

**Sardena OPS** is a private, local-first native Android AI company operating system built with Kotlin, Jetpack Compose, Material 3, Room SQLite, DataStore, OkHttp, WorkManager, Coroutines/Flow, and an isolated Godot 4.8 Android 3D headquarters visualization.

## Architecture Overview

- **Android Domain & Persistence (`app/src/main/java/com/example/data/`)**
  - Room database schema v6 with forward-only non-destructive migrations (`1→2→3→4→5→6`).
  - Encrypted `.sardena` backup/restore archives (schema v7, AES-256-GCM with PBKDF2; restores legacy v1–v6 archives).
  - Deliverable generation (`DeliverableFileManager`): TXT, MD, CSV, JSON, HTML, PDF, and hardened OpenXML XLSX export + safe bounded XLSX import.
  - Owner authentication & secret storage (`SecurityPreferences`): PBKDF2-HMAC-SHA256 (120,000 iterations), constant-time verification, Android Keystore AES-256-GCM secret wrapping, persistent failed-attempt throttling with progressive lockout backoff, and configurable session timeout locking.
- **AI Workforce, Collaboration & Orchestration (`app/src/main/java/com/example/engine/`)**
  - `OrchestrationEngine`: Dynamic multi-department and multi-employee delegation (no fixed 4-department cap), dependency scheduling, resource-aware `DynamicConcurrencyController`, atomic approval binding, and independent peer QA verification.
  - `AgentCommunicationEngine` (M9): Persistent agent-to-agent DMs, department/project/task/executive/team channels, priority routing, membership access enforcement, prompt-injection audit filtering, and temporary cross-department teams.
  - `MultiAgentDiscussionEngine` (M9): Bounded multi-round discussions with configurable round/token/queue limits, stance tracking, consensus detection, preserved minority opinions, escalation, and Emergency Stop checks per turn.
  - `WorkforceManager` & `ManagementIntelligenceEngine` (M9): Explicit manager lookup, cycle-safe org & dependency checks, workload-balanced staffing, graceful retirement reassignment, independent review loops, and Room-grounded operational summaries.
  - `OrganizationalKnowledgeService` (M9): Access-bounded organizational memory (`OWNER_ONLY`/`EXECUTIVE`/`DEPARTMENT`/`COMPANY`), immutable version history, conflict/expiration detection, and deterministic lexical keyword ranking (no fake vector embeddings).
  - `CeoExecutiveAgent`: Natural-language directive analysis, structured JSON plan validation, clarification prompts, and executive briefings built strictly from persisted Room records.
  - `ModelRouter` + `AiProvider`: OpenAI-compatible HTTP provider adapter with SSRF protections, DNS pinning, unconditional cross-origin redirect rejection, and per-department model/remote-LLM policies.
  - `LocalInferenceRuntime` + `LocalModelManager`: Honest Android `llama.cpp` JNI contract, GGUF magic/SHA-256 verification, single-model load guard, low-memory safety checks, and explicit backend taxonomy distinguishing `REAL_LOCAL_LLM`, `REMOTE_LLM`, and `DETERMINISTIC_OFFLINE`.
- **Virtual Headquarters (`godot_hq/` & `app/src/main/java/com/example/godot/`)**
  - Active Godot project: **`godot_hq/`** (Godot 4.8 Mobile renderer, isolated `:godot` Android process).
  - Obsolete legacy folder `godot-office/` has been removed.
  - `GodotBridgeSyncManager` enforces atomic monotonic sequencing, pre-sequenced generator advancement, stale/duplicate rejection, gap resync recovery, and a strict read-only inbound action allowlist.
  - M9 event sync adds team formation, discussions, consensus/escalation, independent review/revision, blocked status, assistance requests, and knowledge-sharing events.
  - Native Jetpack Compose `VirtualOfficeScreen` serves as an interactive fallback when the exported Godot AAR is absent.

## Building & Testing

```bash
# Requires JDK 21, Android SDK (compileSdk 37 / build-tools 37.0.0), and exported Godot AAR at app/libs/sardena_hq.aar
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug
./gradlew --no-daemon :app:assembleDebug
```

Note: `app/build.gradle.kts` requires `app/libs/sardena_hq.aar` (exported from `godot_hq/` via Godot 4.8 in CI or locally with Android export templates). Native `llama.cpp` (`libsardena_llama.so`) and GGUF weights are not bundled in this environment; `LOCAL_GGUF` resolves honestly to `DETERMINISTIC_OFFLINE` without an attached runtime. See `.github/workflows/android-ci.yml` and `docs/M9_AUTONOMOUS_WORKFORCE.md` for full details.

## Documentation

- `docs/M4_GODOT_INTEGRATION.md` — Initial bridge contract & architecture
- `docs/M5_COMMUNICATIONS.md` — Communications, membership, and peer QA gates
- `docs/M6_LIVING_3D_HEADQUARTERS.md` — Procedural office dressing & ambient idle movement
- `docs/M7_IMMERSIVE_HEADQUARTERS.md` — Godot 4.8 AAR export & articulated rigs
- `docs/M8_DEEP_REMEDIATION.md` — Security hardening, local AI architecture, workforce scaling, and honest status
- `docs/M9_AUTONOMOUS_WORKFORCE.md` — Autonomous agent collaboration, multi-agent discussions, knowledge versioning, operational intelligence, and DB v6/backup v7
