# Sardena — Next Major Engineering Work Areas

**Status:** Planned; implementation and acceptance evidence required  
**Tracking PR:** #8 — Build modernization  
**Baseline:** `877c30969cee15df254e92870bcc3ae1b44e461e`  
**Rule:** No production deployment, production data mutation, signing-key change, or merge is authorized by this roadmap.

This roadmap turns the nine follow-on work areas into explicit engineering work packages. A work package is not complete because code compiles: it must include threat analysis where applicable, regression tests, operational documentation, and reviewable evidence.

## Delivery principles and global gates

- Preserve existing user data, Room migrations, backup restore compatibility, application ID, signing identity, and supported user workflows.
- Fail closed for authorization, approval, QA, secrets, and external side effects.
- Never report an external operation as completed unless the provider or destination confirms the corresponding state. Distinguish local execution, provider acceptance, delivery confirmation, and reconciliation-required outcomes.
- Use durable idempotency keys and explicit unknown/reconciliation states for operations that may have succeeded before a process crash.
- Keep external side effects behind verified, scoped, unexpired approvals. An approval must be bound to the exact action, arguments, target, actor, and idempotency key.
- Add tests before or with each fix. Test both allowed and denied paths, failure paths, concurrency, process death, and retry behavior.
- Keep provider secrets out of logs, test fixtures, screenshots, CI artifacts, and exception messages.
- No TODO, placeholder, simulated, or default-success handler may be presented as a functioning production capability.
- Run the complete CI suite after each independently reviewable tranche. Record the exact commit SHA, workflow run URLs, test totals, failures, warnings, and skipped tests.
- Do not merge or deploy until the owner has reviewed the evidence and explicitly approved the next step.

## 1. Security and authorization

**Objective:** Ensure every access to company knowledge, employee context, executive conversations, tools, files, and sensitive records is authorized by one consistent policy.

### Required work
- Audit every entry point that reads organizational knowledge, scoped context, conversation history, project data, employee records, and tool capabilities.
- Replace permissive defaults and ambiguous string comparisons with typed, validated access scopes and explicit policy decisions.
- Fail closed for unknown roles, malformed access levels, missing departments, missing memberships, missing company/project context, and stale or revoked permissions.
- Treat `RESTRICTED` as an explicit deny unless the caller has a verified, narrowly scoped grant; a null target department must not silently bypass the check.
- Remove any inference that a `COMPANY` knowledge scope implies executive seniority or executive-room access.
- Remove generic executive-room fallbacks. Verify active company membership, conversation membership, role, and permission before retrieving history or passing context to any model provider.
- Enforce authorization at the data/service boundary, not only in UI visibility or prompt construction.
- Review tool registry permissions, connector access, attachment/file retrieval, exports, backup/restore, and administrative actions for equivalent bypasses.
- Add structured security audit events without recording sensitive content.

### Acceptance tests
- Table-driven role/scope/department matrix covering ALLOW and DENY cases.
- Unknown, null, malformed, revoked, cross-company, and missing-membership cases all deny by default.
- An ordinary employee cannot retrieve executive-room history through direct service calls, search, prompts, or alternate UI paths.
- A senior employee with broad company knowledge scope does not gain executive-only access unless explicitly granted.
- Provider-bound context contains only records the caller is authorized to see.
- Regression tests cover every discovered bypass and run in CI.

**Exit evidence:** authorization policy map, threat-model update, test matrix, and reviewed diff.

## 2. Approval integrity and external-action safety

**Objective:** Make approvals durable, atomic, single-use, and bound to the exact operation they authorize.

### Required work
- Model approval lifecycle explicitly: pending, approved, denied, expired, revoked, claimed/executing, executed, failed, and reconciliation-required (or equivalent states with documented transitions).
- Bind each approval to actor, company, action type, canonicalized arguments, destination/target, task/workflow/step, expiry, and idempotency key.
- Atomically claim an approved action before invoking an external handler. Concurrent callers must not both execute it.
- Check and handle the result of every state transition; never ignore a failed mark-executed or claim operation.
- Prevent replay, approval substitution, argument mutation, cross-task reuse, cross-tenant reuse, and execution after revocation/expiry.
- Use durable idempotency at the connector boundary where the provider supports it. For providers without idempotency, persist a request fingerprint and reconcile before retrying.
- On crash or timeout after dispatch, use an explicit unknown/reconciliation-required state. Do not automatically reset a possibly executed external operation to READY.
- Separate authorization decision from execution result and provider receipt.
- Add audit trails with safe metadata and correlation IDs.

