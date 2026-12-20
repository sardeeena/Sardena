# M7 — Immersive Headquarters

## Implemented

### Godot runtime in the Android app
- Added the official Godot 4.8.0 Android runtime AAR from Maven Central and a dedicated `:godot` Android process / `GodotActivity` host. The isolated process respects Godot's one-engine-instance-per-process constraint.
- Gradle copies the first-party `godot_hq` project files to the Android assets root for the runtime; the app no longer depends on an externally supplied PCK file.
- Added a narrow `SardenaGodotPlugin` bridge. The Virtual tab launches the immersive Godot scene with a Room-backed snapshot; subsequent snapshots and office events are broadcast into the running Godot process.
- Godot can send only allow-listed selection / camera / diagnostics intents back to the Compose app. It cannot write Room data, execute tasks, approve actions, or access secrets.
- The native Compose HQ remains available as a fallback and for richer record inspection.

### Articulated employee characters
- Replaced the old capsule-and-sphere avatar with a first-party `Skeleton3D` hierarchy and modular bone-attached meshes.
- Added articulated hips, spine, chest, neck, head, upper/lower arms, hands, thighs, knees and feet; tailored jacket, shirt, tie, trousers, shoes, hair and facial details.
- Added deterministic appearance palettes and state-driven idle, walk, type, read, think, meeting, present, celebrate, pause and suspended poses.
- This is an original procedural rig, not a photorealistic or third-party skinned character pack. High-resolution authored meshes, facial blendshapes and motion-capture animation remain optional art-quality upgrades.

### Office navigation and social choreography
- Added an AStarGrid2D navigation layer rebuilt from the current generated office layout. It marks room boundaries, door openings and desk / boardroom furniture as obstacles and computes routed waypoints between zones.
- Idle employees can roam within their own rooms using the route grid; busy, paused, waiting and suspended employees are not randomly reassigned.
- Active meeting participants are routed to distinct boardroom seats, face the room and transition into seated poses; presenters use a presentation pose.
- Real collaboration links from the Room-backed snapshot bring collaborating agents together in the collaboration lounge and orient them toward one another.
- Context bubbles display verified meeting titles, collaboration labels and actual office-event labels. The 3D scene does not invent dialogue or imply that a message was sent when no message record exists.

## Validation status and limitations

- Godot headless import / script parse / main-scene smoke test is required on Godot 4.8 stable.
- Android unit/Robolectric tests, lint and debug APK build must pass before merge.
- The Godot runtime is wired into the Android APK build and launch flow, but physical-device launch, touch, GPU/thermal and lifecycle checks are still required. CI cannot substitute for testing on the owner's Android device.
- The current Godot bridge streams Room-backed office snapshots and office events. It does not yet stream full persisted chat-message bodies into speech bubbles; actual chat remains available in the Communications UI.
- Procedural bone-attached characters are articulated but not yet authored high-detail skinned assets. Collision-aware routing currently uses a grid approximation of room/furniture footprints rather than a baked NavigationMesh; dynamic crowd avoidance and route reservations remain future refinements.
- Godot selection callbacks are allow-listed and return to Compose; domain mutation remains exclusively in the Android application layer.
