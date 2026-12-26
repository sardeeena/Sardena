package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Explicit M2 execution lifecycle states.
 */
enum class TaskStatus {
    CREATED,
    QUEUED,
    ACCEPTED,
    WAITING_FOR_DEPENDENCY,
    IN_PROGRESS,
    BLOCKED,
    REVIEW,
    REVISION,
    ESCALATED,
    WAITING_FOR_APPROVAL,
    APPROVED_PENDING_EXECUTION,
    COMPLETED,
    REJECTED,
    FAILED,
    CANCELLED,
    PAUSED;

    companion object {
        fun fromLegacy(raw: String): TaskStatus = when (raw.uppercase()) {
            "TODO", "ASSIGNED" -> QUEUED
            "PROPOSED", "PLANNED" -> CREATED
            "WAITING" -> PAUSED
            "NEEDS_APPROVAL" -> WAITING_FOR_APPROVAL
            "DONE" -> COMPLETED
            else -> entries.firstOrNull { it.name == raw.uppercase() } ?: QUEUED
        }
    }
}

enum class ExecutionOrigin {
    NONE,
    LLM_GENERATED,
    DETERMINISTIC_OFFLINE,
    HUMAN_PROVIDED,
    FAILED
}

@Entity(tableName = "owners")
data class OwnerEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val title: String = "Owner & Chairman",
    val email: String = "",
    val passcodeHash: String,
    val passcodeSalt: String,
    val biometricEnabled: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUnlockedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "companies")
data class CompanyEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tagline: String,
    val industry: String,
    val headquarters: String,
    val isPaused: Boolean = false,
    val maxConcurrency: Int = 2,
    val dailyExecutionBudget: Int = 100,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "departments",
    indices = [Index("companyId")]
)
data class DepartmentEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val code: String,
    val description: String,
    val objectives: String,
    val directorEmployeeId: String? = null,
    val annualBudget: Double = 0.0,
    val spentBudget: Double = 0.0,
    val accentHex: String = "#8B6CFF",
    val floorZone: String = "OPEN_PLAN",
    val isPaused: Boolean = false,
    val permissionsCsv: String = "READ_DEPT,CREATE_TASKS,PRODUCE_DELIVERABLES",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "employee_roles",
    indices = [Index("departmentId")]
)
data class EmployeeRoleEntity(
    @PrimaryKey val id: String,
    val departmentId: String? = null,
    val title: String,
    val seniority: String,
    val defaultInstructions: String,
    val defaultSkillsCsv: String,
    val defaultToolsCsv: String
)

@Entity(
    tableName = "employees",
    indices = [Index("companyId"), Index("departmentId"), Index("managerId"), Index("status")]
)
data class EmployeeEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val jobTitle: String,
    val departmentId: String,
    val seniority: String, // OWNER, C_LEVEL, DIRECTOR, MANAGER, SENIOR, SPECIALIST
    val managerId: String? = null,
    val avatarColorHex: String = "#8B6CFF",
    val avatarInitials: String = "AI",
    val accessory: String = "NONE",
    val jobDescription: String = "",
    val personalityProfile: String = "Analytical, structured, candid.",
    val systemInstructions: String = "",
    val skillsCsv: String = "",
    val knowledgeScope: String = "DEPARTMENT",
    val toolsCsv: String = "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE",
    val permissionsCsv: String = "STANDARD",
    val modelId: String = "local-deterministic-v1",
    val modelProfile: String = "GENERAL",
    val temperature: Float = 0.3f,
    val maxIterations: Int = 5,
    val status: String = "ACTIVE",
    val currentZone: String = "OPEN_PLAN",
    val currentActivity: String = "Available at desk",
    val tasksCompleted: Int = 0,
    val tasksFailed: Int = 0,
    val isTemplate: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "reporting_relationships",
    indices = [Index("employeeId"), Index("managerId")]
)
data class ReportingRelationshipEntity(
    @PrimaryKey val id: String,
    val employeeId: String,
    val managerId: String,
    val relationType: String = "DIRECT",
    val effectiveFrom: Long = System.currentTimeMillis()
)

