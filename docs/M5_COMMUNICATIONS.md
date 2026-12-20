# M5 Communications and Autonomous Collaboration

## Communications

- Room schema v5 and non-destructive migration 4→5.
- Normalized conversation membership with legacy participant backfill.
- Direct/group conversations and scoped department, project, task and meeting channels.
- Participant management, rename, archive/mute and read/unread state.
- Replies, edit, soft delete, pin/unpin, reactions, employee mentions and explicit @employee routing.
- Full persisted-message search (up to 100 matches per query).
- SAF attachments in private app storage, allowlisted types, signature checks, SHA-256 and 20 MB per-file limit.
- Encrypted backup schema v6 includes validated attachment bytes (64 MB total cap), with legacy v1–v5 restore compatibility.
- Android notifications, Android 13+ permission opt-in, mute/archive suppression and deep links.
- Meeting invitation/agenda channels and Owner-entered summaries.

## Agent-to-agent collaboration

- Provider-backed two-agent handoff.
- Company-wide channels can include active employees with MSG_SEND.
- Team roundtable supports 2–24 active agents, with independent-review and cross-review rounds.
- Every response is provider-backed, persisted, attributed to the actual agent and threaded in the shared conversation.
- Emergency Stop is checked between agent calls; participants must be active same-company channel members with MSG_SEND.
- Provider failures stop the run and are not reported as completion.
- Completed tasks retain the Owner-initiated advisory peer-verification action; the original assignee is excluded and evidence/provenance is supplied to reviewers.
- Automatic dependency-blocker coordination now convenes the dependent/upstream assignees plus qualified cross-department peers in a task-scoped channel when a prerequisite fails. Agents produce evidence-based recovery suggestions. The workflow does not silently edit dependency edges, reassign work, or authorize external actions.
- Every validated task deliverable now passes an automatic independent QA gate before it can be marked COMPLETED or proceed to Owner approval. Two active same-company peers with MSG_SEND and an enabled LLM provider other than the built-in deterministic offline engine review the persisted deliverable in the task channel; the assignee is excluded. Deterministic offline templates are never treated as independent AI reviewers.
- The QA prompt requires an explicit final verdict. Only one unambiguous VERDICT: PASS from each reviewer permits completion. FAIL, INSUFFICIENT_EVIDENCE, missing/ambiguous verdicts, provider errors, insufficient reviewer capacity, or Emergency Stop fail closed.
- QA rejection moves the in-progress task to FAILED; missing reviewer capacity (including offline-only agents without two configured LLM peers) or Emergency Stop moves it to PAUSED. The Owner must configure qualified peer models or intervene; offline mode does not fabricate an AI QA pass. The outcome is recorded in the audit log and task discussion. Existing Owner approval remains a separate gate for sensitive actions.
- Strict verdict parsing is covered by local unit tests.

## Security boundaries

- The Owner is the only actor allowed to create group/scoped channels or change membership through ConversationMembershipManager.
- Automatic QA reviewers must be active employees in the same company, have MSG_SEND, and be different from the task assignee.
- Messages and deliverables are untrusted input. Agent collaboration cannot bypass CapabilityGuard, task state transitions, approval integrity or Owner authorization.
- Blocker recommendations do not automatically alter task dependencies, assignments or approvals.
- The Godot bridge remains read-only with respect to Room and execution state.
- Emergency Stop is re-checked before and after provider-backed QA and between collaboration calls.

## Verification and remaining device validation

Automated coverage now includes:
- Room migration and encrypted schema-v6 backup/restore, including conversation membership, reactions and attachment bytes.
- Attachment MIME/signature allowlisting, unsupported types, invalid signatures and the 20 MB per-file limit.
- Muted-conversation notification suppression and conversation state persistence.
- Strict verdict parsing, unanimous acceptance, explicit reviewer FAIL, missing verdict, provider timeout, Emergency Stop during review, offline-only reviewer rejection, and successful QA audit/completion.
- CI unit, migration and Robolectric Compose tests, Android Lint and Debug APK build (see the latest PR-head Actions run).

A physical Android device is still needed to verify OS-controlled behavior that Robolectric cannot prove: Android 13+ notification permission delivery, actual notification taps/deep-link navigation, third-party SAF document providers, external attachment viewers, and a clean-install encrypted backup restore. These are release/device acceptance checks, not missing source-code implementations.

Before production use, run provider-backed acceptance tests against the intended real model endpoints and measure latency/token cost under representative workloads. Automatic QA currently performs two independent reviewers over two collaboration rounds (four provider responses).