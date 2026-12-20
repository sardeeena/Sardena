# M5 Communications — implementation notes

## Implemented in the current M5 branch

- Room schema version 5.
- Non-destructive migration 4→5.
- Conversation membership is normalized into `conversation_members`, keyed by conversation and participant.
- Migration backfills participant IDs from the legacy conversation CSV.
- Message reactions are stored in `message_reactions`, keyed by message, participant and reaction to prevent duplicates.
- Messages support reply references, edit timestamps, soft-delete timestamps, pin state and mentioned participant IDs.
- Owner can create group conversations and scoped department, project and task discussion channels through `ConversationMembershipManager`.
- Owner can rename managed conversations, add/remove participants, and inspect membership through the Messages participant dialog.
- Owner can add/remove participants, mark a conversation read, mute it, react, edit/delete their own messages and pin/unpin messages.
- Direct employee conversations receive normalized Owner/employee membership without resetting existing member preferences.
- Group delivery is explicit: only active members named using `@Employee Name` or `@employee-id` are routed to the existing agent response pipeline, and only when the employee has `MSG_SEND`.
- Group message persistence and membership changes use Room transactions.
- The composer includes an explicit employee mention picker; routing still targets only selected active members.
- Employee replies are persisted only after the existing AI provider pipeline returns; provider failures remain visible as failure messages.
- Employee message receipt/sent events are emitted to the existing read-only office bridge.
- Owner receives in-app and Android system notifications for unmuted employee replies. Android 13+ permission is requested only after the Owner taps Enable alerts; notification taps deep-link into the relevant conversation.
- Android Storage Access Framework attachments are copied into private app storage; allowed types are PDF, common images, plain text/CSV and Office Open XML documents. Each file is limited to 20 MB and validated by MIME type, file signature and SHA-256 before opening.
- Attachment metadata and bytes are included in the encrypted .sardena backup; restore validates checksums and writes fresh files into the private app sandbox.
- Meetings create dedicated participant channels containing the invitation and agenda. The Owner can enter a summary when ending the meeting; the summary is posted into that channel. Meeting messages can use explicit member mentions.
- Department, project and task screens provide direct links to their scoped discussion channels.
- Owner can initiate a two-agent collaboration in a shared channel. The initiating employee generates a provider-backed handoff, then the selected colleague generates a separate response; both are persisted and threaded. Both agents must be active members with MSG_SEND, and Emergency Stop blocks the workflow.
- Encrypted backup schema v5 exports membership, reactions, message metadata and attachment bytes. Legacy v1–v4 restores reconstruct membership from the old participant CSV.

## Security boundaries

- The Owner is the only actor allowed to create group/scoped channels or change membership through this manager.
- Employee recipients must be active, belong to the current company, be active members of the conversation and possess `MSG_SEND`.
- Messages remain untrusted input. Chat routing does not bypass the CEO planner, task state machine, approval gate or execution capability checks.
- The Godot bridge remains read-only with respect to Room and execution state.

## Remaining validation and polish

- Conversation archive/unarchive and mute preference controls need a complete owner-facing UI.
- Rich reaction summaries and full-history search need more UI polish.
- Meeting scheduling remains initiated by the existing meeting command flow; a dedicated calendar/planning interface is outside this M5 slice.
- Expand migration/backup fixtures for large attachment sets and interrupted restore recovery.
- Run the final CI suite, inspect the generated APK and test on a physical Android device, including Android 13+ notification permission and external attachment viewers.

The PR remains unmerged until automated verification passes. Physical-device testing cannot be claimed from CI.