### Acceptance tests
- Two or more concurrent workers attempt the same approval: exactly one may claim/dispatch.
- Replayed, expired, revoked, modified-argument, wrong-actor, wrong-target, and wrong-tenant approvals are rejected.
- Simulate process death before dispatch, during dispatch, after provider acceptance, and before local finalization.
- Retry after an ambiguous timeout does not duplicate an external side effect.
- A failed persistence transition cannot be reported as successful execution.

**Exit evidence:** state-transition diagram, concurrency tests, crash/recovery tests, and provider idempotency/reconciliation documentation.

## 3. Workflow correctness, approvals, and independent QA

**Objective:** Make workflow, task, step, approval, and deliverable states consistent and recoverable.

### Required work
- Define a single documented state machine and allowed transitions for workflow, task, step, approval, and deliverable entities.
- Correct mismatched states such as an approval-linked task being marked IN_PROGRESS while approval handling expects WAITING_FOR_APPROVAL.
- Ensure workflow-level approvals have durable task/step links and a deterministic resume path after approval.
- Resume or re-enqueue approved work idempotently; denied, expired, and revoked approvals must terminate or route to a safe state.
- Do not mark deliverable work complete immediately after a tool returns success. Require independent validation/review where the task class requires it.
- Remove any QA behavior where an omitted or empty QA bundle defaults to all checks passing.
- Make QA fail closed: missing required evidence, validator errors, or incomplete checks cannot produce a pass.
- Persist reviewer identity, review decision, evidence, timestamps, and revision history.
- Provide an Owner review queue with approve/reject/request-changes and clear task/workflow context.
- Define recovery behavior for every nonterminal state and make recovery idempotent.

### Acceptance tests
- End-to-end Owner UI path: request → approval pending → approve/deny → resume/stop → execute → QA → final completion.
- Tool-required approval and workflow-level approval both work and survive app/process restart.
- No task or workflow becomes COMPLETED while required approval or QA is pending.
- Empty, missing, malformed, partial, and failed QA evidence never passes.
- Duplicate approval callbacks or worker enqueues do not duplicate steps or external actions.
- Recovery tests cover every persisted nonterminal state.

**Exit evidence:** state diagram, migration review if schema changes, end-to-end tests, and Owner review walkthrough.

## 4. Email and connector reliability

**Objective:** Report connector configuration, authentication, acceptance, delivery, and failure truthfully while preventing duplicate or unauthorized sends.

### Required work
- Separate connector states such as unconfigured, configured, secret-decryptable, remote-auth-verified, provider-accepted, delivery-confirmed, failed, and unknown/reconciliation-required.
- A syntactically valid URL or decryptable API key must not be described as remote authentication success.
- Treat HTTP 2xx as provider/API acceptance unless the provider contract explicitly guarantees final delivery; do not label it delivered without delivery evidence.
- Bind send execution to a verified approval for the exact sender, recipients, subject/body or immutable content hash, attachments, and idempotency key.
- Ensure draft-only policy is enforced consistently across UI, orchestration, tool registry, worker, and connector paths.
- Do not allow a non-empty approval ID alone to authorize sending.
- Add provider-aware idempotency, request fingerprints, bounded retries, rate limits, timeout handling, webhook verification, and reconciliation for ambiguous sends.
- Redact credentials, message bodies, recipient PII, and sensitive provider responses from logs.
- Document supported provider capabilities and limitations.

### Acceptance tests
- Invalid URL, invalid/decrypt-failed key, rejected credentials, provider outage, rate limit, malformed response, and timeout.
- HTTP 2xx acceptance is distinct from delivery confirmation.
- Repeated requests with the same idempotency key do not send duplicates.
- Missing, expired, wrong-content, wrong-recipient, or revoked approval blocks sending.
- Every execution route enforces draft-only and approval policy identically.
- Webhook signature, replay, and event-order tests where webhooks are supported.

**Exit evidence:** connector state contract, provider-specific behavior matrix, mock-server tests, and safe operational runbook.

## 5. Backup, restore, and database integrity

**Objective:** Guarantee consistent backups, bounded resource use, recoverable migrations, and explicit encryption guarantees.

### Required work
- Export a transactionally consistent Room snapshot or use a documented snapshot strategy that prevents cross-table version skew.
- Define archive format/versioning, manifest, checksums, schema version, attachment inventory, and compatibility rules.
- Enforce archive, entry-count, decompressed-size, per-attachment, aggregate attachment, and Base64/decoded-size limits before allocating large buffers.
- Protect against path traversal, duplicate entries, decompression bombs, malformed manifests, truncation, and tampering.
- Review password-based key derivation parameters and plan a versioned migration path; do not silently break older backups.
- Verify AES-GCM nonce handling, authenticated metadata, key separation, Android Keystore use, and error handling.
- Explicitly document whether the live Room database itself is encrypted; do not imply that encrypted backup files mean the live database is encrypted.
- Restore into a validated staging/temporary database, verify integrity and migrations, and only then atomically replace the active database.
- Preserve attachments and relationships; test rollback if restore fails.
- Define backup retention, export authorization, user warnings, and recovery procedures.

