# M7 — Immersive Headquarters

## Implemented

### Official Godot Android project export and runtime
- Added a Godot 4.8 Android export preset configured for Gradle-based **AAR** output (not a raw source-file copy).
- Android CI installs the official Godot 4.8 editor and export templates, configures the Android SDK/JDK, and exports `godot_hq` into `app/libs/sardena_hq.aar` before running Android tests, lint and APK packaging.
- The Android app depends on both the official Godot runtime Maven AAR and the exported first-party HQ AAR. Gradle fails closed if the exported project archive is missing.
- Added a dedicated GodotActivity host in an isolated `:godot` Android process, in line with Godot's one-engine-instance-per-process constraint.
- Added a narrow `SardenaGodotPlugin` bridge. The Virtual tab launches the immersive Godot scene with a Room-backed snapshot; subsequent snapshots and office events are broadcast into the running Godot process.
- Godot can send only allow-listed selection / camera / diagnostics intents back to Compose. It cannot write Room data, execute tasks, approve actions, or access secrets.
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
- Agents in real active work states are routed to generated workstation/chair positions and use seated typing, reading or thinking poses.
- Real collaboration links from shared project work and the Room-backed snapshot bring collaborating agents together in the collaboration lounge and orient them toward one another.
- Walking agents receive periodic local separation steering to reduce crowd overlap while preserving AStarGrid2D route waypoints.
- Context bubbles display verified meeting titles, collaboration labels and actual office-event labels. The 3D scene does not invent dialogue or imply that a message was sent when no message record exists.

## Validation and remaining limitations
- Godot headless import / script parse / main-scene smoke test and Android unit/Robolectric, lint and debug APK build run in CI.
- Physical Android-device launch, touch, GPU/thermal, memory and lifecycle checks are still required. CI cannot substitute for testing on the owner's device.
- The character system is an original articulated procedural rig with clothing, facial details and message-driven mouth motion. It is not a photorealistic authored skinned character pack or motion-capture set.
- Navigation uses a collision-aware AStarGrid2D approximation plus local crowd-separation steering; baked NavigationMesh and full physics-based crowd avoidance remain future refinements.
- The bridge now projects the latest 12 delivered, non-deleted messages from employee-only conversations into short-lived avatar speech bubbles with speech animation. Conversations containing the Owner or any non-employee participant are excluded from the shared 3D scene; full message history remains in Communications.
- Working agents are routed to generated desk/chair positions and use seated typing, reading and thinking poses. The Android application is initialized only in the main process; the Godot process does not start a second Room/orchestration/WorkManager stack.
- The Godot export targets ARM64 Android devices and x86_64 Android emulators. Emulator instrumentation waits for the Godot main-loop ready signal, rather than only checking that the Activity opened.
- CI now runs a dedicated Android emulator smoke test against the exported Godot AAR, in addition to unit tests, lint, APK packaging and Godot headless validation.
- The export marker is generated only after the Godot AAR passes archive validation; a checked-in marker cannot falsely advertise a successful export.
- Domain mutation remains exclusively in the Android application layer.
