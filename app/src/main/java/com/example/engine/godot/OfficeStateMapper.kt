package com.example.engine.godot

import com.example.data.db.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

data class OfficeZoneLayout(
    val id: String,
    val title: String,
    val zoneType: String, // SHARED_ARCHITECTURAL, DEPARTMENT, MEETING_ROOM
    val departmentId: String? = null,
    val gx: Float,
    val gy: Float,
    val gw: Float,
    val gh: Float,
    val accentHex: String,
    val isPaused: Boolean = false,
    val activeMeetingId: String? = null
)

data class OfficeAvatarState(
    val employeeId: String,
    val name: String,
    val jobTitle: String,
    val departmentId: String,
    val departmentName: String,
    val managerId: String?,
    val seniority: String,
    val avatarColorHex: String,
    val avatarInitials: String,
    val accessory: String,
    val status: String,
    val animationState: AvatarAnimationState,
    val zoneId: String,
    val gx: Float,
    val gy: Float,
    val activityLabel: String,
    val activeTaskId: String?,
    val activeTaskTitle: String?,
    val activeTaskStatus: String?,
    val activeMeetingId: String?,
    val awaitingApproval: Boolean,
    val verifiedCompletionRecent: Boolean,
    val lodTier: OfficeLodTier = OfficeLodTier.FULL,
    val isSuspended: Boolean = false,
    val activeDiscussionId: String? = null,
    val isBlocked: Boolean = false,
    val isManagerSupervising: Boolean = false,
    val workloadCount: Int = 0
)

data class OfficeHierarchyLink(
    val employeeId: String,
    val managerId: String
)

data class OfficeCollaborationLink(
    val id: String,
    val fromEmployeeId: String,
    val toEmployeeId: String,
    val label: String,
    val zoneId: String,
    val meetingId: String? = null
)

data class OfficeMeetingRepresentation(
    val meetingId: String,
    val title: String,
    val agenda: String,
    val roomZone: String,
    val organizerId: String,
    val participantIds: List<String>,
    val status: String,
    val isExecutive: Boolean,
    val isPresentation: Boolean
)

data class OfficeConversationMessage(
    val messageId: String,
    val conversationId: String,
    val senderId: String,
    val senderName: String,
    val participantIds: List<String>,
    val body: String,
    val timestamp: Long,
    val threadType: String
)