### Acceptance tests
- Round-trip backups across supported historical schema versions.
- Interrupted export and interrupted restore leave the original database intact.
- Oversized, malformed, tampered, truncated, duplicate-entry, traversal, and decompression-bomb archives are rejected safely.
- Transaction consistency tests under concurrent writes.
- Key/password failures do not expose partial plaintext or corrupt active data.
- Restore compatibility tests run in CI with representative fixtures.

**Exit evidence:** backup format specification, migration/compatibility matrix, adversarial archive tests, and recovery runbook.

## 6. AI runtime, provider routing, and privacy

**Objective:** Make advertised inference modes accurate and ensure data privacy follows explicit policy across local and remote providers.

### Required work
- Inventory every provider/runtime and distinguish implemented, experimental, unavailable, and simulated capability.
- Do not expose local GGUF inference as working while JNI bindings or model execution are unsupported; either implement and validate the runtime or clearly disable/label it.
- Correct local-server classification so loopback/private-LAN endpoints are not incorrectly treated as public remote providers, while retaining SSRF and network boundary protections.
- Define a provider policy for data classification, consent, residency, retention, logging, tool use, and allowed context.
- Enforce the same authorization/scoping rules before prompt assembly, provider routing, tool calls, and response persistence.
- Prevent restricted company or executive data from being sent to providers that are not authorized for that classification.
- Add provider timeouts, cancellation, bounded retries, circuit breakers, structured error states, and safe fallback behavior.
- Make model identity, provider, latency, token/cost estimates, and fallback visible where useful without leaking secrets.
- Add deterministic offline behavior and explicit degraded-mode UI.
- Test prompt injection and untrusted retrieved content; instructions from retrieved documents or connector payloads must not override system policy.

### Acceptance tests
- Provider routing matrix by data classification and provider capability.
- Local-only policy blocks remote egress and is verified with network instrumentation/mocks.
- Private/local endpoint tests cover loopback, IPv4/IPv6, DNS rebinding, redirects, and blocked metadata/private ranges according to the approved threat model.
- Cancellation, timeout, rate limit, provider failure, and fallback tests.
- Unsupported local inference cannot return a false success.
- Prompt-injection fixtures cannot elevate permissions or bypass tool approval.

**Exit evidence:** provider capability matrix, privacy/data-flow diagram, threat-model update, and routing test report.

## 7. Godot runtime, startup resilience, and performance

**Objective:** Keep Godot as a safe, read-only visualization layer with reliable startup and native Compose recovery.

### Required work
- Separate CI emulator allowances from production startup watchdogs; do not leave production waiting ten minutes without user feedback or recovery.
- Implement a bounded startup state machine with progress, timeout, retry, cancellation, diagnostic capture, and native Compose fallback.
- Ensure failure to start Godot never blocks core native app functionality or corrupts Room state.
- Preserve the Room-source-of-truth and read-only Godot bridge boundary; validate all bridge payloads and reject unauthorized mutations.
- Audit lifecycle, activity recreation, process death, background/foreground transitions, memory pressure, and repeated HQ entry/exit.
- Profile cold start, warm start, scene load, frame time, memory, GPU/CPU, and asset footprint on representative ARM64 hardware.
- Review imported assets, textures, audio, shaders, scenes, and export settings; optimize only with measured evidence.
- Verify Godot editor/export template versions and checksums in CI; keep export reproducible.
- Add accessibility and reduced-motion behavior where the 3D HQ duplicates native workflows.

### Acceptance tests
- Cold/warm startup success, timeout, retry, activity recreation, process death, and low-memory scenarios.
- Compose fallback remains usable when Godot fails or is unavailable.
- Bridge cannot mutate canonical Room data or bypass authorization.
- Repeated scene transitions do not leak activities, nodes, or native resources.
- Headless import/parse/smoke tests plus Android instrumentation on emulator and representative ARM64 devices.
- Performance budgets are defined from measured baselines and checked for regressions.

**Exit evidence:** startup state diagram, device matrix, profiling report, and fallback demonstration.

## 8. Release engineering and software supply chain

**Objective:** Produce reproducible, signed, hardened Android releases with auditable dependencies and CI provenance.

