# M7 — Immersive Headquarters Foundation

## Implemented in this change
- Restored camera orbit in the native fallback: drag rotation, pinch zoom, pan, step rotation, zoom controls and camera reset.
- Replaced the minimal capsule/sphere avatar with a more complete first-party procedural humanoid: distinct skin/hair palettes, hair cap, eyes, ears, nose, tailored jacket, shirt, tie, trousers, hands and shoes.
- Expanded generated department spaces with visible perimeter walls and glass partitions, doorway openings, ceiling panels, wall identity panels, framed storage, monitor workstations, keyboards, mice, ergonomic chairs and a furnished boardroom.
- Kept visual-only motion separate from authoritative employee/task state. Work, pause, approval and meeting status remain driven by the Room-backed snapshot and office events.

## Important limitations — not represented as complete
- The Godot Android AAR/PCK is still not integrated into the Android application in this change. The installed app therefore continues to use the native Compose fallback until the embedding host and export pipeline are completed and device-tested.
- Procedural humanoids are improved primitive-based models, not skinned production character assets. Facial expressions, hair meshes, hand articulation and skeletal animation remain future work.
- Natural multi-room navigation, collision-aware pathfinding, social proximity behavior, seated poses attached to actual chairs, and live speech/conversation bubbles require a coordinated behavior/navigation layer and verified message/event payloads. This change does not invent dialogue or fake agent activity.
- A true embedded Godot runtime requires the Android Godot library, a compatible Android export, lifecycle-safe hosting, bridge/plugin synchronization and physical-device validation. Official Godot documentation warns that only one engine instance is supported per process and that some automatic orientation/resizing changes can crash the host.

## Validation required
- Godot 4.3 headless import, script parse and main-scene smoke test.
- Android unit/Robolectric tests, lint and debug APK build.
- Physical Android checks for camera gestures, touch hit-testing, thermal/performance behavior, and visual quality at supported render modes.
- Separate runtime-integration milestone before claiming the Godot 3D scene is visible in the installed Android app.