data class OfficeWorldSnapshot(
    val schemaVersion: Int = GodotBridgeProtocol.SCHEMA_VERSION,
    val sequenceNumber: Long,
    val generatedAt: Long,
    val companyId: String,
    val companyName: String,
    val isCompanyPaused: Boolean,
    val renderMode: String,
    val showLabels: Boolean,
    val worldWidth: Float,
    val worldHeight: Float,
    val zones: List<OfficeZoneLayout>,
    val avatars: List<OfficeAvatarState>,
    val hierarchyLinks: List<OfficeHierarchyLink>,
    val activeMeetings: List<OfficeMeetingRepresentation>,
    val collaborationLinks: List<OfficeCollaborationLink>,
    val recentConversationMessages: List<OfficeConversationMessage> = emptyList()
) {
    fun toSnapshotJson(): String = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("sequenceNumber", sequenceNumber)
        put("generatedAt", generatedAt)
        put("companyId", companyId)
        put("companyName", companyName)
        put("isCompanyPaused", isCompanyPaused)
        put("renderMode", renderMode)
        put("showLabels", showLabels)
        put("worldWidth", worldWidth.toDouble())
        put("worldHeight", worldHeight.toDouble())

        put("zones", JSONArray().apply {
            zones.forEach { z ->
                put(JSONObject().apply {
                    put("id", z.id)
                    put("title", z.title)
                    put("zoneType", z.zoneType)
                    put("departmentId", z.departmentId ?: JSONObject.NULL)
                    put("gx", z.gx.toDouble())
                    put("gy", z.gy.toDouble())
                    put("gw", z.gw.toDouble())
                    put("gh", z.gh.toDouble())
                    put("accentHex", z.accentHex)
                    put("isPaused", z.isPaused)
                    put("activeMeetingId", z.activeMeetingId ?: JSONObject.NULL)
                })
            }
        })

        put("avatars", JSONArray().apply {
            avatars.forEach { a ->
                put(JSONObject().apply {
                    put("employeeId", a.employeeId)
                    put("name", a.name)
                    put("jobTitle", a.jobTitle)
                    put("departmentId", a.departmentId)
                    put("departmentName", a.departmentName)
                    put("managerId", a.managerId ?: JSONObject.NULL)
                    put("seniority", a.seniority)
                    put("avatarColorHex", a.avatarColorHex)
                    put("avatarInitials", a.avatarInitials)
                    put("accessory", a.accessory)
                    put("status", a.status)
                    put("animationState", a.animationState.name)
                    put("zoneId", a.zoneId)
                    put("gx", a.gx.toDouble())
                    put("gy", a.gy.toDouble())
                    put("activityLabel", a.activityLabel)
                    put("activeTaskId", a.activeTaskId ?: JSONObject.NULL)
                    put("activeTaskTitle", a.activeTaskTitle ?: JSONObject.NULL)
                    put("activeTaskStatus", a.activeTaskStatus ?: JSONObject.NULL)
                    put("activeMeetingId", a.activeMeetingId ?: JSONObject.NULL)
                    put("awaitingApproval", a.awaitingApproval)
                    put("verifiedCompletionRecent", a.verifiedCompletionRecent)
                    put("lodTier", a.lodTier.name)
                    put("isSuspended", a.isSuspended)
                    put("activeDiscussionId", a.activeDiscussionId ?: JSONObject.NULL)
                    put("isBlocked", a.isBlocked)
                    put("isManagerSupervising", a.isManagerSupervising)
                    put("workloadCount", a.workloadCount)
                })
            }
        })

        put("hierarchyLinks", JSONArray().apply {
            hierarchyLinks.forEach { l ->
                put(JSONObject().apply {
                    put("employeeId", l.employeeId)
                    put("managerId", l.managerId)
                })
            }
        })

        put("meetings", JSONArray().apply {
            activeMeetings.forEach { m ->
                put(JSONObject().apply {
                    put("meetingId", m.meetingId)
                    put("title", m.title)
                    put("agenda", m.agenda)
                    put("roomZone", m.roomZone)
                    put("organizerId", m.organizerId)
                    put("participantIds", m.participantIds.toJsonArray())
                    put("status", m.status)
                    put("isExecutive", m.isExecutive)
                    put("isPresentation", m.isPresentation)
                })
            }
        })

        put("collaborations", JSONArray().apply {
            collaborationLinks.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("fromEmployeeId", c.fromEmployeeId)
                    put("toEmployeeId", c.toEmployeeId)
                    put("label", c.label)
                    put("zoneId", c.zoneId)
                    put("meetingId", c.meetingId ?: JSONObject.NULL)
                })
            }
        })

        // Only employee-to-employee messages from employee-only conversations are projected.
        // Owner/private chats, deleted messages and non-delivered messages are excluded upstream.
        put("recentMessages", JSONArray().apply {
            recentConversationMessages.forEach { m ->
                put(JSONObject().apply {
                    put("messageId", m.messageId)
                    put("conversationId", m.conversationId)
                    put("senderId", m.senderId)
                    put("senderName", m.senderName)
                    put("participantIds", m.participantIds.toJsonArray())
                    put("body", m.body)
                    put("timestamp", m.timestamp)
                    put("threadType", m.threadType)
                })
            }
        })
    }.toString()
}

/**
 * Pure deterministic domain -> 3D office projection engine.
 * - Zero hardcoded employee counts or department caps.
 * - Stable, deterministic zone & slot placement keyed by sorted entity IDs.
 * - Strict real-state -> animation mapping (never fakes activity or unvalidated completion).
 */
object OfficeStateMapper {

    const val RECENT_COMPLETION_WINDOW_MS = 10 * 60 * 1000L // 10 minutes
    private const val DEPT_COL_WIDTH = 2.9f
    private const val DEPT_ROW_HEIGHT = 2.25f
    private const val GAP = 0.32f

