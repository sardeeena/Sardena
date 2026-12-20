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
- Owner receives an in-app notification for employee replies unless the conversation is muted.
- Encrypted backup schema v5 exports membership, reactions and new message metadata. Legacy v1–v4 restores reconstruct membership from the old participant CSV.

## Security boundaries

- The Owner is the only actor allowed to create group/scoped channels or change membership through this manager.
- Employee recipients must be active, belong to the current company, be active members of the conversation and possess `MSG_SEND`.
- Messages remain untrusted input. Chat routing does not bypass the CEO planner, task state machine, approval gate or execution capability checks.
- The Godot bridge remains read-only with respect to Room and execution state.

## Remaining M5 work

- Participant picker/management UI and conversation details.
- Department/project/task channel entry points in their respective screens.
- Full mention picker and rich mention rendering.
- Reaction summaries and richer reaction picker.
- Attachment selection/storage/validation/opening through Android Storage Access Framework.
- Conversation archive UI and notification preferences.
- Full OS notification scheduling/permission handling and per-conversation unread polish.
- Meeting invitations, agendas and summaries integrated with chat.
- Expanded migration/backup compatibility fixtures, CI verification and physical-device testing.
- Further agent-to-agent workflows beyond explicit Owner-to-agent group mentions.

The current PR is an implementation slice, not a completed M5 release.