@Entity(tableName = "ai_providers")
data class AiProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val providerType: String, // LOCAL_ENGINE, LOCAL_SERVER, FREE_CLOUD, CUSTOM_OPENAI
    val baseUrl: String = "",
    val requiresApiKey: Boolean = false,
    val secretKeyAlias: String = "",
    val isEnabled: Boolean = true,
    val isDefault: Boolean = false,
    val notes: String = "",
    // M2 health fields
    val healthStatus: String = "UNKNOWN", // UNKNOWN, HEALTHY, UNREACHABLE, AUTH_ERROR, INVALID_URL
    val lastCheckedAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastError: String = ""
)

@Entity(
    tableName = "ai_models",
    indices = [Index("providerId")]
)
data class AiModelEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val name: String,
    val modelIdentifier: String,
    val profile: String,
    val licenseName: String,
    val commercialUseAllowed: Boolean = true,
    val sizeMb: Int = 0,
    val minRamGb: Int = 2,
    val downloadStatus: String = "AVAILABLE_LOCAL",
    val sha256Checksum: String = "",
    val localPath: String = "",
    val isActive: Boolean = false,
    val compatibilityNotes: String = ""
)

@Entity(
    tableName = "projects",
    indices = [Index("companyId"), Index("leadDepartmentId"), Index("status")]
)
data class ProjectEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val objective: String,
    val leadDepartmentId: String? = null,
    val ownerEmployeeId: String? = null,
    val status: String = "PLANNING",
    val priority: String = "MEDIUM",
    val progressPercent: Int = 0,
    val milestonesCsv: String = "",
    val deadlineAt: Long? = null,
    val budgetAllocated: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "project_members",
    primaryKeys = ["projectId", "employeeId"],
    indices = [Index("employeeId")]
)
data class ProjectMemberEntity(
    val projectId: String,
    val employeeId: String,
    val roleInProject: String = "CONTRIBUTOR"
)

@Entity(
    tableName = "tasks",
    indices = [
        Index("projectId"),
        Index("departmentId"),
        Index("assigneeId"),
        Index("status"),
        Index(value = ["idempotencyKey"], unique = true)
    ]
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val projectId: String? = null,
    val departmentId: String,
    val title: String,
    val description: String,
    val creatorId: String,
    val assigneeId: String,
    val priority: String = "MEDIUM",
    val status: String = TaskStatus.QUEUED.name,
    val requiresApproval: Boolean = false,
    val approvalActionType: String? = null,
    val resultSummary: String = "",
    val retryCount: Int = 0,
    val maxRetries: Int = 2,
    val dueAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    // M2 execution integrity fields
    val idempotencyKey: String? = null,
    val executionOrigin: String = ExecutionOrigin.NONE.name, // NONE, LLM_GENERATED, DETERMINISTIC_OFFLINE, FAILED
    val outputVersion: Int = 1,
    val startedAt: Long? = null,
    val lastError: String = "",
    val nextRetryAt: Long? = null,
    val timeoutMs: Long = 60_000L,
    val fallbackUsed: Boolean = false,
    val fallbackReason: String = "",
    val approvalId: String? = null,
    val executionCount: Int = 0,
    val actionPayloadJson: String = "",
    val actionPayloadHash: String = "",
    // M3.1: explicit least-privilege tool requirements carried from plan to execution
    val requiredToolsCsv: String = "",
    // M9 autonomous workforce review, blocker & escalation metadata
    val reviewerEmployeeId: String? = null,
    val requiresIndependentReview: Boolean = false,
    val blockerReason: String = "",
    val escalationTargetId: String? = null
)

@Entity(
    tableName = "task_dependencies",
    primaryKeys = ["taskId", "dependsOnTaskId"],
    indices = [Index("dependsOnTaskId")]
)
data class TaskDependencyEntity(
    val taskId: String,
    val dependsOnTaskId: String
)

