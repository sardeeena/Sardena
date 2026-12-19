# Sardena OPS — M4 Godot 4.x Integration Guide & Status

## 1. Honest Current Integration Status
- **Implemented & Verified**:
  - Full versioned Kotlin ↔ Godot wire protocol (`GodotBridgeProtocol`, schema v1) extending the existing `GodotBridgeContract` and `OfficeEvent` types.
  - Pure deterministic `OfficeStateMapper` projecting real Room database records (dynamic departments, dynamic employees, tasks, meetings, deliverables) into scalable zones, stable positions, hierarchy links, collaboration links, and strict animation states.
  - `GodotBridgeSyncManager` with monotonic sequence tracking, LRU duplicate-event suppression, sequence-gap resync recovery, unknown-event safety, lifecycle pause/resume, and strict read-only inbound action validation.
  - `ReflectiveGodotBridge` runtime detector that attaches to a genuine `org.godotengine.godot.Godot` AAR + `assets/sardena_hq.pck` when bundled and transparently reports `NOT_BUNDLED_IN_BUILD` otherwise.
  - Complete, isolated Godot 4.3+ Mobile project under `godot_hq/` (`project.godot`, `scenes/main_office.tscn`, `scripts/sardena_bridge.gd`, `scripts/office_generator.gd`, `scripts/avatar_controller.gd`, `scripts/camera_rig.gd`, `scripts/main_office.gd`).
  - Upgraded native Jetpack Compose interactive Virtual Headquarters fallback (`VirtualOfficeScreen.kt`) with dynamic departments/employees, camera orbit/pan/zoom/follow/focus, minimap, graphics presets, employee inspection with profile/task/department/message shortcuts, meeting details, and bridge diagnostics.
- **Blocked in Cloud Build Environment**:
  - **Godot 4.x Editor / Export Templates** are not installed in this container.
  - **Android NDK** (`/opt/android/sdk/ndk`) is not installed in this container.
  - Therefore, `assets/sardena_hq.pck` and the compiled `org.godotengine:godot` Android AAR are **not** bundled into the APK in this environment. No placeholder AAR, fake 3D claim, or WebView substitute was introduced.

## 2. How to Bundle the Real Godot 4.x AAR + PCK (Local / CI Build)
1. Install **Godot Engine 4.3+ stable** and matching **Android Export Templates**.
2. Install **Android NDK** matching your Godot version (e.g., `ndk;23.2.8568313` or Godot 4.3 recommended NDK).
3. Open `godot_hq/project.godot` in Godot 4.3+ and export the pack:
   - Export preset: Android (or Pack Only) -> output to `app/src/main/assets/sardena_hq.pck`.
4. Add the official Godot Android Library dependency in `app/build.gradle.kts` (when ready to ship with `.pck`):
   ```kotlin
   implementation("org.godotengine:godot:4.3.0.stable")
   ```
5. Register a thin `GodotPlugin` singleton named `SardenaGodotPlugin` in a dedicated `GodotHqHostActivity` forwarding:
   - `dispatchEventJson(String)` -> emits signal `sardena_event`
   - `dispatchFullSyncJson(String)` -> emits signal `sardena_full_sync`
   - `setRenderMode(String)` -> emits signal `sardena_render_mode`
   - `focusZone(String)` / `followEmployee(String)` / `resetCamera()` -> emits signal `sardena_camera_command`
   - `setLifecycleActive(Boolean)` -> emits signal `sardena_lifecycle`
   - `onGodotIntent(String)` -> forwards **only** to `GodotBridgeSyncManager.handleInboundMessage(...)`
6. `ReflectiveGodotBridge` automatically detects both `org.godotengine.godot.Godot` and `assets/sardena_hq.pck` and switches availability from `NOT_BUNDLED_IN_BUILD` to `READY_AAR_PRESENT` / `ACTIVE`.

## 3. Security Boundary
Godot is strictly a **read-only visualization layer**:
- Allowed inbound intents (`GodotBridgeProtocol.ALLOWED_INBOUND_ACTIONS`):
  - `SELECT_EMPLOYEE`, `SELECT_DEPARTMENT`, `SELECT_MEETING`, `REQUEST_RESYNC`, `CAMERA_CHANGED`, `RENDER_ERROR`.
- Forbidden (rejected & audited by `GodotBridgeSyncManager`):
  - Direct Room/SQLite mutations, task execution, permission grants, approvals, secret reads, or external actions.

## 4. Asset Licensing
All 3D geometry in `godot_hq/scripts/office_generator.gd` and `godot_hq/scripts/avatar_controller.gd` is original procedural geometry authored for Sardena OPS (no copyrighted third-party characters or unverified asset packs). If replacing procedural avatars with external GLB/glTF rigs in future builds, verify CC0 / commercial-compatible licenses and record attribution here.
