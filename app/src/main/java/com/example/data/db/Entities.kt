package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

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
    val accessory: String = "NONE", // CROWN, GLASSES, HEADSET, BADGE, BRIEFCASE, NONE
    val jobDescription: String = "",
    val personalityProfile: String = "Analytical, structured, candid.",
    val systemInstructions: String = "",
    val skillsCsv: String = "",
    val knowledgeScope: String = "DEPARTMENT", // INDIVIDUAL, DEPARTMENT, COMPANY
    val toolsCsv: String = "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE",
    val permissionsCsv: String = "STANDARD", // STANDARD, APPROVAL_REQUIRED, EXECUTIVE
    val modelId: String = "local-deterministic-v1",
    val modelProfile: String = "GENERAL", // GENERAL, CODING, FINANCE, RESEARCH, WRITING, LIGHTWEIGHT
    val temperature: Float = 0.3f,
    val maxIterations: Int = 5,
    val status: String = "ACTIVE", // ACTIVE, WORKING, MEETING, WAITING, NEEDS_APPROVAL, SUSPENDED, ARCHIVED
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
    val notes: String = ""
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
    val profile: String, // GENERAL, CODING, FINANCE, RESEARCH, WRITING, LIGHTWEIGHT
    val licenseName: String,
    val commercialUseAllowed: Boolean = true,
    val sizeMb: Int = 0,
    val minRamGb: Int = 2,
    val downloadStatus: String = "AVAILABLE_LOCAL", // AVAILABLE_LOCAL, REMOTE_API, CATALOG_ONLY, VERIFIED_FILE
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
    val status: String = "PLANNING", // PLANNING, ACTIVE, REVIEW, COMPLETED, PAUSED, CANCELLED
    val priority: String = "MEDIUM", // LOW, MEDIUM, HIGH, CRITICAL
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
    indices = [Index("projectId"), Index("departmentId"), Index("assigneeId"), Index("status")]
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
    val priority: String = "MEDIUM", // LOW, MEDIUM, HIGH, CRITICAL
    val status: String = "TODO", // TODO, IN_PROGRESS, WAITING, REVIEW, NEEDS_APPROVAL, DONE, FAILED, CANCELLED
    val requiresApproval: Boolean = false,
    val approvalActionType: String? = null,
    val resultSummary: String = "",
    val retryCount: Int = 0,
    val maxRetries: Int = 2,
    val dueAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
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
    indices = [Index("taskId"), Index("employeeId")]
)
data class TaskExecutionEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val employeeId: String,
    val modelId: String,
    val status: String, // RUNNING, SUCCEEDED, FAILED, CANCELLED, ESCALATED
    val inputPrompt: String,
    val outputText: String,
    val errorText: String = "",
    val durationMs: Long = 0L,
    val tokenEstimate: Int = 0,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null
)

@Entity(
    tableName = "conversations",
    indices = [Index("companyId"), Index("departmentId"), Index("projectId")]
)
data class ConversationEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val conversationType: String, // OWNER_CEO, PRIVATE, DEPT_GROUP, CROSS_DEPT, EXEC_MEETING, ANNOUNCEMENT, TASK_THREAD
    val departmentId: String? = null,
    val projectId: String? = null,
    val taskId: String? = null,
    val participantIdsCsv: String,
    val lastMessagePreview: String = "",
    val lastMessageAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    indices = [Index("conversationId"), Index("senderId"), Index("timestamp")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val senderId: String,
    val senderName: String,
    val recipientId: String,
    val messageType: String, // TEXT, DELEGATION, RESULT, ESCALATION, MEETING_NOTE, ANNOUNCEMENT
    val body: String,
    val relatedTaskId: String? = null,
    val relatedProjectId: String? = null,
    val attachmentDeliverableId: String? = null,
    val deliveryStatus: String = "DELIVERED", // SENT, DELIVERED, READ
    val timestamp: Long = System.currentTimeMillis()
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
    val status: String = "SCHEDULED", // SCHEDULED, ACTIVE, COMPLETED, CANCELLED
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
    val format: String, // TXT, MD, CSV, XLSX, PDF, JSON, HTML
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val createdByEmployeeId: String,
    val departmentId: String? = null,
    val projectId: String? = null,
    val taskId: String? = null,
    val summary: String = "",
    val sha256: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "company_memory",
    indices = [Index("companyId"), Index("category")]
)
data class CompanyMemoryEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val title: String,
    val category: String, // POLICY, PROCEDURE, DECISION, RESEARCH, PROJECT, NOTE, DELIVERABLE
    val content: String,
    val accessLevel: String = "COMPANY", // COMPANY, EXECUTIVE, OWNER_ONLY
    val sourceRef: String = "",
    val isArchived: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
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
    val automationType: String, // DAILY_BRIEFING, DEADLINE_CHECK, RECURRING_REPORT, APPROVAL_REMINDER, RETRY_MONITOR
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
    val category: String, // PROJECT_DONE, APPROVAL_PENDING, TASK_FAILED, FINANCE, OPPORTUNITY, DEPT_ALERT, BRIEFING
    val title: String,
    val body: String,
    val relatedId: String? = null,
    val isRead: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "approvals",
    indices = [Index("companyId"), Index("status")]
)
data class ApprovalEntity(
    @PrimaryKey val id: String,
    val companyId: String,
    val requestedByEmployeeId: String,
    val actionType: String, // EXTERNAL_EMAIL, PUBLISH_CONTENT, FINANCIAL_TX, DELETE_RECORD, SECURITY_CHANGE, INSTALL_TOOL, HIRE_BUDGET
    val title: String,
    val justification: String,
    val riskLevel: String = "HIGH", // MEDIUM, HIGH, CRITICAL
    val relatedTaskId: String? = null,
    val status: String = "PENDING", // PENDING, APPROVED, REJECTED
    val ownerDecisionNote: String = "",
    val requestedAt: Long = System.currentTimeMillis(),
    val decidedAt: Long? = null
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
    val severity: String = "INFO", // INFO, WARN, CRITICAL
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
    val renderMode: String = "BALANCED", // PERFORMANCE, BALANCED, HIGH_QUALITY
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