@Entity(
    tableName = "task_assignments",
    indices = [Index("taskId"), Index("employeeId")]
)
data class TaskAssignmentEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val employeeId: String,
    val assignedBy: String,
    val assignedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "task_executions",
    indices = [Index("taskId"), Index("employeeId"), Index("idempotencyKey")]
)
data class TaskExecutionEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val employeeId: String,
    val modelId: String,
    val status: String, // RUNNING, SUCCEEDED, FAILED, CANCELLED, INTERRUPTED, ESCALATED
    val inputPrompt: String,
    val outputText: String,
    val errorText: String = "",
    val durationMs: Long = 0L,
    val tokenEstimate: Int = 0,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    // M2 provenance fields
    val attemptNumber: Int = 1,
    val executionOrigin: String = ExecutionOrigin.NONE.name,
    val providerId: String = "",
    val fallbackUsed: Boolean = false,
    val fallbackReason: String = "",
    val idempotencyKey: String = "",
    // M3 validation & cost provenance
    val validationStatus: String = "PENDING", // PENDING, VALID, INVALID, SKIPPED
    val validationNotes: String = "",
    val estimatedCostUsd: Double = 0.0
)

@Entity(
    tableName = "conversations",
    indices = [Index("companyId"), Index("departmentId"), Index("projectId")]
)
data class ConversationEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val conversationType: String,
    val departmentId: String? = null,
    val projectId: String? = null,
    val taskId: String? = null,
    val participantIdsCsv: String,
    val lastMessagePreview: String = "",
    val lastMessageAt: Long = System.currentTimeMillis(),
    // M9 temporary & purpose-driven collaboration channels
    val isTemporary: Boolean = false,
    val purpose: String = "",
    val expiresAt: Long? = null
)

@Entity(
    tableName = "messages",
    indices = [Index("conversationId"), Index("senderId"), Index("timestamp"), Index("replyToMessageId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val senderId: String,
    val senderName: String,
    val recipientId: String,
    val messageType: String,
    val body: String,
    val relatedTaskId: String? = null,
    val relatedProjectId: String? = null,
    val attachmentDeliverableId: String? = null,
    val deliveryStatus: String = "DELIVERED",
    val timestamp: Long = System.currentTimeMillis(),
    // M3 structured inter-agent thread metadata
    val senderRole: String = "",
    val threadType: String = "CHAT", // CHAT, CLARIFICATION, DELEGATION, HANDOFF, ESCALATION, REVIEW, BRIEFING
    val replyToMessageId: String? = null,
    val editedAt: Long? = null,
    val deletedAt: Long? = null,
    val isPinned: Boolean = false,
    val mentionedParticipantIdsCsv: String = "",
    // M9 operational message metadata
    val priority: String = "NORMAL", // NORMAL, HIGH, URGENT
    val relatedDeliverableId: String? = null,
    val discussionId: String? = null
)

@Entity(
    tableName = "meetings",
    indices = [Index("companyId"), Index("projectId")]
)
data class MeetingEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val agenda: String,
    val roomZone: String = "CONFERENCE",
    val organizerId: String,
    val participantIdsCsv: String,
    val projectId: String? = null,
    val status: String = "SCHEDULED",
    val summary: String = "",
    val scheduledAt: Long = System.currentTimeMillis(),
    val endedAt: Long? = null
)

@Entity(
    tableName = "deliverables",
    indices = [Index("companyId"), Index("projectId"), Index("taskId"), Index("departmentId")]
)
data class DeliverableEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val format: String,
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val createdByEmployeeId: String,
    val departmentId: String? = null,
    val projectId: String? = null,
    val taskId: String? = null,
    val summary: String = "",
    val sha256: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    // M3 provenance, validation & versioning
    val executionOrigin: String = ExecutionOrigin.NONE.name,
    val validationStatus: String = "PENDING", // PENDING, VALID, INVALID
    val validationNotes: String = "",
    val currentVersion: Int = 1
)

