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
