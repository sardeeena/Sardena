# Sardena OPS — Milestone 10: Autonomous Operations, Workflow Execution & Business Delivery

## Overview
M10 connects Sardena OPS's M1–M9 foundations into a persistent, governed autonomous operations system using Room SQLite, WorkManager, OkHttp/ModelRouter, strict RFC 8259 approval integrity, real local deliverable tooling, independent deliverable QA, gated organizational learning, and live Godot/Compose operational sync.

## Database Migration & Backup
- **Room Schema**: Upgraded `SardenaDatabase` from **v6 → v7** with forward-only, non-destructive `MIGRATION_6_7`.
- **New Tables (7)**:
  - `workflows`
  - `workflow_steps`
  - `tool_executions`
  - `approval_policies`
  - `workflow_templates`
  - `deliverable_reviews`
  - `learning_records`
- **Backup Format**: Upgraded `BackupManager` to encrypted **v8**, exporting and transactionally restoring (`db.withTransaction`) all 7 M10 tables while remaining backward compatible with legacy v1–v7 archives.

## Architecture (`com.example.engine.operations`)
- `WorkflowStateMachine`: Finite state machine (`DRAFT`, `READY`, `RUNNING`, `WAITING`, `PAUSED`, `BLOCKED`, `REVIEW`, `COMPLETED`, `FAILED`, `CANCELLED`), cycle/duplicate-key DAG validation, mandatory-step completion guard, and deterministic conditions (`ALWAYS`, `STEP_PASSED:<key>`, `HAS_DELIVERABLE:<key>`, `STEP_FAILED:<key>`).
- `ApprovalPolicyEngine`: Persistent policy rules (`READ_INTERNAL`, `CREATE_INTERNAL_DOC`, `MODIFY_RECORD`, `EXTERNAL_COMM`, `FINANCIAL_TX`, `DELETE_RECORD`, `SECURITY_CHANGE`, `ADMIN_CHANGE`), Owner-only gating, RFC 8259 canonical hash binding, expiration, and replay protection.
- `ToolRegistryAndExecutor`: Permission-gated, timeout-bounded, secret-redacting tool registry with full `tool_executions` audit trail:
  - Real local tools: `knowledge.search`, `document.create`, `spreadsheet.create` (XLSX formula-injection neutralized), `pdf.create`, `task.create`, `message.send`, `workflow.status`.
  - Honest external connectors (`external.email`, `external.publish`): Owner-approval gated and return `FAILED / EXTERNAL_CONNECTOR_UNAVAILABLE` rather than fabricating delivery.
- `WorkflowTemplates`: 3 customizable built-in blueprints containing zero fabricated business data (`MARKETING_CAMPAIGN`, `CUSTOMER_ONBOARDING`, `FINANCIAL_REPORTING`).
- `AutonomousWorkflowEngine`: Persistent workflow runner supporting sequential, parallel (`parallelGroup`), and conditional execution, atomic step claims, workload-balanced assignee resolution, Emergency Stop enforcement before every batch and step, pause/resume/cancel/retry, and process-death recovery (`recoverInterruptedWorkflows`).
- `QualityAndLearningService`: Independent 7-check deliverable QA review (forbids self-approval, preserves minority opinions, routes `REVISION_REQUIRED`/`REJECTED` back to actionable states) and gated learning promotion (`PENDING_REVIEW` until approved by Owner/C-level executive).
- `OperationsMetricsService`: Real persisted KPIs and advisory bottleneck recommendations computed directly from Room tables.

## Background Execution & UI
- `WorkflowExecutionWorker` in `SardenaWorkers.kt` and `enqueueWorkflow` / `cancelWorkflow` in `SardenaWorkScheduler.kt`; startup `RecoveryWorker` recovers interrupted workflows and re-enqueues `READY` ones.
- `AutomationWorker` executes the seeded automation types against active-company Room records: `DAILY_BRIEFING` writes a daily task/project/approval snapshot; `DEADLINE_CHECK` creates task/project deadline and overdue notifications; `APPROVAL_REMINDER` creates interval-bucketed reminders for pending approvals; `RECURRING_REPORT` creates a weekly budget snapshot from persisted allocations/spend. Notifications use deterministic IDs and `INSERT IGNORE` so WorkManager retries do not duplicate alerts or reset read state. Reports explicitly describe recorded values and do not invent missing expenses or forecasts. Unknown automation types are warning-audited and not claimed as executed.
- Godot wire protocol extended with `SELECT_WORKFLOW` and M10 lifecycle events (`WORKFLOW_CREATED`, `WORKFLOW_STARTED`, `WORKFLOW_STEP_COMPLETED`, `WORKFLOW_PAUSED`, `WORKFLOW_BLOCKED`, `WORKFLOW_COMPLETED`, `WORKFLOW_FAILED`, `TOOL_EXECUTED`, `DELIVERABLE_REVIEWED`).
- `OwnerOfficeScreen` now embeds the modular `OperationsCenterSection` (`ui/screens/OperationsCenterSection.kt`).

## Honest Environment Limitations
- **External SaaS Connectors**: Email/publishing APIs are not configured in this offline build and honestly report unavailable.
- **Godot Native Export**: Godot 4.x CLI/export templates and `app/libs/sardena_hq.aar` are unavailable in this container; the native Jetpack Compose HQ fallback remains active.
- **Android Emulator / Git**: No emulator, ADB, or `.git` remote exists in this container.