@Entity(
    tableName = "company_memory",
    indices = [Index("companyId"), Index("category")]
)
data class CompanyMemoryEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val category: String,
    val content: String,
    val accessLevel: String = "COMPANY",
    val sourceRef: String = "",
    val isArchived: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    // M9 knowledge governance, versioning & conflict tracking
    val ownerEmployeeId: String? = null,
    val versionNumber: Int = 1,
    val topicKey: String = "",
    val expiresAt: Long? = null,
    val reviewDueAt: Long? = null
)

@Entity(
    tableName = "department_memory",
    indices = [Index("companyId"), Index("departmentId")]
)
data class DepartmentMemoryEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val departmentId: String,
    val title: String,
    val content: String,
    val sourceRef: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "employee_memory",
    indices = [Index("companyId"), Index("employeeId")]
)
data class EmployeeMemoryEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val employeeId: String,
    val keyTopic: String,
    val content: String,
    val importance: Int = 3,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "automations",
    indices = [Index("companyId"), Index("isEnabled")]
)
data class AutomationEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val automationType: String,
    val scheduleLabel: String,
    val intervalMinutes: Int,
    val targetDepartmentId: String? = null,
    val isEnabled: Boolean = true,
    val lastRunAt: Long? = null,
    val nextRunAt: Long? = null
)

@Entity(
    tableName = "notifications",
    indices = [Index("companyId"), Index("isRead")]
)
data class AppNotificationEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val category: String,
    val title: String,
    val body: String,
    val relatedId: String? = null,
    val isRead: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "approvals",
    indices = [Index("companyId"), Index("status"), Index("relatedTaskId")]
)
data class ApprovalEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val requestedByEmployeeId: String,
    val actionType: String,
    val title: String,
    val justification: String,
    val riskLevel: String = "HIGH",
    val relatedTaskId: String? = null,
    val status: String = "PENDING", // PENDING, APPROVED, REJECTED, CHANGES_REQUESTED, REVOKED, INVALIDATED
    val ownerDecisionNote: String = "",
    val requestedAt: Long = System.currentTimeMillis(),
    val decidedAt: Long? = null,
    // M2 cryptographic action binding fields
    val actionPayloadJson: String = "{}",
    val actionPayloadHash: String = "",
    val requestVersion: Int = 1,
    val expiresAt: Long? = null,
    val revokedAt: Long? = null,
    val executedAt: Long? = null,
    val executionStatus: String = "NONE" // NONE, APPROVED_PENDING_EXECUTION, EXECUTING, EXECUTED, DRAFT_ONLY, INVALIDATED
)

@Entity(
    tableName = "audit_logs",
    indices = [Index("companyId"), Index("timestamp")]
)
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val actorId: String,
    val actorName: String,
    val action: String,
    val targetType: String,
    val targetId: String,
    val details: String,
    val severity: String = "INFO",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "budgets",
    indices = [Index("companyId"), Index("departmentId")]
)
data class BudgetEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val departmentId: String? = null,
    val fiscalPeriod: String,
    val allocatedAmount: Double,
    val spentAmount: Double = 0.0,
    val currency: String = "USD",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "model_usage",
    indices = [Index("companyId"), Index("modelId"), Index("timestamp")]
)
data class ModelUsageEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val modelId: String,
    val employeeId: String,
    val promptTokensEst: Int,
    val completionTokensEst: Int,
    val durationMs: Long,
    val succeeded: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "office_configurations")
data class OfficeConfigurationEntity(
    @PrimaryKey val companyId: String,
    val renderMode: String = "BALANCED",
    val enable3D: Boolean = true,
    val unlockedZonesCsv: String = "RECEPTION,EXEC_SUITE,OPERATIONS,FINANCE,TECH,MARKETING,SALES,HR,RESEARCH,LEGAL,CONFERENCE,LOUNGE,PRESENTATION",
    val showLabels: Boolean = true,
    val cameraPreset: String = "OVERVIEW",
    val godotModuleEnabled: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "backup_metadata")