    fun buildSnapshot(
        company: CompanyEntity?,
        departments: List<DepartmentEntity>,
        employees: List<EmployeeEntity>,
        tasks: List<TaskEntity>,
        meetings: List<MeetingEntity>,
        deliverables: List<DeliverableEntity> = emptyList(),
        officeConfig: OfficeConfigurationEntity? = null,
        sequenceNumber: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
        cameraZoom: Float = 1.0f,
        conversations: List<ConversationEntity> = emptyList(),
        recentMessages: List<MessageEntity> = emptyList()
    ): OfficeWorldSnapshot {
        val isCompanyPaused = company?.isPaused == true
        val renderMode = officeConfig?.renderMode ?: "BALANCED"
        val showLabels = officeConfig?.showLabels ?: true

        val activeEmployees = employees
            .filter { it.status != "ARCHIVED" }
            .sortedBy { it.id }

        val activeMeetings = meetings
            .filter { it.status == "ACTIVE" }
            .sortedBy { it.id }
            .map { m ->
                val participants = m.participantIdsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
                val titleLower = m.title.lowercase()
                OfficeMeetingRepresentation(
                    meetingId = m.id,
                    title = m.title,
                    agenda = m.agenda,
                    roomZone = m.roomZone.ifBlank { "CONFERENCE" }.uppercase(),
                    organizerId = m.organizerId,
                    participantIds = participants,
                    status = m.status,
                    isExecutive = titleLower.contains("exec") || titleLower.contains("board") || m.roomZone.equals("EXEC_SUITE", true),
                    isPresentation = titleLower.contains("present") || titleLower.contains("demo") || m.roomZone.equals("PRESENTATION", true)
                )
            }

        val deptById = departments.associateBy { it.id }
        val activeEmpIds = activeEmployees.map { it.id }.toSet()

        // Build scalable, deterministic zone layouts for shared architectural rooms + EVERY dynamic department
        val (zones, worldWidth, worldHeight) = generateOfficeLayout(
            departments = departments.sortedBy { it.code.ifBlank { it.id } },
            activeMeetings = activeMeetings,
            employeeCountsByDept = activeEmployees.groupingBy { it.departmentId }.eachCount()
        )
        val zonesById = zones.associateBy { it.id.uppercase() }

        // Group tasks & validated deliverables by assignee
        val tasksByAssignee = tasks.groupBy { it.assigneeId }
        val validDeliverablesByTask = deliverables
            .filter { it.taskId != null && it.validationStatus != "INVALID" }
            .groupBy { it.taskId!! }

        // Map participant -> active meeting
        val meetingByEmployee = mutableMapOf<String, OfficeMeetingRepresentation>()
        activeMeetings.forEach { mtg ->
            mtg.participantIds.forEach { pid ->
                meetingByEmployee.putIfAbsent(pid, mtg)
            }
        }

        // Detect real active collaborations (employees sharing an active project task flow or active meeting)
        val collabLinks = mutableListOf<OfficeCollaborationLink>()
        activeMeetings.forEach { mtg ->
            val validP = mtg.participantIds.filter { it in activeEmpIds }
            if (validP.size >= 2) {
                val anchor = validP.first()
                validP.drop(1).forEach { other ->
                    collabLinks.add(
                        OfficeCollaborationLink(
                            id = "collab-mtg-${mtg.meetingId}-$anchor-$other",
                            fromEmployeeId = anchor,
                            toEmployeeId = other,
                            label = mtg.title.take(28),
                            zoneId = mtg.roomZone,
                            meetingId = mtg.meetingId
                        )
                    )
                }
            }
        }
        val activeProjectTasks = tasks.filter {
            it.projectId != null && it.status in setOf(TaskStatus.IN_PROGRESS.name, TaskStatus.QUEUED.name)
        }.groupBy { it.projectId!! }
        activeProjectTasks.forEach { (projId, projTasks) ->
            val members = projTasks.map { it.assigneeId }.distinct().filter { it in activeEmpIds }
            if (members.size >= 2) {
                val lead = members.first()
                members.drop(1).take(4).forEach { mate ->
                    if (collabLinks.none { (it.fromEmployeeId == lead && it.toEmployeeId == mate) || (it.fromEmployeeId == mate && it.toEmployeeId == lead) }) {
                        collabLinks.add(
                            OfficeCollaborationLink(
                                id = "collab-proj-$projId-$lead-$mate",
                                fromEmployeeId = lead,
                                toEmployeeId = mate,
                                label = "Shared project workstream",
                                zoneId = "CONFERENCE"
                            )
                        )
                    }
                }
            }
        }
        val collaboratingIds = collabLinks.flatMap { listOf(it.fromEmployeeId, it.toEmployeeId) }.toSet()

        // First resolve target zone + exact animation state per employee
        val resolvedRecords = activeEmployees.map { emp ->
            val dept = deptById[emp.departmentId]
            val empTasks = tasksByAssignee[emp.id].orEmpty()
            val meeting = meetingByEmployee[emp.id]
            val animAndTask = mapEmployeeAnimation(
                emp = emp,
                dept = dept,
                tasks = empTasks,
                validDeliverablesByTask = validDeliverablesByTask,
                activeMeeting = meeting,
                isCollaborating = emp.id in collaboratingIds,
                isCompanyPaused = isCompanyPaused,
                nowMs = nowMs
            )

            val desiredZoneId = when {
                emp.status == "SUSPENDED" -> resolveDepartmentZoneId(dept, zonesById)
                meeting != null && !isCompanyPaused -> meeting.roomZone.takeIf { it in zonesById } ?: "CONFERENCE"
                emp.seniority in setOf("OWNER", "C_LEVEL") -> "EXEC_SUITE"
                dept != null -> resolveDepartmentZoneId(dept, zonesById)
                emp.currentZone.uppercase() in zonesById -> emp.currentZone.uppercase()
                else -> zones.firstOrNull { it.zoneType == "DEPARTMENT" }?.id ?: "RECEPTION"
            }

            Triple(emp, animAndTask, desiredZoneId)
        }

        // Deterministic slot placement inside each zone (sorted by employee.id — zero random jumps!)
        val byZone = resolvedRecords.groupBy { it.third }
        val lodTier = computeLodTier(renderMode, cameraZoom, activeEmployees.size)
        val avatars = mutableListOf<OfficeAvatarState>()

        byZone.forEach { (zoneId, group) ->
            val zone = zonesById[zoneId] ?: zones.first()
            val ordered = group.sortedBy { it.first.id }
            val count = ordered.size
            val cols = when {
                count <= 2 -> count.coerceAtLeast(1)
                count <= 6 -> 3
                count <= 12 -> 4
                else -> ceil(sqrt(count.toDouble())).toInt().coerceAtLeast(4)
            }
            val rows = ceil(count.toDouble() / cols).toInt().coerceAtLeast(1)
            val usableW = (zone.gw - 0.8f).coerceAtLeast(0.6f)
            val usableH = (zone.gh - 0.95f).coerceAtLeast(0.55f)

            ordered.forEachIndexed { idx, (emp, mapped, _) ->
                val r = idx / cols
                val c = idx % cols
                val xStep = if (cols <= 1) 0f else usableW / (cols - 1)
                val yStep = if (rows <= 1) 0f else usableH / (rows - 1)
                val gx = if (cols <= 1) zone.gx + zone.gw / 2f else zone.gx + 0.4f + c * xStep
                val gy = if (rows <= 1) zone.gy + zone.gh * 0.58f else zone.gy + 0.68f + r * yStep

                val dept = deptById[emp.departmentId]
                val effectiveLod = if (renderMode == "PERFORMANCE" && idx >= 12) OfficeLodTier.MARKER else lodTier

                avatars.add(
                    OfficeAvatarState(
                        employeeId = emp.id,
                        name = emp.name,
                        jobTitle = emp.jobTitle,
                        departmentId = emp.departmentId,
                        departmentName = dept?.name ?: emp.departmentId,
                        managerId = emp.managerId?.takeIf { it.isNotBlank() },
                        seniority = emp.seniority,
                        avatarColorHex = emp.avatarColorHex,
                        avatarInitials = emp.avatarInitials,
                        accessory = emp.accessory,
                        status = emp.status,
                        animationState = mapped.animationState,
                        zoneId = zone.id,
                        gx = gx,
                        gy = gy,
                        activityLabel = mapped.activityLabel,
                        activeTaskId = mapped.task?.id,
                        activeTaskTitle = mapped.task?.title,
                        activeTaskStatus = mapped.task?.status,
                        activeMeetingId = mapped.meetingId,
                        awaitingApproval = mapped.awaitingApproval,
                        verifiedCompletionRecent = mapped.verifiedCompletionRecent,
                        lodTier = effectiveLod,
                        isSuspended = emp.status == "SUSPENDED",
                        isBlocked = mapped.task?.status == TaskStatus.BLOCKED.name,
                        isManagerSupervising = emp.seniority in setOf("DIRECTOR", "MANAGER", "C_LEVEL") && dept?.directorEmployeeId == emp.id,
                        workloadCount = tasksByAssignee[emp.id]?.count {
                            it.status !in setOf(TaskStatus.COMPLETED.name, TaskStatus.CANCELLED.name, TaskStatus.REJECTED.name)
                        } ?: 0
                    )
                )
            }
        }

        val hierarchyLinks = activeEmployees
            .filter { !it.managerId.isNullOrBlank() && it.managerId in activeEmpIds }
            .map { OfficeHierarchyLink(employeeId = it.id, managerId = it.managerId!!) }

        return OfficeWorldSnapshot(
            schemaVersion = GodotBridgeProtocol.SCHEMA_VERSION,
            sequenceNumber = sequenceNumber,
            generatedAt = nowMs,
            companyId = company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID,
            companyName = company?.name ?: "Sardena OPS",
            isCompanyPaused = isCompanyPaused,
            renderMode = renderMode,
            showLabels = showLabels,
            worldWidth = worldWidth,
            worldHeight = worldHeight,
            zones = zones,
            avatars = avatars.sortedBy { it.employeeId },
            hierarchyLinks = hierarchyLinks,
            activeMeetings = activeMeetings,
            collaborationLinks = collabLinks,
            recentConversationMessages = buildRecentConversationMessages(
                conversations = conversations,
                recentMessages = recentMessages,
                activeEmployeeIds = activeEmpIds
            )
        )
    }

