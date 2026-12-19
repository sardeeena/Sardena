package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        OwnerEntity::class,
        CompanyEntity::class,
        DepartmentEntity::class,
        EmployeeRoleEntity::class,
        EmployeeEntity::class,
        ReportingRelationshipEntity::class,
        AiProviderEntity::class,
        AiModelEntity::class,
        ProjectEntity::class,
        ProjectMemberEntity::class,
        TaskEntity::class,
        TaskDependencyEntity::class,
        TaskAssignmentEntity::class,
        TaskExecutionEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        MeetingEntity::class,
        DeliverableEntity::class,
        CompanyMemoryEntity::class,
        DepartmentMemoryEntity::class,
        EmployeeMemoryEntity::class,
        AutomationEntity::class,
        AppNotificationEntity::class,
        ApprovalEntity::class,
        AuditLogEntity::class,
        BudgetEntity::class,
        ModelUsageEntity::class,
        OfficeConfigurationEntity::class,
        BackupMetadataEntity::class,
        CeoPlanEntity::class,
        CeoPlanStepEntity::class,
        DeliverableVersionEntity::class,
        AgentPerformanceRecordEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class SardenaDatabase : RoomDatabase() {
    abstract fun ownerDao(): OwnerDao
    abstract fun companyDao(): CompanyDao
    abstract fun departmentDao(): DepartmentDao
    abstract fun employeeDao(): EmployeeDao
    abstract fun relationshipDao(): RelationshipDao
    abstract fun aiRegistryDao(): AiRegistryDao
    abstract fun projectDao(): ProjectDao
    abstract fun taskDao(): TaskDao
    abstract fun communicationDao(): CommunicationDao
    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun governanceDao(): GovernanceDao
    abstract fun ceoDao(): CeoDao

    companion object {
        @Volatile
        private var INSTANCE: SardenaDatabase? = null

        /**
         * Explicit non-destructive migration from v1 to v2.
         * Preserves every existing Owner, Company, Department, Employee, Project,
         * Task, Message, Deliverable, Memory, Approval, and Audit record.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // ai_providers health columns
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN healthStatus TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN lastCheckedAt INTEGER")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN lastSuccessAt INTEGER")
                db.execSQL("ALTER TABLE ai_providers ADD COLUMN lastError TEXT NOT NULL DEFAULT ''")

                // tasks execution integrity columns
                db.execSQL("ALTER TABLE tasks ADD COLUMN idempotencyKey TEXT")
                db.execSQL("ALTER TABLE tasks ADD COLUMN executionOrigin TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE tasks ADD COLUMN outputVersion INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE tasks ADD COLUMN startedAt INTEGER")
                db.execSQL("ALTER TABLE tasks ADD COLUMN lastError TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN nextRetryAt INTEGER")
                db.execSQL("ALTER TABLE tasks ADD COLUMN timeoutMs INTEGER NOT NULL DEFAULT 60000")
                db.execSQL("ALTER TABLE tasks ADD COLUMN fallbackUsed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN fallbackReason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN approvalId TEXT")
                db.execSQL("ALTER TABLE tasks ADD COLUMN executionCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN actionPayloadJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN actionPayloadHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_tasks_idempotencyKey ON tasks(idempotencyKey)")

                // Normalize legacy v1 task status names to M2 TaskStatus enum names
                db.execSQL("UPDATE tasks SET status = 'QUEUED' WHERE status = 'TODO'")
                db.execSQL("UPDATE tasks SET status = 'PAUSED' WHERE status = 'WAITING'")
                db.execSQL("UPDATE tasks SET status = 'WAITING_FOR_APPROVAL' WHERE status = 'NEEDS_APPROVAL'")
                db.execSQL("UPDATE tasks SET status = 'COMPLETED' WHERE status = 'DONE'")

                // task_executions provenance columns
                db.execSQL("ALTER TABLE task_executions ADD COLUMN attemptNumber INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE task_executions ADD COLUMN executionOrigin TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE task_executions ADD COLUMN providerId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE task_executions ADD COLUMN fallbackUsed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE task_executions ADD COLUMN fallbackReason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE task_executions ADD COLUMN idempotencyKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_task_executions_idempotencyKey ON task_executions(idempotencyKey)")

                // approvals cryptographic binding columns
                db.execSQL("ALTER TABLE approvals ADD COLUMN actionPayloadJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE approvals ADD COLUMN actionPayloadHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE approvals ADD COLUMN requestVersion INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE approvals ADD COLUMN expiresAt INTEGER")
                db.execSQL("ALTER TABLE approvals ADD COLUMN revokedAt INTEGER")
                db.execSQL("ALTER TABLE approvals ADD COLUMN executedAt INTEGER")
                db.execSQL("ALTER TABLE approvals ADD COLUMN executionStatus TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_approvals_relatedTaskId ON approvals(relatedTaskId)")
            }
        }

        /**
         * Explicit non-destructive migration from v2 to v3 (M3).
         * Adds CEO plans, plan steps, deliverable versions, agent performance records,
         * and additive provenance/validation/thread columns while preserving all v2 records.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // task_executions additive M3 columns
                db.execSQL("ALTER TABLE task_executions ADD COLUMN validationStatus TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("ALTER TABLE task_executions ADD COLUMN validationNotes TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE task_executions ADD COLUMN estimatedCostUsd REAL NOT NULL DEFAULT 0.0")

                // messages additive M3 columns
                db.execSQL("ALTER TABLE messages ADD COLUMN senderRole TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE messages ADD COLUMN threadType TEXT NOT NULL DEFAULT 'CHAT'")

                // deliverables additive M3 columns
                db.execSQL("ALTER TABLE deliverables ADD COLUMN executionOrigin TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE deliverables ADD COLUMN validationStatus TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("ALTER TABLE deliverables ADD COLUMN validationNotes TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE deliverables ADD COLUMN currentVersion INTEGER NOT NULL DEFAULT 1")

                // ceo_plans
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS ceo_plans (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        conversationId TEXT NOT NULL,
                        projectId TEXT,
                        ownerRequest TEXT NOT NULL,
                        status TEXT NOT NULL DEFAULT 'PROPOSED',
                        summary TEXT NOT NULL DEFAULT '',
                        reasoningSummary TEXT NOT NULL DEFAULT '',
                        clarificationQuestionsJson TEXT NOT NULL DEFAULT '[]',
                        extractedObjective TEXT NOT NULL DEFAULT '',
                        extractedConstraints TEXT NOT NULL DEFAULT '',
                        extractedDeadline TEXT NOT NULL DEFAULT '',
                        executionOrigin TEXT NOT NULL DEFAULT 'NONE',
                        providerId TEXT NOT NULL DEFAULT '',
                        modelId TEXT NOT NULL DEFAULT '',
                        fallbackUsed INTEGER NOT NULL DEFAULT 0,
                        fallbackReason TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plans_companyId ON ceo_plans(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plans_conversationId ON ceo_plans(conversationId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plans_projectId ON ceo_plans(projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plans_status ON ceo_plans(status)")

                // ceo_plan_steps
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS ceo_plan_steps (
                        id TEXT NOT NULL PRIMARY KEY,
                        planId TEXT NOT NULL,
                        stepOrder INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        objective TEXT NOT NULL,
                        departmentId TEXT NOT NULL,
                        assigneeId TEXT NOT NULL,
                        dependsOnStepIdsCsv TEXT NOT NULL DEFAULT '',
                        expectedFormat TEXT NOT NULL DEFAULT 'MD',
                        requiredToolsCsv TEXT NOT NULL DEFAULT '',
                        requiresApproval INTEGER NOT NULL DEFAULT 0,
                        approvalActionType TEXT,
                        taskId TEXT,
                        status TEXT NOT NULL DEFAULT 'PENDING',
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plan_steps_planId ON ceo_plan_steps(planId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plan_steps_departmentId ON ceo_plan_steps(departmentId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plan_steps_assigneeId ON ceo_plan_steps(assigneeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ceo_plan_steps_taskId ON ceo_plan_steps(taskId)")

                // deliverable_versions
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS deliverable_versions (
                        id TEXT NOT NULL PRIMARY KEY,
                        deliverableId TEXT NOT NULL,
                        versionNumber INTEGER NOT NULL,
                        format TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        sha256 TEXT NOT NULL,
                        executionOrigin TEXT NOT NULL DEFAULT 'NONE',
                        validationStatus TEXT NOT NULL DEFAULT 'PENDING',
                        validationNotes TEXT NOT NULL DEFAULT '',
                        createdByEmployeeId TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_deliverable_versions_deliverableId ON deliverable_versions(deliverableId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_deliverable_versions_createdByEmployeeId ON deliverable_versions(createdByEmployeeId)")

                // agent_performance_records
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS agent_performance_records (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        employeeId TEXT NOT NULL,
                        taskId TEXT NOT NULL,
                        executionOrigin TEXT NOT NULL,
                        outcome TEXT NOT NULL,
                        qualityScore INTEGER NOT NULL DEFAULT 0,
                        validationPassed INTEGER NOT NULL DEFAULT 0,
                        durationMs INTEGER NOT NULL DEFAULT 0,
                        tokenCount INTEGER NOT NULL DEFAULT 0,
                        estimatedCostUsd REAL NOT NULL DEFAULT 0.0,
                        notes TEXT NOT NULL DEFAULT '',
                        recordedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_performance_records_companyId ON agent_performance_records(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_performance_records_employeeId ON agent_performance_records(employeeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_performance_records_taskId ON agent_performance_records(taskId)")
            }
        }


        /**
         * Non-destructive M3.1 migration: persist task-level required tool capabilities.
         * Existing tasks remain backward-compatible with an empty requirement set.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN requiredToolsCsv TEXT NOT NULL DEFAULT ''")
            }
        }

        fun getInstance(context: Context): SardenaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SardenaDatabase::class.java,
                    "sardena_ops.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
