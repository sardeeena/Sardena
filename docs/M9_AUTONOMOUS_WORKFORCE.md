# Sardena OPS — Milestone 9: Autonomous Multi-Agent Workforce, Real Collaboration & Operational Intelligence

## Status & Scope

M9 extends the M1–M8 Sardena OPS foundation without rebuilding, removing, or weakening any existing capability, security boundary, approval gate, encrypted backup compatibility, or Godot virtual headquarters bridge.

All operational metrics, discussions, reviews, and AI execution origins are persisted in Room SQLite and grounded strictly in actual records. Where a native runtime or CI artifact is unavailable (e.g., native `llama.cpp` shared library `libsardena_llama.so`, local GGUF weights, or CI-exported `app/libs/sardena_hq.aar`), the system honestly reports the limitation and never fabricates LLM calls or 3D rendering.

---

## Architecture Changes

### 1. Database Schema v5 → v6 (`SardenaDatabase.MIGRATION_5_6`)
Forward-only, non-destructive migration preserving all M1–M8 rows.

**Additive columns on existing tables:**
- `tasks`: `reviewerEmployeeId`, `requiresIndependentReview`, `blockerReason`, `escalationTargetId`
- `conversations`: `isTemporary`, `purpose`, `expiresAt`
- `messages`: `priority` (default `NORMAL`), `relatedDeliverableId`, `discussionId`
- `company_memory`: `ownerEmployeeId`, `versionNumber` (default `1`), `topicKey`, `expiresAt`, `reviewDueAt`

**New M9 tables & indexes:**
- `collaboration_teams` & `collaboration_team_members` (standing and temporary cross-department teams)
- `delegation_policies` (seniority/department cross-department rules & workload caps)
- `discussions`, `discussion_participants`, `discussion_contributions` (bounded multi-round discussions, stances, consensus, preserved minority opinions, truthful execution origin per contribution)
- `knowledge_versions` (immutable version history snapshots for organizational knowledge)
- `department_model_policies` (per-department preferred model and `allowRemoteLlm` policy)
- `collaboration_limits` (configurable guardrails: max rounds, token budget, timeout, retries, concurrency, consensus threshold, discussion queue cap)

### 2. Encrypted Backup Schema v7 (`BackupManager`)
- Exports and restores all 9 M9 tables and all additive columns using AES-256-GCM + PBKDF2-HMAC-SHA256.
- Backward-compatible with legacy v1–v6 `.sardena` archives (missing M9 keys default safely).
- Never exports API keys, Keystore material, or passcodes.

### 3. Autonomous Internal Communication (`AgentCommunicationEngine`)
- Persistent agent-to-agent direct messages (`AGENT_DIRECT`), department, project, task, executive, discussion, and team channels.
- Priority levels (`NORMAL`, `HIGH`, `URGENT`), mentions, deliverable/task/project references, and urgent/escalation notifications.
- Membership enforcement via `CapabilityGuard.checkMessageSendPermission`; inactive/suspended/archived employees cannot send or read operational threads.
- Prompt-injection sanitization and `PROMPT_INJECTION_FILTERED` audit logging on inter-agent messages.
- Temporary & standing cross-department team formation and dissolution.
- Emits Godot events (`AGENT_ASSISTANCE_REQUESTED`, `EMPLOYEE_MESSAGE_SENT`, `TEAM_FORMED`).

### 4. Dynamic Workforce & Org Management (`WorkforceManager`)
- Explicit manager resolution via `DepartmentEntity.directorEmployeeId` first (never assuming the first employee in a department is the manager).
- Cycle-free reporting hierarchy checks (`CapabilityGuard.wouldCreateReportingCycle`) and task dependency cycle detection (`CapabilityGuard.wouldCreateTaskDependencyCycle`).
- Workload-balanced, capability-based assignee selection excluding paused departments and inactive employees.
- Safe promotion (cannot promote AI employees to `OWNER`), manager replacement, and graceful retirement (archives employee, clears director pointer, reassigns open tasks or marks them `ESCALATED`).

### 5. Bounded Multi-Agent Discussions (`MultiAgentDiscussionEngine`)
- Multi-round cross-department discussions with no 3–4 agent cap.
- Configurable guardrails stored in `collaboration_limits`: max rounds, max token budget, timeout, max retries, consensus threshold, and discussion queue backpressure cap.
- Re-checks Emergency Stop before every agent turn.
- Tracks stances (`SUPPORT`, `OPPOSE`, `CONCERN`, `NEUTRAL`), computes support ratios, preserves minority opinions in `minorityOpinionsJson`, and escalates to manager/CEO/Owner when max rounds or token budget is exhausted without consensus.
- Tags every contribution truthfully as `REAL_LOCAL_LLM`, `REMOTE_LLM`, or `DETERMINISTIC_OFFLINE`.

