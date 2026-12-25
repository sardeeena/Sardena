# Authorization and scoped-context remediation

## Scope

This change set implements the first authorization and private-context isolation gate from `NEXT_MAJOR_WORK_AREAS.md`. It is intentionally limited to local authorization/context construction and does not change production services, credentials, signing, or deployment configuration.

## Implemented

- `CapabilityGuard.checkDepartmentAccess` now denies unknown access levels and unscoped `DEPARTMENT` records. Permission strings are parsed as exact CSV grants.
- `knowledgeScope=COMPANY` no longer elevates an employee to executive access.
- Company-memory retrieval is filtered by company ID and passes through the same access-level guard in both knowledge search and model context construction.
- Department memory is filtered by company and department; cross-department reads are limited to Owner/C-level context.
- Employee memory is filtered by both company and employee identity.
- Knowledge search and context construction re-read the employee record and use persisted grants for authorization, rather than trusting stale caller-supplied snapshots.
- Project context requires same-company ownership, project membership, or an assigned task in that project.
- Conversation context requires same-company membership. An explicit inactive membership overrides legacy participant CSV data. Deleted messages and messages addressed to other participants are excluded.
- Projectless task execution and dependent-task handoffs no longer fall back to the shared executive room.

## Regression coverage added

The new Robolectric test exercises:
- privilege escalation through `knowledgeScope=COMPANY`;
- `EXECUTIVE`, `RESTRICTED`, and unknown access-level isolation;
- foreign-company company and department memory;
- private executive-room history for a non-member;
- missing department scope and unknown access-level denials.

## Remaining work / boundaries

This is not a claim that all authorization paths in Sardena are complete. The next review must continue through every conversation read/write surface, CEO planning and discussion context, project/document/deliverable access, connector/tool execution boundaries, and owner-session authorization. UI visibility is not an authorization boundary. Those paths require dedicated negative tests before this roadmap area can be marked complete.

## Validation status

- Source changes are committed on `security/authorization-isolation`.
- GitHub Actions validation is pending; no local Android SDK/emulator was available in this session.
- Physical-device and real-provider tests remain outstanding.


## Follow-up tranche: conversation recipient isolation

A second review of the inter-agent messaging boundary found that the authorized message reader returned every message in a conversation to every active member, even when a message's `recipientId` targeted a different participant. The sender API also accepted a non-member recipient identifier.

Implemented on this branch:
- Employee message reads now require an existing conversation in the active company, an active same-company employee, and active conversation membership.
- Employee message reads return only broadcast messages, messages addressed to that employee, or messages sent by that employee.
- The Owner observer can still review all messages in a conversation belonging to the active company.
- Message sends reject recipients other than `ALL` or an active conversation member.
- Replies cannot target a message addressed exclusively to another participant.
- Message attachments must resolve to an existing deliverable belonging to the conversation's company.
- Added regression coverage for recipient isolation, Owner observer access, and rejection of a non-member recipient.

Validation:
- This tranche is committed on the same security branch.
- Godot validation and Android CI are running for the latest head; results are not yet final.
- The raw DAO/UI observation paths (including flows that expose messages without a requester identity) remain under review. This remediation must not be treated as proof that every UI read surface is now authorization-safe.
## Follow-up tranche: Owner-session data boundary

A review of `SardenaViewModel` found that sensitive Room/operations flows were subscribed during ViewModel initialization, before the Owner authentication gate resolved. Those subscriptions continued while the UI displayed the Lock Screen, and sensitive state remained in memory after the session was locked.

Implemented on this branch:
- Added an `ownerScoped` flow boundary that starts Owner data subscriptions only while `AuthGateState.Unlocked` is active and cancels them when the session is locked, onboarding is required, or authentication is loading.
- Applied the boundary to company, workforce, project/task, conversation/message, meeting, deliverable, memory, AI registry, governance, workflow, approval, audit, and operational status streams.
- Applied the same boundary to message search/observation, unread counts, task execution observation, collaboration limits, and the Godot office snapshot/resynchronization path.
- Clear sensitive Owner UI state and buffered office events when the session leaves the unlocked state.
- Credential-health and connector-health refreshes now wait for an unlocked Owner session and run within the same session-scoped flow.

Regression/test note:
- The recipient-isolation fixture was corrected to use Sardena's canonical `CompanySeeder.OWNER_ID` and to model a private message sent by a third conversation member. The sender is intentionally allowed to retain visibility of their own sent message.
- Android CI must pass on the latest branch head before this change is considered validated.

Remaining boundary:
- This protects the Owner ViewModel/UI subscription lifecycle; it does not replace authorization inside orchestrator entry points, background workers, direct DAO callers, or file APIs. Those remain separate audit items and must not rely solely on UI visibility.

