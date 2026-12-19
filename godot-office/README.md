# Sardena OPS — Godot 4.x 3D Virtual Headquarters Module

> **Build Environment Status**: This container does **not** include the Godot 4.x Engine editor, Android export templates, or Android NDK/CMake. Therefore, a compiled `godot-lib.aar` binary is **not** embedded here. The Android app runs a **native Jetpack Compose isometric interactive headquarters** connected to the exact same `OfficeEvent` stream, and never substitutes a WebView imitation.

## Event Contract
The Android `OrchestrationEngine` emits strict JSON payloads via `GodotBridgeContract`:
```json
{
  "id": "uuid",
  "type": "EMPLOYEE_TASK_STARTED | EMPLOYEE_MEETING_STARTED | EMPLOYEE_NEEDS_APPROVAL | ...",
  "employeeId": "emp-cfo",
  "targetEmployeeId": "emp-ceo",
  "targetZone": "FINANCE",
  "label": "Financial assessment",
  "timestamp": 1730000000000
}
```

## Integrating the Compiled Godot 4.x AAR Externally
1. Open `/godot-office` in **Godot 4.3+**.
2. Populate GLB/glTF permissively licensed executive office geometry and humanoid avatars inside `scenes/main_hq.tscn` with NavigationRegion3D waypoints per zone (`EXEC_SUITE`, `OPERATIONS`, `FINANCE`, `TECH`, `MARKETING`, `SALES`, `HR`, `RESEARCH`, `LEGAL`, `CONFERENCE`, `LOUNGE`, `PRESENTATION`, `RECEPTION`).
3. Install Android Build Template and export the `.aar` library module.
4. Implement `GodotBridgeContract` forwarding `dispatchEvent(event)` to `hq_controller.gd:handle_sardena_event(event.toBridgeJson())`.
5. Toggle `office_configurations.godotModuleEnabled = true` in Settings.
