# M6 — Living 3D Headquarters

## Implemented in this milestone branch

- Expanded procedural Godot room dressing: individual workstations, monitor displays, ergonomic seating, meeting-room chairs, storage, glass/window panels, department accent panels, warm accent lights, and potted plants.
- Department rooms use the live company snapshot and department accent color; executive suite, conference room, presentation hall, reception, and collaboration lounge continue to be generated as shared spaces.
- Added short ambient walks for at most one genuinely IDLE employee per interval, constrained to that employee's current department zone. This is presentation-only: it does not alter employee status, tasks, assignments, messages, or persisted data.
- Walking avatars now smoothly face their travel direction and use the existing procedural walk animation.
- Busy, collaborating, meeting, waiting, paused, and suspended states remain controlled by the authoritative Room-backed snapshot. Company pause disables ambient roaming.
- Removed the obstructive bottom Orbit slider bar from the native Virtual HQ screen. Touch gestures remain available for camera movement; a compact zoom control remains without covering the floor.
- Enriched the native fallback with monitor, chair, and plant details, plus subtle visual-only roaming for idle staff so the currently bundled fallback is not static.
- Added a regression assertion that the Orbit control is no longer displayed.

## Honest limitations / release gates

- The Godot 4.x Android runtime/AAR and exported PCK are still not bundled into the Android APK. The Android screen therefore continues to use its native fallback until a compatible Godot Android export/runtime is installed and integrated.
- This milestone improves the Godot project and native controls; it does not claim that the Android app already renders the new 3D environment.
- Ambient walking is currently simple room-local point-to-point roaming, not full navigation-mesh pathfinding. It does not yet provide obstacle avoidance, elevators, multi-floor navigation, or owner-editable furniture placement.
- Full Android validation is still required for touch camera behavior, performance on target devices, and the real Godot host bridge.

## Verification

Android unit/Robolectric UI tests, lint, and APK build are run by the existing Android CI workflow. The Godot scripts must additionally pass a Godot 4.3 headless editor parse/import check before release.