data class BackupMetadataEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val fileName: String,
    val sizeBytes: Long,
    val departmentCount: Int,
    val employeeCount: Int,
    val projectCount: Int,
    val taskCount: Int,
    val messageCount: Int,
    val deliverableCount: Int,
    val checksumSha256: String,
    val createdAt: Long = System.currentTimeMillis()
)

// ==================== M3 Entities ====================

@Entity(
    tableName = "ceo_plans",
    indices = [Index("companyId"), Index("conversationId"), Index("projectId"), Index("status")]
)
data class CeoPlanEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val conversationId: String,
    val projectId: String? = null,
    val ownerRequest: String,
    val status: String = "PROPOSED", // NEEDS_CLARIFICATION, PROPOSED, APPROVED, EXECUTING, REVIEW, COMPLETED, CANCELLED
    val summary: String = "",
    val reasoningSummary: String = "",
    val clarificationQuestionsJson: String = "[]",
    val extractedObjective: String = "",
    val extractedConstraints: String = "",
    val extractedDeadline: String = "",
    val executionOrigin: String = ExecutionOrigin.NONE.name,
    val providerId: String = "",
    val modelId: String = "",
    val fallbackUsed: Boolean = false,
    val fallbackReason: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "ceo_plan_steps",
    indices = [Index("planId"), Index("departmentId"), Index("assigneeId"), Index("taskId")]
)
data class CeoPlanStepEntity(
    @PrimaryKey val id: String,
    val planId: String,
    val stepOrder: Int,
    val title: String,
    val objective: String,
    val departmentId: String,
    val assigneeId: String,
    val dependsOnStepIdsCsv: String = "",
    val expectedFormat: String = "MD",
    val requiredToolsCsv: String = "",
    val requiresApproval: Boolean = false,
    val approvalActionType: String? = null,
    val taskId: String? = null,
    val status: String = "PENDING", // PENDING, DELEGATED, COMPLETED, FAILED, CANCELLED, BLOCKED
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "deliverable_versions",
    indices = [Index("deliverableId"), Index("createdByEmployeeId")]
)
data class DeliverableVersionEntity(
    @PrimaryKey val id: String,
    val deliverableId: String,
    val versionNumber: Int,
    val format: String,
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val executionOrigin: String = ExecutionOrigin.NONE.name,
    val validationStatus: String = "PENDING", // PENDING, VALID, INVALID
    val validationNotes: String = "",
    val createdByEmployeeId: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "agent_performance_records",
    indices = [Index("companyId"), Index("employeeId"), Index("taskId")]
)
data class AgentPerformanceRecordEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val employeeId: String,
    val taskId: String,
    val executionOrigin: String,
    val outcome: String, // VERIFIED, REVISION_REQUESTED, FAILED, CANCELLED
    val qualityScore: Int = 0,
    val validationPassed: Boolean = false,
    val durationMs: Long = 0L,
    val tokenCount: Int = 0,
    val estimatedCostUsd: Double = 0.0,
    val notes: String = "",
    val recordedAt: Long = System.currentTimeMillis()
)



/** Normalized participant membership for M5 conversations. */
@Entity(
    tableName = "conversation_members",
    primaryKeys = ["conversationId", "participantId"],
    indices = [Index("participantId"), Index("membershipStatus"), Index("lastReadAt")]
)
data class ConversationMemberEntity(
    val conversationId: String,
    val participantId: String,
    val participantType: String,
    val memberRole: String = "MEMBER",
    val joinedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long = 0L,
    val isMuted: Boolean = false,
    val isArchived: Boolean = false,
    val membershipStatus: String = "ACTIVE"
)

@Entity(
    tableName = "message_reactions",
    primaryKeys = ["messageId", "participantId", "reaction"],
    indices = [Index("messageId"), Index("participantId")]
)
data class MessageReactionEntity(
    val messageId: String,
    val participantId: String,
    val reaction: String,
    val createdAt: Long = System.currentTimeMillis()
)

// ==================== M9 Autonomous Workforce Entities ====================

