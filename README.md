# Sardena OPS

**Sardena OPS** is a private, local-first native Android AI company operating system built with Kotlin, Jetpack Compose, Material 3, Room SQLite, DataStore, OkHttp, WorkManager, Coroutines/Flow, and an isolated Godot 4.8 Android 3D headquarters visualization.

## Architecture Overview

- **Android Domain & Persistence (`app/src/main/java/com/example/data/`)**
  - **Room database schema v7** with forward-only non-destructive migrations (`1→2→3→4→5→6→7`). M10 (`MIGRATION_6_7`) adds `workflows`, `workflow_steps`, `tool_executions`, `approval_policies`, `workflow_templates`, `deliverable_reviews`, and `learning_records`.
  - **Encrypted `.sardena` backup/restore archives (schema v8)** using AES-256-GCM with PBKDF2 key derivation (`BackupManager`). Restores legacy v1–v7 archives inside a database transaction (`db.withTransaction`), rejects tampered/wrong-password archives, and explicitly excludes API keys, Android Keystore material, and Owner passcodes.
  - **Deliverable & attachment handling (`DeliverableFileManager`)**: TXT, MD, CSV, JSON, HTML, PDF, and hardened OpenXML XLSX export plus bounded XLSX import (entry-count limit, 16 MB uncompressed zip-bomb cap, path-traversal check, XXE-disabled XML parser, formula-injection neutralization). Conversation attachments enforce MIME allowlisting, magic-byte validation, and a 20 MB cap.
  - **Owner authentication & secret storage (`SecurityPreferences`)**: PBKDF2-HMAC-SHA256 (120,000 iterations), constant-time verification, progressive failed-attempt lockout backoff, configurable session timeout locking, and Android Keystore AES-256-GCM secret wrapping with explicit `SecretReadResult` states (`Missing`, `Found`, `Corrupted`, `KeystoreUnavailable`). Absent Keystore keys are never silently regenerated while encrypted secrets exist; callers receive explicit errors and recovery requires controlled `resetEncryptedSecretsAndRotateKey()`.
- **AI Workforce, Orchestration & Autonomous Operations (`app/src/main/java/com/example/engine/`)**
  - **M10 Autonomous Operations (`engine/operations/`)**: `AutonomousWorkflowEngine`, `WorkflowStateMachine`, `ApprovalPolicyEngine`, `ToolRegistryAndExecutor`, `WorkflowTemplates`, `QualityAndLearningService`, and `OperationsMetricsService`, backed by WorkManager (`WorkflowExecutionWorker`) and Emergency Stop enforcement.
  - **External Connector Contracts (`ExternalConnectors.kt`)**: Explicit interfaces covering `EMAIL`, `CALENDAR`, `SOCIAL_MEDIA`, `CRM`, `BUSINESS_SYSTEM`, and `EXTERNAL_API` with auth state, retry policy, Owner-approval gating, and Emergency Stop checks. All built-in external adapters currently ship honestly as `UNCONFIGURED` and return `EXTERNAL_CONNECTOR_UNAVAILABLE` rather than simulating delivery.
  - **Collaboration & Intelligence (M9)**: `AgentCommunicationEngine`, `MultiAgentDiscussionEngine`, `WorkforceManager`, `ManagementIntelligenceEngine`, and `OrganizationalKnowledgeService` (access-bounded versioned memory with deterministic lexical keyword ranking).
  - **CEO & Core Orchestration**: `CeoExecutiveAgent`, `OrchestrationEngine` (dynamic multi-department delegation, dependency scheduling, `DynamicConcurrencyController`, atomic approval binding, independent peer QA).
  - **AI Execution Modes (`ModelRouter`, `AiProvider`, `LocalInferenceRuntime`)**:
    - `REMOTE_LLM`: OpenAI-compatible HTTP adapter with SSRF/DNS validation, disabled auto-redirects (same-origin/non-downgrade validation for manual redirects), **2 MB bounded response body reading**, redacted error logging, and strict credential-error surfacing.
    - `REAL_LOCAL_LLM`: Honest `llama.cpp` JNI contract (`LlamaCppJniRuntime`) checking for `libsardena_llama.so`. **Not bundled in this APK** (build environment lacks Android NDK/CMake).
    - `DETERMINISTIC_OFFLINE`: Built-in non-LLM workflow engine (`StructuredLocalEngine`), explicitly tagged `ExecutionOrigin.DETERMINISTIC_OFFLINE`. Never masquerades as neural LLM output.