    private fun buildRecentConversationMessages(
        conversations: List<ConversationEntity>,
        recentMessages: List<MessageEntity>,
        activeEmployeeIds: Set<String>
    ): List<OfficeConversationMessage> {
        val employeeOnlyConversations = conversations.associateBy { it.id }
        return recentMessages.asSequence()
            .filter { it.deletedAt == null && it.body.isNotBlank() }
            .filter { it.deliveryStatus in setOf("DELIVERED", "READ") }
            .filter { it.senderId in activeEmployeeIds }
            .filter { it.recipientId.isBlank() || it.recipientId == "ALL" || it.recipientId in activeEmployeeIds }
            .mapNotNull { message ->
                val conversation = employeeOnlyConversations[message.conversationId] ?: return@mapNotNull null
                val participants = conversation.participantIdsCsv.split(",")
                    .map { it.trim() }.filter { it.isNotBlank() }.distinct()
                // Never project owner/private conversations into the shared virtual office.
                if (participants.size < 2 || participants.any { it !in activeEmployeeIds }) return@mapNotNull null
                val recipients = when {
                    message.recipientId in activeEmployeeIds -> listOf(message.recipientId)
                    else -> participants.filter { it != message.senderId }
                }
                val visibleParticipants = (listOf(message.senderId) + recipients).distinct()
                if (visibleParticipants.size < 2) return@mapNotNull null
                OfficeConversationMessage(
                    messageId = message.id,
                    conversationId = message.conversationId,
                    senderId = message.senderId,
                    senderName = message.senderName,
                    participantIds = visibleParticipants,
                    body = message.body.trim().take(180),
                    timestamp = message.timestamp,
                    threadType = message.threadType
                )
            }
            .sortedBy { it.timestamp }
            .toList()
            .takeLast(12)
    }

