package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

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
    version = 1,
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

        fun getInstance(context: Context): SardenaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SardenaDatabase::class.java,
                    "sardena_ops.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
