# Sardena OPS — M8 Deep Remediation, Security Hardening & AI Workforce Expansion

## 1. Security Vulnerabilities Fixed

1. **Cross-Origin Redirect Data Leak (`AiProvider.kt`)**
   - Removed the `hasApiKey` condition in `ProviderUrlValidator.validateRedirect(...)`.
   - All cross-origin redirects (scheme, host, IPv6-normalized host, or effective port mismatch) are now rejected unconditionally—even when no API key is configured—preventing prompts, company context, or cookies from leaking to another origin.
   - Blocked HTTP 301/302/303 redirects on `POST` requests to preserve payload integrity (only same-origin 307/308 redirects are allowed).
   - HTTPS-to-HTTP downgrades and redirects to loopback/private/metadata addresses remain blocked.

2. **XLSX Formula Injection & Safe Import (`DeliverableFileManager.kt`)**
   - Ordinary cell values from `headers` and `rows` are now emitted strictly as `inlineStr` (or finite numeric `<v>` values); strings starting with `=` no longer create `<f>` formulas.
   - Added `neutralizeSpreadsheetText(...)` to neutralize spreadsheet formula triggers (`=`, `+`, `-`, `@`, `\t`, `\r`) with a leading apostrophe.
   - Explicit formulas are permitted **only** via the trusted `trustedFormulas: Map<Pair<Int, Int>, String>` parameter and filtered against dangerous functions (`WEBSERVICE`, `HYPERLINK`, `IMPORT`, `DDE`, `CMD|`, `EXEC`, `SHELL`, `FILTERXML`).
   - Added `readXlsxWorkbook(...)` with zip-bomb bounds (max 64 entries, max 16 MB uncompressed), path-traversal rejection, and XXE-disabled XML parsing. Formulas are never evaluated during import.

3. **Owner Session & Approval Hardening (`SecurityPreferences.kt`, `SardenaViewModel.kt`, `MainActivity.kt`)**
   - Preserved existing PBKDF2-HMAC-SHA256 (120,000 iterations), constant-time verification, and Android Keystore AES-256-GCM secret wrapping.
   - Added persistent DataStore failed-attempt counter and progressive lockout delays surviving restarts (3 free attempts, then 5s → 15s → 30s → 60s → 5m → 15m).
   - Added configurable session timeout locking (`DEFAULT_SESSION_TIMEOUT_MINUTES = 5`) wired to `MainActivity.onStop()` / `onStart()`.
   - Enforced fail-closed `AuthGateState.Unlocked` checks inside `decideApproval(...)` and `executeApprovedAction(...)`.
   - Biometric authentication remains honestly gated (not simulated) because `androidx.biometric:biometric` is not yet included in the Gradle version catalog.

## 2. Godot Bridge Sequencing & Navigation Fixes

- **`GodotBridgeSyncManager.kt`**:
  - Added atomic `nextSequence()` and `advanceSequenceTo(seq)` so pre-sequenced events advance the internal generator and never collide with subsequent auto-sequenced events.
  - Added stale/out-of-order sequence rejection when `event.sequenceNumber <= lastSequenceAccepted`.
  - Retained duplicate ID suppression, gap detection, and automatic full-state resync recovery.
- **`OrchestrationEngine.kt`**:
  - `emitOfficeEvent(...)` now allocates sequences atomically via `godotSyncManager.nextSequence()` instead of non-atomic `currentSequence() + 1L`.
- **`godot_hq/scripts/sardena_bridge.gd`**:
  - Moved stale-sequence checks before dedup insertion so dropped stale events do not consume dedup slots.
  - Gap events now emit `REQUEST_RESYNC` and wait for full sync rather than advancing past missing events.
  - `apply_full_sync` clears `_seen_event_ids` cleanly.
- **`godot_hq/scripts/office_navigation.gd`**:
  - Dynamically scales `_cell_size` for large headquarters layouts so `AStarGrid2D` rebuilds remain bounded on mobile devices (max 160×160 cells).

## 3. Dynamic Workforce Scaling

- **`OrchestrationEngine.kt`**:
  - Removed the fixed `scored.take(4)` department cap in `selectRelevantSpecialists(...)`.
  - Now scales dynamically across all genuinely relevant active departments (default cap 16, hard safety cap 32).
  - Supports multi-employee-per-department assignment on broader/company-wide directives, preferring skill matches and lower completed-task load.
- **`CeoExecutiveAgent.kt`**:
  - Raised deterministic planner cap from `.take(5)` to `.take(16)`.

## 4. Real Local AI Inference Architecture

- **`LocalInferenceRuntime.kt`**:
  - Clean `LocalInferenceRuntime` contract for Android `llama.cpp` JNI (`libsardena_llama.so`).
  - Honest `LlamaCppJniRuntime` checking actual native library availability, low-memory safety via `ActivityManager`, single-model load mutex, timeout/cancellation, and streaming `Flow<String>`.
  - Explicit `InferenceBackendKind` taxonomy: `REAL_LOCAL_LLM`, `REMOTE_LLM`, `DETERMINISTIC_OFFLINE`.
  - Zero fabricated tokens when native runtime or GGUF weights are absent.
- **`LocalModelManager.kt`**:
  - Reference catalog metadata (no bundled weights in APK).
  - App-private `.gguf` discovery, path-traversal protection, GGUF magic-byte validation, SHA-256 verification, atomic import/removal, RAM/disk compatibility checks, and storage accounting.
- **`ModelRouter.kt`**:
  - Added `classifyBackend(...)` and optional `localRuntime` / `localModelManager` injection while preserving strict no-silent-downgrade behavior.

## 5. Repository Cleanup & Reconciled Documentation

- Removed obsolete `godot-office/` directory (`project.godot`, `README.md`, `scripts/hq_controller.gd`) after confirming zero references outside itself.
- Active Godot project is **`godot_hq/`** (Godot 4.8 Mobile).
- Note on earlier docs: `M4_GODOT_INTEGRATION.md` and `M6_LIVING_3D_HEADQUARTERS.md` reflect earlier milestones before Godot 4.8 AAR CI export (`M7_IMMERSIVE_HEADQUARTERS.md`).

## 6. Application Identity & Versioning Assessment

- Current `applicationId`: `com.aistudio.sardenaops.kxmpqz` (`versionCode = 1`, `versionName = "1.0.0"`).
- **Important**: Changing `applicationId` breaks in-place upgrades and separates app-private Room/DataStore/Keystore storage on existing devices. It has been intentionally preserved.
- Recommended future pre-store release strategy: pick a permanent branded ID (e.g., `com.sardena.ops`) **before** any public Play Store release, pair with an encrypted `.sardena` backup migration path for existing testers, and manage release signing keys exclusively outside source control.

## 7. Honest Status & Remaining Limitations

- **Not present in this build container**:
  - `.git` repository metadata / GitHub credentials (cannot create branch, push, open PR, or trigger Actions from here).
  - Godot 4.8 editor/export templates and `app/libs/sardena_hq.aar`.
  - Android NDK / CMake / Ninja and compiled `libsardena_llama.so`.
  - Bundled GGUF model weights.
  - Physical Android device or emulator for live rendering, biometric, notification, and inference verification.
- **Not production-ready yet**:
  - Native on-device `llama.cpp` inference awaits NDK compilation and device benchmarking.
  - Optional Android `BiometricPrompt` requires adding `androidx.biometric:biometric` when online.
  - External connector actions (payments, outbound emails, publishing) remain intentionally unimplemented and approval-gated.
