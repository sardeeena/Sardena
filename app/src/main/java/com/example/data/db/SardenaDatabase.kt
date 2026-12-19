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
        BackupMetadataEntity::class
    ],
    version = 2,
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

        fun getInstance(context: Context): SardenaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SardenaDatabase::class.java,
                    "sardena_ops.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