## Follow-up tranche: CEO Owner identity and background task company scope

A review of CEO planning and WorkManager execution found two caller-controlled boundaries that needed service-side checks.

Implemented:
- CEO request handling now resolves the canonical Owner from the persisted employee record and requires that record to be active, have OWNER seniority, and belong to the active company.
- Caller-supplied Owner IDs and display names are not trusted for message authorship or CEO reply routing; persisted Owner identity is used.
- New CEO conversations receive normalized Owner/CEO membership records. Existing CEO conversations are rejected if their company/type is wrong or either required participant is not an active member.
- Task execution now rejects tasks outside the active company before orchestration begins.
- The internal execution path independently verifies task company, assignee company/status, and department company before claiming/executing work. This protects both foreground calls and WorkManager callers that reach the same engine boundary.
- Added regression tests for forged CEO Owner identity, inactive Owner rejection, and cross-company task execution.

Still under review:
- Deliverable file operations remain a separate boundary: the file manager currently accepts entity objects without an actor/company authorization contract. This needs a coordinated API change across backup, orchestration, validation, and UI call sites; a UI-only check would be insufficient.
- Direct DAO observation and mutation entry points, CEO plan execution, workflow execution, approval execution, and other public orchestrator methods still require independent caller/actor and company-scope review.
- Background workers are system principals, but their task/workflow identifiers must continue to be validated by the service entry points, not trusted merely because WorkManager supplied them.

Validation:
- Android CI and Godot validation are pending for the latest branch head. The earlier commit 5976bbc5cdfaf948b0c46e6be4ad2bda1ad7682a passed both workflows, but that does not validate these newest changes.
- No local Android SDK/emulator or physical device test is claimed.

## CEO plan execution preflight

A further pass over the public execute-plan entry point found that a plan ID could be loaded without first proving that the plan belonged to the active company. The preflight now:
- rejects plans outside the active company;
- requires the CEO to be an active member of that company;
- verifies every step belongs to the selected plan;
- verifies each target department and assignee belongs to the same company and that the assignee is not archived/suspended; and
- re-runs CapabilityGuard against each proposed assignee, department, required tool grant, and approval requirement before creating the project or tasks.

A regression test rejects cross-company CEO plan execution. Latest-head CI must pass before this tranche is considered validated.

## Workflow execution and lifecycle authorization

A direct review of the WorkManager workflow entry point found that a workflow ID was loaded and executed without comparing its company to the active company. The engine now:
- rejects workflow execution unless the workflow belongs to the active company;
- verifies every loaded step is linked to the workflow being executed;
- rechecks company scope during each execution loop, so a changed or inconsistent workflow cannot continue;
- validates each step's department belongs to the workflow company;
- validates the selected assignee belongs to the same company and the step's department, and is not suspended/archived; and
- scopes pause, resume, cancel, and retry operations to the active company.

Added a regression test proving that a workflow belonging to another company is rejected without changing its READY state.

## Deliverable file boundary remediation

The initial file-manager boundary has now been changed:
- The application injects Room into the file manager.
- Read, preview, and share APIs accept a deliverable ID plus actor/company scope, then resolve the authoritative Room row before touching the file.
- Owner access verifies the canonical Owner ID against the persisted employee record, active company, seniority, and account status.
- Conversation attachment import verifies same-company conversation ownership and active membership.
- File reads resolve a sanitized filename inside the private deliverables directory and verify stored size and SHA-256; caller-supplied `filePath` is no longer used by these read APIs.
- Backup export now resolves attachment bytes by persisted deliverable ID and active company.
- Orchestration/workflow deliverable validation now resolves the persisted Room row and reads the verified managed file; the validator accepts bytes rather than opening an arbitrary entity-supplied path.
- Regression coverage checks that non-Owner actors, unknown IDs, and foreign-company requests cannot read files, and validates stored PDF/XLSX artifacts through the managed path.

Remaining work:
- Review backup restore as a complete transaction, including archive company identity, attachment metadata, and failure rollback.
- Review every file-manager writer and every DAO/file deletion path for authorization and orphan cleanup.
- Confirm the new Android CI run passes; no local Android SDK/emulator or physical-device run is claimed.

## Approval-policy authorization boundary

Approval APIs previously accepted a caller-provided company ID and requester ID without independently resolving either. The policy engine now:
- requires action evaluation's actor and company to match the active company;
- resolves the requester from Room and requires an active employee in the active company before creating an approval request;
- verifies any linked task exists and belongs to that company;
- refuses execution-binding verification when the expected company is not the active company; and
- refuses to mark an approval executed when its persisted company differs from the active company.

Regression coverage now checks that both a foreign-company approval request and a forged cross-company requester are rejected. Existing approval fixtures were updated to include a persisted requester record.
