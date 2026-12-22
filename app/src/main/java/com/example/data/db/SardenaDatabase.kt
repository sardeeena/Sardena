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
        ConversationMemberEntity::class,
        MessageReactionEntity::class,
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
        AgentPerformanceRecordEntity::class,
        CollaborationTeamEntity::class,
        CollaborationTeamMemberEntity::class,
        DelegationPolicyEntity::class,
        DiscussionEntity::class,
        DiscussionParticipantEntity::class,
        DiscussionContributionEntity::class,
        KnowledgeVersionEntity::class,
        DepartmentModelPolicyEntity::class,
        CollaborationLimitsEntity::class,
        WorkflowEntity::class,
        WorkflowStepEntity::class,
        ToolExecutionEntity::class,
        ApprovalPolicyEntity::class,
        WorkflowTemplateEntity::class,
        DeliverableReviewEntity::class,
        LearningRecordEntity::class
    ],
    version = 7,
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
    abstract fun m9Dao(): M9CollaborationDao
    abstract fun m10Dao(): M10OperationsDao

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


        /** M5: normalized membership and reactions; legacy messages remain untouched. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS conversation_members (
                        conversationId TEXT NOT NULL,
                        participantId TEXT NOT NULL,
                        participantType TEXT NOT NULL,
                        memberRole TEXT NOT NULL DEFAULT 'MEMBER',
                        joinedAt INTEGER NOT NULL,
                        lastReadAt INTEGER NOT NULL DEFAULT 0,
                        isMuted INTEGER NOT NULL DEFAULT 0,
                        isArchived INTEGER NOT NULL DEFAULT 0,
                        membershipStatus TEXT NOT NULL DEFAULT 'ACTIVE',
                        PRIMARY KEY(conversationId, participantId)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_members_participantId ON conversation_members(participantId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_members_membershipStatus ON conversation_members(membershipStatus)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_members_lastReadAt ON conversation_members(lastReadAt)")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS message_reactions (
                        messageId TEXT NOT NULL,
                        participantId TEXT NOT NULL,
                        reaction TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        PRIMARY KEY(messageId, participantId, reaction)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_message_reactions_messageId ON message_reactions(messageId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_message_reactions_participantId ON message_reactions(participantId)")

                db.execSQL("ALTER TABLE messages ADD COLUMN replyToMessageId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN editedAt INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN deletedAt INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN mentionedParticipantIdsCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_replyToMessageId ON messages(replyToMessageId)")

                db.query("SELECT id, companyId, participantIdsCsv, lastMessageAt FROM conversations").use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow("id")
                    val companyCol = cursor.getColumnIndexOrThrow("companyId")
                    val participantsCol = cursor.getColumnIndexOrThrow("participantIdsCsv")
                    val timeCol = cursor.getColumnIndexOrThrow("lastMessageAt")
                    while (cursor.moveToNext()) {
                        val conversationId = cursor.getString(idCol)
                        val companyId = cursor.getString(companyCol)
                        val rawParticipants = cursor.getString(participantsCol)
                            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        val participants = if ("ALL" in rawParticipants) {
                            val ids = mutableListOf("owner-human-primary")
                            db.query("SELECT id FROM employees WHERE companyId = ? AND status = 'ACTIVE'", arrayOf(companyId)).use { employeeCursor ->
                                val employeeIdCol = employeeCursor.getColumnIndexOrThrow("id")
                                while (employeeCursor.moveToNext()) ids.add(employeeCursor.getString(employeeIdCol))
                            }
                            ids.distinct()
                        } else rawParticipants
                        val joinedAt = cursor.getLong(timeCol)
                        participants.forEach { participantId ->
                            val type = if (participantId == "owner-human-primary") "OWNER" else "EMPLOYEE"
                            val role = if (type == "OWNER") "OWNER" else "MEMBER"
                            db.execSQL(
                                "INSERT OR IGNORE INTO conversation_members (conversationId, participantId, participantType, memberRole, joinedAt, lastReadAt, isMuted, isArchived, membershipStatus) VALUES (?, ?, ?, ?, ?, 0, 0, 0, 'ACTIVE')",
                                arrayOf(conversationId, participantId, type, role, joinedAt)
                            )
                        }
                    }
                }
            }
        }

        /**
         * Forward-only non-destructive M9 migration (v5 -> v6).
         * Preserves every existing M1-M8 row while adding autonomous communication metadata,
         * multi-agent discussions, temporary teams, delegation policies, knowledge versioning,
         * department model policies, and collaboration limits.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Additive task review/blocker/escalation columns
                db.execSQL("ALTER TABLE tasks ADD COLUMN reviewerEmployeeId TEXT")
                db.execSQL("ALTER TABLE tasks ADD COLUMN requiresIndependentReview INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN blockerReason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tasks ADD COLUMN escalationTargetId TEXT")

                // Additive conversation metadata
                db.execSQL("ALTER TABLE conversations ADD COLUMN isTemporary INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversations ADD COLUMN purpose TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversations ADD COLUMN expiresAt INTEGER")

                // Additive message metadata
                db.execSQL("ALTER TABLE messages ADD COLUMN priority TEXT NOT NULL DEFAULT 'NORMAL'")
                db.execSQL("ALTER TABLE messages ADD COLUMN relatedDeliverableId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN discussionId TEXT")

                // Additive company_memory governance & versioning columns
                db.execSQL("ALTER TABLE company_memory ADD COLUMN ownerEmployeeId TEXT")
                db.execSQL("ALTER TABLE company_memory ADD COLUMN versionNumber INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE company_memory ADD COLUMN topicKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE company_memory ADD COLUMN expiresAt INTEGER")
                db.execSQL("ALTER TABLE company_memory ADD COLUMN reviewDueAt INTEGER")

                // collaboration_teams
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS collaboration_teams (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        purpose TEXT NOT NULL,
                        projectId TEXT,
                        leadEmployeeId TEXT,
                        status TEXT NOT NULL DEFAULT 'ACTIVE',
                        isTemporary INTEGER NOT NULL DEFAULT 1,
                        createdByEmployeeId TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        dissolvedAt INTEGER
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_collaboration_teams_companyId ON collaboration_teams(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_collaboration_teams_projectId ON collaboration_teams(projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_collaboration_teams_status ON collaboration_teams(status)")

                // collaboration_team_members
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS collaboration_team_members (
                        teamId TEXT NOT NULL,
                        employeeId TEXT NOT NULL,
                        teamRole TEXT NOT NULL DEFAULT 'CONTRIBUTOR',
                        departmentId TEXT NOT NULL,
                        joinedAt INTEGER NOT NULL,
                        PRIMARY KEY(teamId, employeeId)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_collaboration_team_members_employeeId ON collaboration_team_members(employeeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_collaboration_team_members_departmentId ON collaboration_team_members(departmentId)")

                // delegation_policies
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS delegation_policies (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        departmentId TEXT,
                        fromSeniority TEXT NOT NULL,
                        canDelegateCrossDepartment INTEGER NOT NULL DEFAULT 0,
                        maxActiveTasksPerAssignee INTEGER NOT NULL DEFAULT 5,
                        requireIndependentReview INTEGER NOT NULL DEFAULT 0,
                        allowTemporaryTeams INTEGER NOT NULL DEFAULT 1,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_delegation_policies_companyId ON delegation_policies(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_delegation_policies_departmentId ON delegation_policies(departmentId)")

                // discussions
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS discussions (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        objective TEXT NOT NULL,
                        conversationId TEXT,
                        teamId TEXT,
                        projectId TEXT,
                        taskId TEXT,
                        initiatorEmployeeId TEXT NOT NULL,
                        escalationTargetId TEXT,
                        status TEXT NOT NULL DEFAULT 'OPEN',
                        currentRound INTEGER NOT NULL DEFAULT 0,
                        maxRounds INTEGER NOT NULL DEFAULT 3,
                        maxTokenBudget INTEGER NOT NULL DEFAULT 4000,
                        tokensUsed INTEGER NOT NULL DEFAULT 0,
                        timeoutMs INTEGER NOT NULL DEFAULT 30000,
                        maxRetries INTEGER NOT NULL DEFAULT 1,
                        consensusThreshold REAL NOT NULL DEFAULT 0.67,
                        consensusSummary TEXT NOT NULL DEFAULT '',
                        minorityOpinionsJson TEXT NOT NULL DEFAULT '[]',
                        finalDecision TEXT NOT NULL DEFAULT '',
                        startedAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        closedAt INTEGER
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussions_companyId ON discussions(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussions_conversationId ON discussions(conversationId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussions_projectId ON discussions(projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussions_taskId ON discussions(taskId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussions_status ON discussions(status)")

                // discussion_participants
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS discussion_participants (
                        discussionId TEXT NOT NULL,
                        employeeId TEXT NOT NULL,
                        departmentId TEXT NOT NULL,
                        roleInDiscussion TEXT NOT NULL DEFAULT 'CONTRIBUTOR',
                        stance TEXT NOT NULL DEFAULT 'NEUTRAL',
                        joinedAt INTEGER NOT NULL,
                        PRIMARY KEY(discussionId, employeeId)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussion_participants_employeeId ON discussion_participants(employeeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussion_participants_departmentId ON discussion_participants(departmentId)")

                // discussion_contributions
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS discussion_contributions (
                        id TEXT NOT NULL PRIMARY KEY,
                        discussionId TEXT NOT NULL,
                        roundNumber INTEGER NOT NULL,
                        employeeId TEXT NOT NULL,
                        departmentId TEXT NOT NULL,
                        contributionType TEXT NOT NULL,
                        stance TEXT NOT NULL DEFAULT 'NEUTRAL',
                        content TEXT NOT NULL,
                        evidenceRef TEXT NOT NULL DEFAULT '',
                        tokenEstimate INTEGER NOT NULL DEFAULT 0,
                        executionOrigin TEXT NOT NULL DEFAULT 'DETERMINISTIC_OFFLINE',
                        providerId TEXT NOT NULL DEFAULT '',
                        modelId TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussion_contributions_discussionId ON discussion_contributions(discussionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussion_contributions_employeeId ON discussion_contributions(employeeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_discussion_contributions_roundNumber ON discussion_contributions(roundNumber)")

                // knowledge_versions
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS knowledge_versions (
                        id TEXT NOT NULL PRIMARY KEY,
                        memoryId TEXT NOT NULL,
                        versionNumber INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        content TEXT NOT NULL,
                        editedByEmployeeId TEXT NOT NULL,
                        changeNote TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_knowledge_versions_memoryId ON knowledge_versions(memoryId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_knowledge_versions_versionNumber ON knowledge_versions(versionNumber)")

                // department_model_policies
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS department_model_policies (
                        departmentId TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        preferredProviderId TEXT NOT NULL DEFAULT '',
                        preferredModelId TEXT NOT NULL DEFAULT '',
                        allowRemoteLlm INTEGER NOT NULL DEFAULT 1,
                        allowDeterministicFallback INTEGER NOT NULL DEFAULT 1,
                        monthlyBudgetUsd REAL NOT NULL DEFAULT 0.0,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_department_model_policies_companyId ON department_model_policies(companyId)")

                // collaboration_limits
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS collaboration_limits (
                        companyId TEXT NOT NULL PRIMARY KEY,
                        maxDiscussionRounds INTEGER NOT NULL DEFAULT 3,
                        maxDiscussionTokens INTEGER NOT NULL DEFAULT 4000,
                        discussionTimeoutMs INTEGER NOT NULL DEFAULT 30000,
                        maxDiscussionRetries INTEGER NOT NULL DEFAULT 1,
                        maxConcurrentAgents INTEGER NOT NULL DEFAULT 2,
                        consensusThreshold REAL NOT NULL DEFAULT 0.67,
                        maxDiscussionQueueSize INTEGER NOT NULL DEFAULT 20,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
            }
        }

        /**
         * Forward-only non-destructive M10 migration (v6 -> v7).
         * Adds persistent workflows, workflow steps, tool execution audit records,
         * risk-based approval policies, customizable workflow templates,
         * independent deliverable reviews, and gated organizational learning records.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS workflows (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        projectId TEXT,
                        templateId TEXT,
                        title TEXT NOT NULL,
                        objective TEXT NOT NULL,
                        ownerActorId TEXT NOT NULL DEFAULT 'owner-human-primary',
                        leadEmployeeId TEXT,
                        status TEXT NOT NULL DEFAULT 'DRAFT',
                        executionMode TEXT NOT NULL DEFAULT 'SEQUENTIAL',
                        priority TEXT NOT NULL DEFAULT 'MEDIUM',
                        idempotencyKey TEXT,
                        maxRetries INTEGER NOT NULL DEFAULT 2,
                        retryCount INTEGER NOT NULL DEFAULT 0,
                        timeoutMs INTEGER NOT NULL DEFAULT 120000,
                        executionOrigin TEXT NOT NULL DEFAULT 'NONE',
                        failureReason TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL,
                        startedAt INTEGER,
                        updatedAt INTEGER NOT NULL,
                        completedAt INTEGER
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflows_companyId ON workflows(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflows_projectId ON workflows(projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflows_status ON workflows(status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflows_templateId ON workflows(templateId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_workflows_idempotencyKey ON workflows(idempotencyKey)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS workflow_steps (
                        id TEXT NOT NULL PRIMARY KEY,
                        workflowId TEXT NOT NULL,
                        stepKey TEXT NOT NULL,
                        stepOrder INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        objective TEXT NOT NULL,
                        departmentId TEXT NOT NULL,
                        assigneeId TEXT,
                        reviewerId TEXT,
                        taskId TEXT,
                        deliverableId TEXT,
                        toolId TEXT NOT NULL DEFAULT '',
                        toolParamsJson TEXT NOT NULL DEFAULT '{}',
                        dependsOnStepKeysCsv TEXT NOT NULL DEFAULT '',
                        conditionExpression TEXT NOT NULL DEFAULT '',
                        parallelGroup TEXT NOT NULL DEFAULT '',
                        isMandatory INTEGER NOT NULL DEFAULT 1,
                        requiresApproval INTEGER NOT NULL DEFAULT 0,
                        approvalActionType TEXT,
                        approvalId TEXT,
                        riskLevel TEXT NOT NULL DEFAULT 'LOW',
                        expectedFormat TEXT NOT NULL DEFAULT 'MD',
                        requiredPermissionsCsv TEXT NOT NULL DEFAULT '',
                        status TEXT NOT NULL DEFAULT 'DRAFT',
                        idempotencyKey TEXT,
                        retryCount INTEGER NOT NULL DEFAULT 0,
                        maxRetries INTEGER NOT NULL DEFAULT 2,
                        timeoutMs INTEGER NOT NULL DEFAULT 60000,
                        executionOrigin TEXT NOT NULL DEFAULT 'NONE',
                        outputSummary TEXT NOT NULL DEFAULT '',
                        lastError TEXT NOT NULL DEFAULT '',
                        startedAt INTEGER,
                        finishedAt INTEGER,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflow_steps_workflowId ON workflow_steps(workflowId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflow_steps_taskId ON workflow_steps(taskId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflow_steps_departmentId ON workflow_steps(departmentId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflow_steps_assigneeId ON workflow_steps(assigneeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflow_steps_status ON workflow_steps(status)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_workflow_steps_idempotencyKey ON workflow_steps(idempotencyKey)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS tool_executions (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        workflowId TEXT,
                        stepId TEXT,
                        taskId TEXT,
                        toolId TEXT NOT NULL,
                        agentId TEXT NOT NULL,
                        riskLevel TEXT NOT NULL DEFAULT 'LOW',
                        executionMode TEXT NOT NULL DEFAULT 'LOCAL_DETERMINISTIC',
                        status TEXT NOT NULL DEFAULT 'SUCCESS',
                        inputHash TEXT NOT NULL DEFAULT '',
                        inputPreview TEXT NOT NULL DEFAULT '',
                        outputSummary TEXT NOT NULL DEFAULT '',
                        errorMessage TEXT NOT NULL DEFAULT '',
                        approvalId TEXT,
                        durationMs INTEGER NOT NULL DEFAULT 0,
                        retryAttempt INTEGER NOT NULL DEFAULT 0,
                        executedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_executions_companyId ON tool_executions(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_executions_workflowId ON tool_executions(workflowId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_executions_stepId ON tool_executions(stepId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_executions_toolId ON tool_executions(toolId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_executions_agentId ON tool_executions(agentId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_executions_status ON tool_executions(status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tool_executions_executedAt ON tool_executions(executedAt)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS approval_policies (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        actionCategory TEXT NOT NULL,
                        riskLevel TEXT NOT NULL DEFAULT 'MEDIUM',
                        requiresOwnerApproval INTEGER NOT NULL DEFAULT 0,
                        allowedRolesCsv TEXT NOT NULL DEFAULT 'OWNER,C_LEVEL,DIRECTOR,MANAGER,SENIOR,SPECIALIST',
                        expirationMinutes INTEGER NOT NULL DEFAULT 1440,
                        description TEXT NOT NULL DEFAULT '',
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_approval_policies_companyId ON approval_policies(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_approval_policies_actionCategory ON approval_policies(actionCategory)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS workflow_templates (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        category TEXT NOT NULL,
                        description TEXT NOT NULL,
                        stepsSpecJson TEXT NOT NULL,
                        isBuiltIn INTEGER NOT NULL DEFAULT 0,
                        versionNumber INTEGER NOT NULL DEFAULT 1,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflow_templates_companyId ON workflow_templates(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_workflow_templates_category ON workflow_templates(category)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS deliverable_reviews (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        deliverableId TEXT NOT NULL,
                        deliverableVersion INTEGER NOT NULL DEFAULT 1,
                        workflowId TEXT,
                        stepId TEXT,
                        authorId TEXT NOT NULL,
                        reviewerId TEXT NOT NULL,
                        verdict TEXT NOT NULL,
                        checksJson TEXT NOT NULL DEFAULT '{}',
                        feedback TEXT NOT NULL DEFAULT '',
                        minorityOpinionsJson TEXT NOT NULL DEFAULT '[]',
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_deliverable_reviews_deliverableId ON deliverable_reviews(deliverableId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_deliverable_reviews_workflowId ON deliverable_reviews(workflowId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_deliverable_reviews_reviewerId ON deliverable_reviews(reviewerId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_deliverable_reviews_verdict ON deliverable_reviews(verdict)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS learning_records (
                        id TEXT NOT NULL PRIMARY KEY,
                        companyId TEXT NOT NULL,
                        workflowId TEXT,
                        departmentId TEXT,
                        title TEXT NOT NULL,
                        category TEXT NOT NULL,
                        content TEXT NOT NULL,
                        ownerEmployeeId TEXT NOT NULL,
                        sourceRef TEXT NOT NULL DEFAULT '',
                        accessLevel TEXT NOT NULL DEFAULT 'COMPANY',
                        reviewStatus TEXT NOT NULL DEFAULT 'PENDING_REVIEW',
                        approvedById TEXT,
                        promotedMemoryId TEXT,
                        versionNumber INTEGER NOT NULL DEFAULT 1,
                        expiresAt INTEGER,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_learning_records_companyId ON learning_records(companyId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_learning_records_departmentId ON learning_records(departmentId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_learning_records_reviewStatus ON learning_records(reviewStatus)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_learning_records_workflowId ON learning_records(workflowId)")
            }
        }

        fun getInstance(context: Context): SardenaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SardenaDatabase::class.java,
                    "sardena_ops.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