- **Virtual Headquarters (`godot_hq/` & `app/src/main/java/com/example/godot/`)**
  - Active Godot project: **`godot_hq/`** (Godot 4.8 Mobile renderer, isolated `:godot` Android process).
  - `GodotHQActivity` registers its non-exported broadcast receiver before `super.onCreate()`, tracks explicit `GodotRuntimeState` (`INITIALIZING`, `PLUGIN_ATTACHED`, `MAIN_LOOP_READY`, `TIMED_OUT`, `DESTROYED`), runs a startup watchdog timer with structured logs, updates `setIntent(intent)` in `onNewIntent()`, and responds to `ACTION_QUERY_READY` so late listeners or recreated hosts cannot deadlock on a missed one-shot readiness broadcast.
  - `SardenaGodotPlugin` synchronizes queued snapshots/events across threads and allowlists read-only inbound intents including `SELECT_WORKFLOW`, `SELECT_EMPLOYEE`, `SELECT_DEPARTMENT`, `SELECT_MEETING`, `CAMERA_CHANGED`, and `RENDER_ERROR`.
  - Native Jetpack Compose `VirtualOfficeScreen` serves as an interactive fallback when the exported Godot AAR (`app/libs/sardena_hq.aar`) is absent.

## Security Safeguards

- `app/src/main/res/xml/file_paths.xml`: Least-privilege `FileProvider` configuration exposing **only** `files/deliverables/` (no broad `path="."` root exposures).
- `app/src/main/res/xml/network_security_config.xml`: Global cleartext traffic denied; loopback HTTP (`127.0.0.1`, `localhost`, `10.0.2.2`) allowed solely for local Ollama/`llama.cpp` servers.
- `app/src/main/AndroidManifest.xml`: `android:allowBackup="false"`, `backup_rules.xml` & `data_extraction_rules.xml` exclude all domains, and `FileProvider` is `android:exported="false"`.
- `ModelRouter.redactSecrets()`: Scrubs `Bearer` tokens, `sk-` keys, `AIza` keys, and `api_key`/`token`/`secret` assignments before logs, error strings, or tool audit previews.

## Building, Testing & CI

```bash
# Requires JDK 21, Android SDK (compileSdk 37 / build-tools 37.0.0), and exported Godot AAR at app/libs/sardena_hq.aar
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug
./gradlew --no-daemon :app:assembleDebug
```

- **`.github/workflows/android-ci.yml`**: Installs JDK 21, Android SDK 35 & 37, Godot 4.8 + export templates; exports and validates `app/libs/sardena_hq.aar`; runs unit/migration/Robolectric tests, `lintDebug`, and x86_64 emulator instrumentation (`GodotHQRuntimeSmokeTest`); builds debug APK; and uploads APK, HTML/XML test & lint reports, and emulator/Godot logs.
- **`.github/workflows/godot-hq-validation.yml`**: Headless Godot 4.8 project import, GDScript parse validation, main scene smoke test (failing on script or resource-load errors), and log artifact upload.
- **Release Readiness Note**: `app/build.gradle.kts` currently ships release builds with `isMinifyEnabled = false` and environment-managed signing configs. For store distribution, configure an offline release keystore outside source control, evaluate R8 shrinking carefully with keep rules for reflective Godot plugin entry points, and compile `libsardena_llama.so` via Android NDK/CMake if bundled on-device GGUF inference is desired.

## Documentation

- `docs/M4_GODOT_INTEGRATION.md` — Initial bridge contract & architecture
- `docs/M5_COMMUNICATIONS.md` — Communications, membership, and peer QA gates
- `docs/M6_LIVING_3D_HEADQUARTERS.md` — Procedural office dressing & ambient idle movement
- `docs/M7_IMMERSIVE_HEADQUARTERS.md` — Godot 4.8 AAR export & articulated rigs
- `docs/M8_DEEP_REMEDIATION.md` — Security hardening, local AI architecture, workforce scaling, and honest status
- `docs/M9_AUTONOMOUS_WORKFORCE.md` — Autonomous agent collaboration, multi-agent discussions, knowledge versioning, and operational intelligence