@Entity(
    tableName = "collaboration_teams",
    indices = [Index("companyId"), Index("projectId"), Index("status")]
)
data class CollaborationTeamEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val purpose: String,
    val projectId: String? = null,
    val leadEmployeeId: String? = null,
    val status: String = "ACTIVE", // ACTIVE, COMPLETED, DISSOLVED
    val isTemporary: Boolean = true,
    val createdByEmployeeId: String,
    val createdAt: Long = System.currentTimeMillis(),
    val dissolvedAt: Long? = null
)

@Entity(
    tableName = "collaboration_team_members",
    primaryKeys = ["teamId", "employeeId"],
    indices = [Index("employeeId"), Index("departmentId")]
)
data class CollaborationTeamMemberEntity(
    val teamId: String,
    val employeeId: String,
    val teamRole: String = "CONTRIBUTOR", // LEAD, CONTRIBUTOR, REVIEWER, ADVISOR
    val departmentId: String,
    val joinedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "delegation_policies",
    indices = [Index("companyId"), Index("departmentId")]
)
data class DelegationPolicyEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val departmentId: String? = null,
    val fromSeniority: String, // C_LEVEL, DIRECTOR, MANAGER, SENIOR, SPECIALIST
    val canDelegateCrossDepartment: Boolean = false,
    val maxActiveTasksPerAssignee: Int = 5,
    val requireIndependentReview: Boolean = false,
    val allowTemporaryTeams: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "discussions",
    indices = [Index("companyId"), Index("conversationId"), Index("projectId"), Index("taskId"), Index("status")]
)
data class DiscussionEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val objective: String,
    val conversationId: String? = null,
    val teamId: String? = null,
    val projectId: String? = null,
    val taskId: String? = null,
    val initiatorEmployeeId: String,
    val escalationTargetId: String? = null,
    val status: String = "OPEN", // OPEN, IN_PROGRESS, CONSENSUS_REACHED, ESCALATED, CLOSED, CANCELLED
    val currentRound: Int = 0,
    val maxRounds: Int = 3,
    val maxTokenBudget: Int = 4000,
    val tokensUsed: Int = 0,
    val timeoutMs: Long = 30_000L,
    val maxRetries: Int = 1,
    val consensusThreshold: Float = 0.67f,
    val consensusSummary: String = "",
    val minorityOpinionsJson: String = "[]",
    val finalDecision: String = "",
    val startedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val closedAt: Long? = null
)

@Entity(
    tableName = "discussion_participants",
    primaryKeys = ["discussionId", "employeeId"],
    indices = [Index("employeeId"), Index("departmentId")]
)
data class DiscussionParticipantEntity(
    val discussionId: String,
    val employeeId: String,
    val departmentId: String,
    val roleInDiscussion: String = "CONTRIBUTOR", // MODERATOR, CONTRIBUTOR, REVIEWER, FINANCE_CHECK, OBSERVER
    val stance: String = "NEUTRAL", // SUPPORT, OPPOSE, CONCERN, NEUTRAL
    val joinedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "discussion_contributions",
    indices = [Index("discussionId"), Index("employeeId"), Index("roundNumber")]
)
data class DiscussionContributionEntity(
    @PrimaryKey val id: String,
    val discussionId: String,
    val roundNumber: Int,
    val employeeId: String,
    val departmentId: String,
    val contributionType: String, // PROPOSAL, EVIDENCE, CHALLENGE, SUPPORT, BUDGET_CHECK, REVISION, SYNTHESIS, ESCALATION
    val stance: String = "NEUTRAL", // SUPPORT, OPPOSE, CONCERN, NEUTRAL
    val content: String,
    val evidenceRef: String = "",
    val tokenEstimate: Int = 0,
    val executionOrigin: String = "DETERMINISTIC_OFFLINE", // REAL_LOCAL_LLM, REMOTE_LLM, DETERMINISTIC_OFFLINE
    val providerId: String = "",
    val modelId: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "knowledge_versions",
    indices = [Index("memoryId"), Index("versionNumber")]
)
data class KnowledgeVersionEntity(
    @PrimaryKey val id: String,
    val memoryId: String,
    val versionNumber: Int,
    val title: String,
    val content: String,
    val editedByEmployeeId: String,
    val changeNote: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "department_model_policies",
    indices = [Index("companyId")]
)
data class DepartmentModelPolicyEntity(
    @PrimaryKey val departmentId: String,
    val companyId: String,
    val preferredProviderId: String = "",
    val preferredModelId: String = "",
    val allowRemoteLlm: Boolean = true,
    val allowDeterministicFallback: Boolean = true,
    val monthlyBudgetUsd: Double = 0.0,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "collaboration_limits")