### 6. Organizational Knowledge (`OrganizationalKnowledgeService`)
- Enforces access levels (`OWNER_ONLY`, `EXECUTIVE`, `RESTRICTED`, `DEPARTMENT`, `COMPANY`).
- Maintains immutable snapshots in `knowledge_versions` on every update.
- **Honesty note:** Search uses deterministic **lexical keyword/term-frequency relevance ranking** — no vector embeddings or semantic search are claimed.
- Detects conflicting entries sharing a `topicKey` with opposing polarity or diverging content.
- Supports `expiresAt` and `reviewDueAt` governance flags without deleting history.

### 7. Management Intelligence & Independent Review (`ManagementIntelligenceEngine`)
- Compiles real Room-grounded department reports and company operational summaries (active tasks, blocked/review counts, resource double-booking conflicts, provider health warnings, knowledge conflicts, AI execution origin breakdown).
- Enforces independent peer/manager review (`REVIEW -> REVISION -> IN_PROGRESS -> REVIEW -> COMPLETED`) while forbidding self-verification and preventing peer review from bypassing Owner approval gates.
- Preserves the M2.1 `TaskStateMachine` invariant: `APPROVED_PENDING_EXECUTION -> COMPLETED` remains **strictly forbidden**.

### 8. AI Routing Policy (`ModelRouter`)
- Honors `DepartmentModelPolicyEntity` (`preferredModelId`, `allowRemoteLlm`).
- When `LOCAL_GGUF` is configured without an attached `LocalInferenceRuntime`/`LocalModelManager`, resolves honestly to `DETERMINISTIC_OFFLINE`.

### 9. Godot Bridge Synchronization (`GodotBridgeContract`, `OfficeStateMapper`)
- Added M9 `OfficeEventType` entries: `TEAM_FORMED`, `DISCUSSION_STARTED`, `DISCUSSION_ROUND_COMPLETED`, `DISCUSSION_CONSENSUS_REACHED`, `DISCUSSION_ESCALATED`, `REVIEW_REQUESTED`, `REVISION_REQUESTED`, `AGENT_BLOCKED`, `AGENT_ASSISTANCE_REQUESTED`, `KNOWLEDGE_SHARED`.
- Added avatar telemetry fields: `activeDiscussionId`, `isBlocked`, `isManagerSupervising`, `workloadCount`.
- Mapped `BLOCKED`/`ESCALATED` → `WAITING` ("Blocked — waiting for assistance"), `REVIEW` → `READING`, `REVISION` → `TYPING`.

### 10. Owner Office UI (`OwnerOfficeScreen`, `SardenaViewModel`, `SardenaApp`)
- Added Blocked / Review / Discussions / Teams metric cards.
- Added `Operational Intelligence` panel with live Audit Now trigger, AI origin breakdown, warnings, resource conflicts, and per-department pause/resume controls.
- Added Multi-Agent Discussions panel (`Run Next Round`, `Open Thread`), Active Collaboration Teams panel (`Dissolve`), and `Collaboration Guardrails` editor (`owner_save_limits_button`).

---

## Testing
- `M9MigrationAndBackupTest` — Room `MIGRATION_5_6` non-destructive upgrade and AES-256-GCM backup schema v7 round-trip + v6 legacy compatibility.
- `M9CommunicationAndDiscussionTest` — Direct/cross-department messaging, membership security, injection audit, teams, multi-round consensus, minority preservation, max-round/token/queue limits, Emergency Stop.
- `M9WorkforceAndOrchestrationTest` — Explicit manager lookup, reporting & task dependency cycle prevention, workload balancing, retirement reassignment, M2.1 + M9 `TaskStateMachine` rules, independent review loops.
- `M9KnowledgeAiAndGodotTest` — Access boundaries, knowledge versioning, conflict/expiration detection, `DepartmentModelPolicyEntity`, honest GGUF classification, Godot M9 mapping, operational summaries.

---

## Known Limitations (Honest Disclosure)
- **No semantic vector embeddings**: Knowledge search uses deterministic lexical keyword ranking.
- **Native local LLM runtime not bundled**: `libsardena_llama.so` (NDK/CMake/`llama.cpp`) and GGUF model files are not bundled in this container build; `LOCAL_GGUF` falls back honestly to `DETERMINISTIC_OFFLINE` when unattached.
- **Godot 4.8 AAR not exported in this container**: `app/libs/sardena_hq.aar` and `app/src/main/assets/sardena_hq_exported.marker` require Godot 4.8 CLI + export templates (typically produced in CI). Native Compose fallback remains active.
- **`OfficeStateMapper.buildSnapshot`**: `activeDiscussionId` is serialized in the snapshot contract, but callers do not yet pass active `discussions` directly into `buildSnapshot(...)` to populate it per avatar.
- **No Git repository / CI / emulator in this container**: No branch, commit SHA, PR URL, or on-device/emulator test run was produced here.