    data class MappedActivity(
        val animationState: AvatarAnimationState,
        val activityLabel: String,
        val task: TaskEntity? = null,
        val meetingId: String? = null,
        val awaitingApproval: Boolean = false,
        val verifiedCompletionRecent: Boolean = false
    )

    /**
     * Authoritative real-state -> avatar animation mapping.
     * Never celebrates unvalidated, failed, or cancelled work.
     */
    fun mapEmployeeAnimation(
        emp: EmployeeEntity,
        dept: DepartmentEntity?,
        tasks: List<TaskEntity>,
        validDeliverablesByTask: Map<String, List<DeliverableEntity>>,
        activeMeeting: OfficeMeetingRepresentation?,
        isCollaborating: Boolean,
        isCompanyPaused: Boolean,
        nowMs: Long
    ): MappedActivity {
        if (emp.status == "SUSPENDED" || emp.status == "ARCHIVED") {
            return MappedActivity(AvatarAnimationState.SUSPENDED, "Suspended — inactive")
        }

        val inProgressTask = tasks.firstOrNull { it.status == TaskStatus.IN_PROGRESS.name }
        val approvalTask = tasks.firstOrNull {
            it.status == TaskStatus.WAITING_FOR_APPROVAL.name || it.status == TaskStatus.APPROVED_PENDING_EXECUTION.name
        }
        val pausedTask = tasks.firstOrNull { it.status == TaskStatus.PAUSED.name }
        val queuedTask = tasks.firstOrNull {
            it.status == TaskStatus.QUEUED.name || it.status == TaskStatus.WAITING_FOR_DEPENDENCY.name
        }
        val failedTask = tasks.firstOrNull {
            it.status == TaskStatus.FAILED.name &&
                (nowMs - it.updatedAt) <= RECENT_COMPLETION_WINDOW_MS
        }
        val recentVerifiedCompleted = tasks
            .filter { t ->
                t.status == TaskStatus.COMPLETED.name &&
                    t.completedAt != null &&
                    (nowMs - t.completedAt) <= RECENT_COMPLETION_WINDOW_MS &&
                    t.executionOrigin != ExecutionOrigin.FAILED.name &&
                    t.executionOrigin != ExecutionOrigin.NONE.name &&
                    (validDeliverablesByTask[t.id]?.isNotEmpty() == true || t.resultSummary.isNotBlank())
            }
            .maxByOrNull { it.completedAt ?: 0L }

        if (isCompanyPaused) {
            return MappedActivity(
                AvatarAnimationState.PAUSED,
                "Emergency Stop — paused",
                task = inProgressTask ?: pausedTask ?: queuedTask
            )
        }
        if (dept?.isPaused == true) {
            return MappedActivity(
                AvatarAnimationState.PAUSED,
                "Department paused (${dept.code})",
                task = pausedTask ?: queuedTask
            )
        }
        if (activeMeeting != null) {
            val isPresenting = activeMeeting.isPresentation &&
                (activeMeeting.organizerId == emp.id || emp.seniority in setOf("C_LEVEL", "OWNER"))
            return MappedActivity(
                animationState = if (isPresenting) AvatarAnimationState.PRESENTING else AvatarAnimationState.ATTENDING_MEETING,
                activityLabel = "${if (isPresenting) "Presenting" else "In meeting"}: ${activeMeeting.title}",
                meetingId = activeMeeting.meetingId
            )
        }
        if (emp.status == "NEEDS_APPROVAL" || approvalTask != null) {
            return MappedActivity(
                animationState = AvatarAnimationState.WAITING,
                activityLabel = approvalTask?.let { "Awaiting approval: ${it.title}" } ?: "Awaiting Owner approval",
                task = approvalTask,
                awaitingApproval = true
            )
        }
        val blockedTask = tasks.firstOrNull { it.status == TaskStatus.BLOCKED.name || it.status == TaskStatus.ESCALATED.name }
        if (blockedTask != null) {
            return MappedActivity(
                animationState = AvatarAnimationState.WAITING,
                activityLabel = "Blocked — waiting for assistance: ${blockedTask.title}",
                task = blockedTask
            )
        }
        val reviewTask = tasks.firstOrNull { it.status == TaskStatus.REVIEW.name }
        if (reviewTask != null) {
            return MappedActivity(
                animationState = AvatarAnimationState.READING,
                activityLabel = "In review: ${reviewTask.title}",
                task = reviewTask
            )
        }
        val revisionTask = tasks.firstOrNull { it.status == TaskStatus.REVISION.name }
        if (revisionTask != null) {
            return MappedActivity(
                animationState = AvatarAnimationState.TYPING,
                activityLabel = "Revising deliverable: ${revisionTask.title}",
                task = revisionTask
            )
        }
        if (isCollaborating && inProgressTask != null) {
            return MappedActivity(
                animationState = AvatarAnimationState.COLLABORATING,
                activityLabel = "Collaborating: ${inProgressTask.title}",
                task = inProgressTask
            )
        }
        if (inProgressTask != null) {
            val titleLower = inProgressTask.title.lowercase()
            val anim = when {
                titleLower.contains("review") || titleLower.contains("audit") || titleLower.contains("research") || titleLower.contains("read") -> AvatarAnimationState.READING
                titleLower.contains("plan") || titleLower.contains("strategy") || titleLower.contains("analyze") || titleLower.contains("architect") -> AvatarAnimationState.THINKING
                else -> AvatarAnimationState.TYPING
            }
            return MappedActivity(anim, "Working: ${inProgressTask.title}", task = inProgressTask)
        }
        if (emp.status == "WORKING") {
            return MappedActivity(AvatarAnimationState.TYPING, emp.currentActivity.ifBlank { "Executing task" })
        }
        if (recentVerifiedCompleted != null) {
            return MappedActivity(
                animationState = AvatarAnimationState.CELEBRATING,
                activityLabel = "Verified: ${recentVerifiedCompleted.title}",
                task = recentVerifiedCompleted,
                verifiedCompletionRecent = true
            )
        }
        if (failedTask != null) {
            return MappedActivity(
                animationState = AvatarAnimationState.THINKING,
                activityLabel = "Task failed — needs retry: ${failedTask.title}",
                task = failedTask
            )
        }
        if (pausedTask != null) {
            return MappedActivity(AvatarAnimationState.PAUSED, "Task paused: ${pausedTask.title}", task = pausedTask)
        }
        if (queuedTask != null) {
            val label = if (queuedTask.status == TaskStatus.WAITING_FOR_DEPENDENCY.name) {
                "Waiting on dependency: ${queuedTask.title}"
            } else {
                "Queued: ${queuedTask.title}"
            }
            return MappedActivity(AvatarAnimationState.WAITING, label, task = queuedTask)
        }
        if (isCollaborating) {
            return MappedActivity(AvatarAnimationState.COLLABORATING, emp.currentActivity.ifBlank { "Collaborating on project" })
        }
        return MappedActivity(AvatarAnimationState.IDLE, emp.currentActivity.ifBlank { "Available at desk" })
    }