data class CollaborationLimitsEntity(
    @PrimaryKey val companyId: String,
    val maxDiscussionRounds: Int = 3,
    val maxDiscussionTokens: Int = 4000,
    val discussionTimeoutMs: Long = 30_000L,
    val maxDiscussionRetries: Int = 1,
    val maxConcurrentAgents: Int = 2,
    val consensusThreshold: Float = 0.67f,
    val maxDiscussionQueueSize: Int = 20,
    val updatedAt: Long = System.currentTimeMillis()
)

// ==================== M10 Autonomous Operations & Workflow Entities ====================

enum class WorkflowStatus {
    DRAFT,
    READY,
    RUNNING,
    WAITING,
    PAUSED,
    BLOCKED,
    REVIEW,
    COMPLETED,
    FAILED,
    CANCELLED;

    companion object {
        fun fromRaw(raw: String): WorkflowStatus =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: DRAFT
    }
}

enum class ToolExecutionStatus {
    SUCCESS,
    FAILED,
    DENIED,
    NEEDS_APPROVAL,
    TIMEOUT,
    CANCELLED
}

enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    companion object {
        fun fromRaw(raw: String): RiskLevel =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

enum class ReviewVerdict {
    APPROVED,
    REVISION_REQUIRED,
    REJECTED,
    ESCALATED
}

@Entity(
    tableName = "workflows",
    indices = [
        Index("companyId"),
        Index("projectId"),
        Index("status"),
        Index("templateId"),
        Index(value = ["idempotencyKey"], unique = true)
    ]
)
data class WorkflowEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val projectId: String? = null,
    val templateId: String? = null,
    val title: String,
    val objective: String,
    val ownerActorId: String = CompanySeeder.OWNER_ID,
    val leadEmployeeId: String? = null,
    val status: String = WorkflowStatus.DRAFT.name,
    val executionMode: String = "SEQUENTIAL", // SEQUENTIAL, PARALLEL, MIXED
    val priority: String = "MEDIUM",
    val idempotencyKey: String? = null,
    val maxRetries: Int = 2,
    val retryCount: Int = 0,
    val timeoutMs: Long = 120_000L,
    val executionOrigin: String = ExecutionOrigin.NONE.name,
    val failureReason: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val startedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
)