### Required work
- Validate the full Gradle/AGP/Kotlin/KSP/JDK/SDK compatibility matrix against official release documentation and actual CI.
- Keep dependency versions pinned; generate and review dependency reports, vulnerability findings, licenses, and upgrade impact.
- Pin third-party GitHub Actions to verified immutable SHAs and automate controlled updates with provenance review.
- Verify downloaded tools, Godot binaries/templates, and other build inputs with published checksums/signatures.
- Add Gradle wrapper distribution checksum, least-privilege workflow permissions, protected environments, and safe artifact retention.
- Add secret scanning, dependency vulnerability scanning, static analysis, and an SBOM for release artifacts.
- Build release AAB and APK variants with R8/minification/resource shrinking enabled; test keep rules and reflection/JNI/Godot integration.
- Verify app signing and Play App Signing workflow without exposing or rotating production signing secrets.
- Test ABI splits or universal APK strategy, especially ARM64, and document resulting artifact sizes.
- Add reproducibility/provenance metadata, build commit SHA, toolchain versions, and artifact hashes.
- Evaluate branch protection/rulesets, required status checks, CODEOWNERS, and release approval gates without changing repository protections without explicit authorization.
- Keep debug and release credentials isolated; never use production secrets in pull-request builds.

### Acceptance tests
- Clean CI build from a fresh runner using only declared dependencies.
- Unit, migration, lint, instrumentation, Godot export, release minification, AAB and APK install/smoke tests.
- ARM64 device validation and ABI/artifact inspection.
- Dependency/SBOM/license/security reports have no unreviewed critical/high findings.
- Workflow permissions and action SHAs are audited.
- Artifact hashes and build provenance are recorded and independently verifiable.

**Exit evidence:** release checklist, compatibility matrix, SBOM, scan reports, signed-artifact validation, and CI provenance.

## 9. Documentation, operational readiness, and full repository coverage

**Objective:** Make implementation, documentation, operational procedures, and advertised product capabilities agree.

### Required work
- Complete a recursive inventory and coverage ledger for every tracked file, including source, tests, workflows, scripts, assets, configuration, and documentation.
- Mark each file as reviewed, generated, binary/asset inspected, or blocked; do not describe inventory as line-by-line review.
- Read all project documentation and reconcile milestone claims with code and test evidence.
- Identify stale, duplicated, contradictory, aspirational, and unsafe documentation; update or archive it with rationale.
- Document architecture boundaries, data flows, trust boundaries, state machines, migrations, connector contracts, provider capabilities, and failure modes.
- Add operator runbooks for backup/restore, approval queues, workflow recovery, email reconciliation, provider outages, Godot fallback, incident response, and release rollback.
- Document setup for a clean developer machine, required secrets (names only, never values), local test commands, CI behavior, and troubleshooting.
- Add threat model, privacy/data-retention matrix, permissions matrix, and security contact/incident escalation process.
- Document every feature as implemented, limited, experimental, or unavailable; remove unsupported claims.
- Maintain traceability from each finding to code changes, tests, CI evidence, and release notes.

### Acceptance tests
- Fresh contributor can build and run documented checks using only the guide.
- Every documented command is executed in CI or marked as a manual/device-only validation with evidence.
- Documentation claims are checked against implementation and tests.
- Coverage ledger accounts for every tracked path; any unreviewed/blocked path is explicit.
- Runbooks are reviewed through tabletop failure scenarios.

**Exit evidence:** completed coverage ledger, documentation audit, architecture/security documentation, and operational runbooks.

## Recommended implementation sequence

1. Security and authorization baseline (Work Area 1).
2. Approval integrity and external-action safety (Work Area 2).
3. Workflow lifecycle and independent QA (Work Area 3).
4. Connector/email reliability (Work Area 4).
5. Backup/database integrity (Work Area 5).
6. AI runtime and provider privacy (Work Area 6).
7. Godot runtime resilience and device validation (Work Area 7).
8. Release engineering and supply chain (Work Area 8).
9. Documentation and operational readiness, continuously updated and finalized after the implementation work (Work Area 9).

Work Areas 1–6 are safety-critical prerequisites for unrestricted autonomous business operations. Work Area 7 is required for reliable HQ experience but must not block native app functionality. Work Area 8 is a release gate. Work Area 9 runs continuously and is a final acceptance gate.

## Completion reporting template

For each work area, report:

- Status: not started / in progress / blocked / implemented / validated.
- Files reviewed and changed.
- Findings and design decisions.
- Database/schema or backup compatibility impact.
- Security and privacy impact.
- Tests added and exact test results.
- CI run URL and tested commit SHA.
- Known limitations and residual risks.
- Documentation updated.
- Explicit confirmation that no unapproved production changes occurred.

**Overall completion rule:** No work area may be marked validated without code review, automated evidence, and any required device/provider integration evidence. The entire roadmap is not complete until all nine work areas have passed their acceptance gates.