    private fun resolveDepartmentZoneId(dept: DepartmentEntity?, zonesById: Map<String, OfficeZoneLayout>): String {
        if (dept == null) return zonesById.keys.firstOrNull() ?: "RECEPTION"
        val deptZoneKey = "DEPT_${dept.id.uppercase()}"
        if (deptZoneKey in zonesById) return deptZoneKey
        val floorKey = dept.floorZone.uppercase()
        if (floorKey in zonesById) return floorKey
        return zonesById.keys.firstOrNull { it.startsWith("DEPT_") } ?: "RECEPTION"
    }

    private fun generateOfficeLayout(
        departments: List<DepartmentEntity>,
        activeMeetings: List<OfficeMeetingRepresentation>,
        employeeCountsByDept: Map<String, Int>
    ): Triple<List<OfficeZoneLayout>, Float, Float> {
        val cols = max(3, ceil(sqrt(departments.size.coerceAtLeast(1).toDouble())).toInt())
        val contentWidth = cols * DEPT_COL_WIDTH + (cols - 1) * GAP

        val zones = mutableListOf<OfficeZoneLayout>()
        val topH = 2.15f
        val topSlotW = (contentWidth - 2 * GAP) / 3f

        // Row 0: Executive Suite + Glass Conference Room + Glass Presentation Hall
        val confMtg = activeMeetings.firstOrNull { it.roomZone == "CONFERENCE" }
        val presMtg = activeMeetings.firstOrNull { it.roomZone == "PRESENTATION" }
        val execMtg = activeMeetings.firstOrNull { it.roomZone == "EXEC_SUITE" }

        zones.add(
            OfficeZoneLayout("EXEC_SUITE", "Executive Suite", "SHARED_ARCHITECTURAL", null, 0f, 0f, topSlotW, topH, "#D4AF63", activeMeetingId = execMtg?.meetingId)
        )
        zones.add(
            OfficeZoneLayout("CONFERENCE", "Conference Room", "MEETING_ROOM", null, topSlotW + GAP, 0f, topSlotW, topH, "#B5A0FF", activeMeetingId = confMtg?.meetingId)
        )
        zones.add(
            OfficeZoneLayout("PRESENTATION", "Presentation Hall", "MEETING_ROOM", null, (topSlotW + GAP) * 2, 0f, topSlotW, topH, "#8B6CFF", activeMeetingId = presMtg?.meetingId)
        )

        // Dynamic Department Rows — expands infinitely as departments are added!
        var curY = topH + GAP
        val deptRows = ceil(departments.size.coerceAtLeast(0).toDouble() / cols).toInt()
        val rowHeights = (0 until deptRows).map { rowIndex ->
            departments.drop(rowIndex * cols).take(cols).maxOfOrNull { dept ->
                if ((employeeCountsByDept[dept.id] ?: 0) > 9) DEPT_ROW_HEIGHT + 0.55f else DEPT_ROW_HEIGHT
            } ?: DEPT_ROW_HEIGHT
        }
        val rowOffsets = mutableListOf<Float>()
        var accumulatedRowHeight = 0f
        rowHeights.forEach { height ->
            rowOffsets.add(accumulatedRowHeight)
            accumulatedRowHeight += height + GAP
        }
        departments.forEachIndexed { idx, dept ->
            val r = idx / cols
            val c = idx % cols
            val rowH = rowHeights[r]
            val zoneId = "DEPT_${dept.id.uppercase()}"
            val deptMtg = activeMeetings.firstOrNull {
                it.roomZone.equals(zoneId, true) || it.roomZone.equals(dept.floorZone, true)
            }
            zones.add(
                OfficeZoneLayout(
                    id = zoneId,
                    title = dept.name,
                    zoneType = "DEPARTMENT",
                    departmentId = dept.id,
                    gx = c * (DEPT_COL_WIDTH + GAP),
                    gy = curY + rowOffsets[r],
                    gw = DEPT_COL_WIDTH,
                    gh = rowH,
                    accentHex = dept.accentHex.ifBlank { "#8B6CFF" },
                    isPaused = dept.isPaused,
                    activeMeetingId = deptMtg?.meetingId
                )
            )
        }
        curY += if (rowHeights.isEmpty()) 0f else accumulatedRowHeight - GAP

        // Bottom row: Reception & Collaboration Lounge
        val botH = 1.65f
        val botSlotW = (contentWidth - GAP) / 2f
        zones.add(
            OfficeZoneLayout("RECEPTION", "Reception", "SHARED_ARCHITECTURAL", null, 0f, curY, botSlotW, botH, "#D4AF63")
        )
        zones.add(
            OfficeZoneLayout("LOUNGE", "Collaboration Lounge", "SHARED_ARCHITECTURAL", null, botSlotW + GAP, curY, botSlotW, botH, "#8B6CFF")
        )
        val totalHeight = curY + botH

        return Triple(zones, contentWidth, totalHeight)
    }

    fun computeLodTier(renderMode: String, zoom: Float, employeeCount: Int): OfficeLodTier = when {
        renderMode == "PERFORMANCE" && (zoom < 0.9f || employeeCount > 18) -> OfficeLodTier.MARKER
        renderMode == "PERFORMANCE" -> OfficeLodTier.SIMPLIFIED
        zoom < 0.72f || employeeCount > 36 -> OfficeLodTier.MARKER
        zoom < 0.95f || employeeCount > 20 -> OfficeLodTier.SIMPLIFIED
        else -> OfficeLodTier.FULL
    }
}