@Entity(
    tableName = "workflow_steps",
    indices = [
        Index("workflowId"),
        Index("taskId"),
        Index("departmentId"),
        Index("assigneeId"),
        Index("status"),
        Index(value = ["idempotencyKey"], unique = true)
    ]
)
data class WorkflowStepEntity(
    @PrimaryKey val id: String,
    val workflowId: String,
    val stepKey: String,
    val stepOrder: Int,
    val title: String,
    val objective: String,
    val departmentId: String,
    val assigneeId: String? = null,
    val reviewerId: String? = null,
    val taskId: String? = null,
    val deliverableId: String? = null,
    val toolId: String = "",
    val toolParamsJson: String = "{}",
    val dependsOnStepKeysCsv: String = "",
    val conditionExpression: String = "", // e.g., "ALWAYS", "STEP_PASSED:key", "HAS_DELIVERABLE:key"
    val parallelGroup: String = "",
    val isMandatory: Boolean = true,
    val requiresApproval: Boolean = false,
    val approvalActionType: String? = null,
    val approvalId: String? = null,
    val riskLevel: String = RiskLevel.LOW.name,
    val expectedFormat: String = "MD",
    val requiredPermissionsCsv: String = "",
    val status: String = WorkflowStatus.DRAFT.name,
    val idempotencyKey: String? = null,
    val retryCount: Int = 0,
    val maxRetries: Int = 2,
    val timeoutMs: Long = 60_000L,
    val executionOrigin: String = ExecutionOrigin.NONE.name,
    val outputSummary: String = "",
    val lastError: String = "",
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "tool_executions",
    indices = [
        Index("companyId"),
        Index("workflowId"),
        Index("stepId"),
        Index("toolId"),
        Index("agentId"),
        Index("status"),
        Index("executedAt")
    ]
)
data class ToolExecutionEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val workflowId: String? = null,
    val stepId: String? = null,
    val taskId: String? = null,
    val toolId: String,
    val agentId: String,
    val riskLevel: String = RiskLevel.LOW.name,
    val executionMode: String = "LOCAL_DETERMINISTIC", // LOCAL_DETERMINISTIC, LOCAL_FILE, REMOTE_PROVIDER
    val status: String = ToolExecutionStatus.SUCCESS.name,
    val inputHash: String = "",
    val inputPreview: String = "",
    val outputSummary: String = "",
    val errorMessage: String = "",
    val approvalId: String? = null,
    val durationMs: Long = 0L,
    val retryAttempt: Int = 0,
    val executedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "approval_policies",
    indices = [Index("companyId"), Index("actionCategory")]
)
data class ApprovalPolicyEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val actionCategory: String, // READ_INTERNAL, CREATE_INTERNAL_DOC, MODIFY_RECORD, EXTERNAL_COMM, FINANCIAL_TX, DELETE_RECORD, SECURITY_CHANGE, ADMIN_CHANGE
    val riskLevel: String = RiskLevel.MEDIUM.name,
    val requiresOwnerApproval: Boolean = false,
    val allowedRolesCsv: String = "OWNER,C_LEVEL,DIRECTOR,MANAGER,SENIOR,SPECIALIST",
    val expirationMinutes: Int = 1440,
    val description: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "workflow_templates",
    indices = [Index("companyId"), Index("category")]
)
data class WorkflowTemplateEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val name: String,
    val category: String, // MARKETING_CAMPAIGN, CUSTOMER_ONBOARDING, FINANCIAL_REPORTING, CUSTOM
    val description: String,
    val stepsSpecJson: String, // JSON array of customizable step blueprints (no fabricated business data)
    val isBuiltIn: Boolean = false,
    val versionNumber: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "deliverable_reviews",
    indices = [Index("deliverableId"), Index("workflowId"), Index("reviewerId"), Index("verdict")]
)
data class DeliverableReviewEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val deliverableId: String,
    val deliverableVersion: Int = 1,
    val workflowId: String? = null,
    val stepId: String? = null,
    val authorId: String,
    val reviewerId: String,
    val verdict: String, // APPROVED, REVISION_REQUIRED, REJECTED, ESCALATED
    val checksJson: String = "{}", // completeness, accuracy, consistency, formatting, sources, requirements, security
    val feedback: String = "",
    val minorityOpinionsJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "learning_records",
    indices = [Index("companyId"), Index("departmentId"), Index("reviewStatus"), Index("workflowId")]
)
data class LearningRecordEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val workflowId: String? = null,
    val departmentId: String? = null,
    val title: String,
    val category: String, // WORKFLOW_OUTCOME, PROCEDURE, VERIFIED_FINDING, LESSON_LEARNED, OPERATIONAL_ISSUE, TEMPLATE
    val content: String,
    val ownerEmployeeId: String,
    val sourceRef: String = "",
    val accessLevel: String = "COMPANY", // OWNER_ONLY, EXECUTIVE, DEPARTMENT, COMPANY
    val reviewStatus: String = "PENDING_REVIEW", // PENDING_REVIEW, APPROVED, REJECTED
    val approvedById: String? = null,
    val promotedMemoryId: String? = null,
    val versionNumber: Int = 1,
    val expiresAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)


