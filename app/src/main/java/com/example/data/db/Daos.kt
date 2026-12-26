package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface OwnerDao {
    @Query("SELECT * FROM owners LIMIT 1")
    fun observeOwner(): Flow<OwnerEntity?>

    @Query("SELECT * FROM owners LIMIT 1")
    suspend fun getOwner(): OwnerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOwner(owner: OwnerEntity)

    @Query("UPDATE owners SET lastUnlockedAt = :timestamp WHERE id = :id")
    suspend fun updateLastUnlocked(id: String, timestamp: Long)
}

@Dao
interface CompanyDao {
    @Query("SELECT * FROM companies LIMIT 1")
    fun observePrimaryCompany(): Flow<CompanyEntity?>

    @Query("SELECT * FROM companies LIMIT 1")
    suspend fun getPrimaryCompany(): CompanyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompany(company: CompanyEntity)

    @Query("UPDATE companies SET isPaused = :paused WHERE id = :id")
    suspend fun setPaused(id: String, paused: Boolean)

    @Query("UPDATE companies SET maxConcurrency = :concurrency WHERE id = :id")
    suspend fun setConcurrency(id: String, concurrency: Int)
}

@Dao
interface DepartmentDao {
    @Query("SELECT * FROM departments ORDER BY name ASC")
    fun observeAll(): Flow<List<DepartmentEntity>>

    @Query("SELECT * FROM departments ORDER BY name ASC")
    suspend fun getAll(): List<DepartmentEntity>

    @Query("SELECT * FROM departments WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DepartmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(department: DepartmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(departments: List<DepartmentEntity>)

    @Query("UPDATE departments SET isPaused = :paused WHERE id = :id")
    suspend fun setPaused(id: String, paused: Boolean)

    @Query("UPDATE departments SET directorEmployeeId = :directorId WHERE id = :id")
    suspend fun setDirector(id: String, directorId: String?)

    @Query("DELETE FROM departments WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM departments")
    suspend fun clearAll()
}

@Dao
interface EmployeeDao {
    @Query("SELECT * FROM employees WHERE status != 'ARCHIVED' ORDER BY CASE seniority WHEN 'OWNER' THEN 0 WHEN 'C_LEVEL' THEN 1 WHEN 'DIRECTOR' THEN 2 WHEN 'MANAGER' THEN 3 WHEN 'SENIOR' THEN 4 ELSE 5 END, name ASC")
    fun observeActive(): Flow<List<EmployeeEntity>>

    @Query("SELECT * FROM employees ORDER BY name ASC")
    fun observeAll(): Flow<List<EmployeeEntity>>

    @Query("SELECT * FROM employees ORDER BY name ASC")
    suspend fun getAll(): List<EmployeeEntity>

    @Query("SELECT * FROM employees WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EmployeeEntity?

    @Query("SELECT * FROM employees WHERE departmentId = :departmentId AND status != 'ARCHIVED' ORDER BY name ASC")
    suspend fun getByDepartment(departmentId: String): List<EmployeeEntity>

    @Query("SELECT COUNT(*) FROM employees WHERE departmentId = :departmentId AND status != 'ARCHIVED'")
    suspend fun countByDepartment(departmentId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(employee: EmployeeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(employees: List<EmployeeEntity>)

    @Update
    suspend fun update(employee: EmployeeEntity)

    @Query("UPDATE employees SET status = :status, currentActivity = :activity, currentZone = :zone WHERE id = :id")
    suspend fun updateState(id: String, status: String, activity: String, zone: String)

    @Query("UPDATE employees SET tasksCompleted = tasksCompleted + 1, status = 'ACTIVE', currentActivity = :activity WHERE id = :id")
    suspend fun incrementCompleted(id: String, activity: String)

    @Query("UPDATE employees SET tasksFailed = tasksFailed + 1, status = 'ACTIVE', currentActivity = :activity WHERE id = :id")
    suspend fun incrementFailed(id: String, activity: String)

    @Query("UPDATE employees SET status = 'ACTIVE', currentActivity = 'Idle — operations paused' WHERE companyId = :companyId AND status IN ('WORKING', 'MEETING')")
    suspend fun suspendActiveExecutionStatesForCompany(companyId: String)

    @Query("UPDATE employees SET status = 'ACTIVE', currentActivity = 'Idle — operations paused' WHERE status IN ('WORKING', 'MEETING')")
    suspend fun suspendActiveExecutionStates()

    @Query("DELETE FROM employees WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM employees")
    suspend fun clearAll()
}

@Dao
interface RelationshipDao {
    @Query("SELECT * FROM reporting_relationships")
    suspend fun getAll(): List<ReportingRelationshipEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ReportingRelationshipEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ReportingRelationshipEntity)

    @Query("DELETE FROM reporting_relationships WHERE employeeId = :employeeId")
    suspend fun deleteForEmployee(employeeId: String)

    @Query("DELETE FROM reporting_relationships")
    suspend fun clearAll()
}

@Dao
interface AiRegistryDao {
    @Query("SELECT * FROM ai_providers ORDER BY isDefault DESC, name ASC")
    fun observeProviders(): Flow<List<AiProviderEntity>>

    @Query("SELECT * FROM ai_providers ORDER BY name ASC")
    suspend fun getProviders(): List<AiProviderEntity>

    @Query("SELECT * FROM ai_providers WHERE id = :id LIMIT 1")
    suspend fun getProvider(id: String): AiProviderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProvider(provider: AiProviderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProviders(providers: List<AiProviderEntity>)

    @Query("DELETE FROM ai_providers WHERE id = :id")
    suspend fun deleteProvider(id: String)

    @Query("SELECT * FROM ai_models ORDER BY isActive DESC, name ASC")
    fun observeModels(): Flow<List<AiModelEntity>>

    @Query("SELECT * FROM ai_models ORDER BY name ASC")
    suspend fun getModels(): List<AiModelEntity>

    @Query("SELECT * FROM ai_models WHERE id = :id LIMIT 1")
    suspend fun getModel(id: String): AiModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: AiModelEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModels(models: List<AiModelEntity>)

    @Query("UPDATE ai_models SET isActive = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setActiveModel(id: String)

    @Query("DELETE FROM ai_models WHERE id = :id")
    suspend fun deleteModel(id: String)

    @Query("UPDATE ai_providers SET healthStatus = :status, lastCheckedAt = :checkedAt, lastSuccessAt = COALESCE(:successAt, lastSuccessAt), lastError = :error WHERE id = :id")
    suspend fun updateProviderHealth(id: String, status: String, checkedAt: Long, successAt: Long?, error: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun logUsage(usage: ModelUsageEntity)

    @Query("SELECT * FROM model_usage ORDER BY timestamp DESC LIMIT 100")
    fun observeUsage(): Flow<List<ModelUsageEntity>>
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    suspend fun getAll(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ProjectEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(projects: List<ProjectEntity>)

    @Query("UPDATE projects SET progressPercent = :progress, status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateProgress(id: String, progress: Int, status: String, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMembers(members: List<ProjectMemberEntity>)

    @Query("SELECT * FROM project_members WHERE projectId = :projectId")
    suspend fun getMembers(projectId: String): List<ProjectMemberEntity>

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM projects")
    suspend fun clearAll()
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY CASE priority WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END, updatedAt DESC")
    fun observeAll(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    suspend fun getAll(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE idempotencyKey = :key LIMIT 1")
    suspend fun getByIdempotencyKey(key: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE projectId = :projectId ORDER BY createdAt ASC")
    suspend fun getByProject(projectId: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE status IN ('QUEUED', 'WAITING_FOR_DEPENDENCY', 'APPROVED_PENDING_EXECUTION') ORDER BY CASE priority WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END, createdAt ASC")
    suspend fun getRunnableTasks(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE status = 'IN_PROGRESS'")
    suspend fun getInProgressTasks(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE status = 'IN_PROGRESS' OR status = 'QUEUED' OR status = 'WAITING_FOR_DEPENDENCY'")
    suspend fun getActiveOrQueuedTasks(): List<TaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: TaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tasks: List<TaskEntity>)

    @Query("UPDATE tasks SET status = :status, resultSummary = :summary, updatedAt = :updatedAt, completedAt = :completedAt WHERE id = :id AND status NOT IN ('COMPLETED', 'CANCELLED') AND (:status != 'COMPLETED' OR status = 'IN_PROGRESS')")
    suspend fun updateResult(id: String, status: String, summary: String, updatedAt: Long, completedAt: Long?): Int

    /**
     * Atomic failure update from IN_PROGRESS preserving executionCount and startedAt.
     */
    @Query("UPDATE tasks SET status = 'FAILED', executionOrigin = 'FAILED', lastError = :lastError, resultSummary = :summary, retryCount = retryCount + 1, nextRetryAt = :nextRetryAt, updatedAt = :updatedAt WHERE id = :id AND status = 'IN_PROGRESS'")
    suspend fun recordFailureFromInProgress(
        id: String,
        summary: String,
        lastError: String,
        nextRetryAt: Long?,
        updatedAt: Long
    ): Int

    /**
     * Atomic execution claim: transitions QUEUED/CREATED/PAUSED/FAILED -> IN_PROGRESS
     * ONLY if the row is still in an eligible source state. Returns 1 if claimed, 0 if lost race.
     */
    @Query("UPDATE tasks SET status = 'IN_PROGRESS', startedAt = :now, executionCount = executionCount + 1, updatedAt = :now WHERE id = :id AND status = 'QUEUED'")
    suspend fun claimQueuedTaskForExecution(id: String, now: Long): Int

    /**
     * Atomic claim for an approved task: transitions APPROVED_PENDING_EXECUTION -> IN_PROGRESS.
     * Approval alone NEVER writes COMPLETED directly.
     */
    @Query("UPDATE tasks SET status = 'IN_PROGRESS', startedAt = :now, executionCount = executionCount + 1, updatedAt = :now WHERE id = :id AND status = 'APPROVED_PENDING_EXECUTION'")
    suspend fun claimApprovedTaskForExecution(id: String, now: Long): Int

    /**
     * Atomic completion guard: only IN_PROGRESS tasks may transition to COMPLETED.
     */
    @Query("UPDATE tasks SET status = 'COMPLETED', executionOrigin = :origin, fallbackUsed = :fallbackUsed, fallbackReason = :fallbackReason, resultSummary = :summary, completedAt = :completedAt, updatedAt = :completedAt WHERE id = :id AND status = 'IN_PROGRESS'")
    suspend fun completeTaskFromInProgress(
        id: String,
        summary: String,
        origin: String,
        fallbackUsed: Boolean,
        fallbackReason: String,
        completedAt: Long
    ): Int

    /**
     * Atomic guarded status update preventing stale snapshot overwrites.
     */
    @Query("UPDATE tasks SET status = :toStatus, resultSummary = :summary, lastError = :lastError, executionOrigin = :origin, updatedAt = :now WHERE id = :id AND status = :expectedStatus")
    suspend fun transitionIfStatus(
        id: String,
        expectedStatus: String,
        toStatus: String,
        summary: String,
        lastError: String,
        origin: String,
        now: Long
    ): Int

    /**
     * Guarded direct DB status transition that never touches terminal COMPLETED/CANCELLED rows
     * and never lets non-IN_PROGRESS rows jump straight to COMPLETED.
     */
    @Query("UPDATE tasks SET status = :toStatus, resultSummary = :summary, lastError = :lastError, updatedAt = :now WHERE id = :id AND status IN (:allowedFrom) AND (:toStatus != 'COMPLETED' OR status = 'IN_PROGRESS')")
    suspend fun transitionFromAllowed(
        id: String,
        allowedFrom: List<String>,
        toStatus: String,
        summary: String,
        lastError: String,
        now: Long
    ): Int

    @Query("UPDATE tasks SET status = 'CANCELLED', lastError = :reason, updatedAt = :updatedAt WHERE status IN ('CREATED', 'QUEUED', 'WAITING_FOR_DEPENDENCY', 'IN_PROGRESS', 'PAUSED', 'WAITING_FOR_APPROVAL', 'APPROVED_PENDING_EXECUTION')")
    suspend fun cancelActiveTasks(updatedAt: Long, reason: String = "Cancelled")

    @Query("UPDATE tasks SET status = 'PAUSED', updatedAt = :updatedAt WHERE status IN ('QUEUED', 'IN_PROGRESS', 'WAITING_FOR_DEPENDENCY')")
    suspend fun pauseActiveTasks(updatedAt: Long)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM tasks")
    suspend fun clearAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDependency(dep: TaskDependencyEntity)

    @Query("SELECT * FROM task_dependencies")
    fun observeAllDependencies(): Flow<List<TaskDependencyEntity>>

    @Query("SELECT * FROM task_dependencies")
    suspend fun getAllDependencies(): List<TaskDependencyEntity>

    @Query("SELECT * FROM task_dependencies WHERE taskId = :taskId")
    suspend fun getDependencies(taskId: String): List<TaskDependencyEntity>

    @Query("SELECT * FROM task_dependencies WHERE dependsOnTaskId = :taskId")
    suspend fun getDependents(taskId: String): List<TaskDependencyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAssignment(assignment: TaskAssignmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExecution(execution: TaskExecutionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExecutions(executions: List<TaskExecutionEntity>)

    @Query("SELECT * FROM task_executions WHERE taskId = :taskId ORDER BY startedAt DESC")
    fun observeExecutionsForTask(taskId: String): Flow<List<TaskExecutionEntity>>

    @Query("SELECT * FROM task_executions ORDER BY startedAt DESC LIMIT 120")
    fun observeRecentExecutions(): Flow<List<TaskExecutionEntity>>

    @Query("SELECT * FROM task_executions ORDER BY startedAt DESC")
    suspend fun getAllExecutions(): List<TaskExecutionEntity>

    @Query("SELECT * FROM task_executions WHERE status = 'RUNNING'")
    suspend fun getRunningExecutions(): List<TaskExecutionEntity>

    @Query("DELETE FROM task_executions")
    suspend fun clearExecutions()
}

@Dao
interface CommunicationDao {
    @Query("SELECT * FROM conversations ORDER BY lastMessageAt DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations ORDER BY lastMessageAt DESC")
    suspend fun getConversations(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversation(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversation(conversation: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversations(conversations: List<ConversationEntity>)

    @Query("DELETE FROM conversations")
    suspend fun clearConversations()

    @Query("UPDATE messages SET body = :body, editedAt = :editedAt WHERE id = :messageId AND senderId = :senderId AND deletedAt IS NULL")
    suspend fun editMessage(messageId: String, senderId: String, body: String, editedAt: Long): Int

    @Query("UPDATE messages SET body = '', deletedAt = :deletedAt WHERE id = :messageId AND senderId = :senderId AND deletedAt IS NULL")
    suspend fun softDeleteMessage(messageId: String, senderId: String, deletedAt: Long): Int

    @Query("UPDATE messages SET isPinned = :pinned WHERE id = :messageId")
    suspend fun setMessagePinned(messageId: String, pinned: Boolean)

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND deletedAt IS NULL ORDER BY timestamp ASC")
    fun observeVisibleMessages(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE id = :messageId LIMIT 1")
    suspend fun getMessage(messageId: String): MessageEntity?

    @Query("UPDATE conversations SET lastMessagePreview = :preview, lastMessageAt = :timestamp WHERE id = :conversationId")
    suspend fun updateConversationPreview(conversationId: String, preview: String, timestamp: Long)

    @Query("UPDATE conversations SET title = :title WHERE id = :conversationId")
    suspend fun renameConversation(conversationId: String, title: String): Int

    @Query("UPDATE conversation_members SET membershipStatus = :status WHERE conversationId = :conversationId AND participantId = :participantId")
    suspend fun updateMembershipStatus(conversationId: String, participantId: String, status: String)

    @Query("UPDATE conversation_members SET isMuted = :muted WHERE conversationId = :conversationId AND participantId = :participantId")
    suspend fun setConversationMuted(conversationId: String, participantId: String, muted: Boolean)

    @Query("UPDATE conversation_members SET isArchived = :archived WHERE conversationId = :conversationId AND participantId = :participantId")
    suspend fun setConversationArchived(conversationId: String, participantId: String, archived: Boolean): Int

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    fun observeMessages(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages ORDER BY timestamp DESC LIMIT 150")
    fun observeRecentMessages(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE deletedAt IS NULL AND (body LIKE '%' || :query || '%' OR senderName LIKE '%' || :query || '%') ORDER BY timestamp DESC LIMIT 100")
    suspend fun searchMessages(query: String): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY timestamp ASC")
    suspend fun getAllMessages(): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Query("SELECT * FROM messages WHERE relatedTaskId = :taskId ORDER BY timestamp ASC")
    fun observeMessagesForTask(taskId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessagesInConversation(conversationId: String, limit: Int): List<MessageEntity>

    @Query("DELETE FROM messages")
    suspend fun clearMessages()

    @Query("SELECT * FROM conversation_members")
    suspend fun getAllConversationMembers(): List<ConversationMemberEntity>

    @Query("DELETE FROM conversation_members")
    suspend fun clearConversationMembers()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllConversationMembers(members: List<ConversationMemberEntity>)

    @Query("SELECT * FROM message_reactions")
    suspend fun getAllReactions(): List<MessageReactionEntity>

    @Query("DELETE FROM message_reactions")
    suspend fun clearReactions()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReactions(reactions: List<MessageReactionEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertConversationMembers(members: List<ConversationMemberEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversationMember(member: ConversationMemberEntity)

    @Query("SELECT * FROM conversation_members WHERE conversationId = :conversationId AND membershipStatus = 'ACTIVE' ORDER BY joinedAt")
    fun observeMembers(conversationId: String): Flow<List<ConversationMemberEntity>>

    @Query("SELECT * FROM conversation_members WHERE conversationId = :conversationId AND membershipStatus = 'ACTIVE'")
    suspend fun getActiveMembers(conversationId: String): List<ConversationMemberEntity>

    @Query("SELECT * FROM conversation_members WHERE conversationId = :conversationId AND participantId = :participantId LIMIT 1")
    suspend fun getMember(conversationId: String, participantId: String): ConversationMemberEntity?

    @Query("UPDATE conversation_members SET lastReadAt = :readAt WHERE conversationId = :conversationId AND participantId = :participantId AND membershipStatus = 'ACTIVE'")
    suspend fun markConversationRead(conversationId: String, participantId: String, readAt: Long)

    @Query("SELECT COUNT(*) FROM messages m INNER JOIN conversation_members cm ON cm.conversationId = m.conversationId WHERE cm.participantId = :participantId AND cm.membershipStatus = 'ACTIVE' AND m.senderId != :participantId AND m.timestamp > cm.lastReadAt")
    fun observeUnreadCount(participantId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM messages m INNER JOIN conversation_members cm ON cm.conversationId = m.conversationId WHERE cm.conversationId = :conversationId AND cm.participantId = :participantId AND cm.membershipStatus = 'ACTIVE' AND m.senderId != :participantId AND m.timestamp > cm.lastReadAt")
    suspend fun getUnreadCount(conversationId: String, participantId: String): Int

    @Query("SELECT COUNT(*) FROM messages m INNER JOIN conversation_members cm ON cm.conversationId = m.conversationId WHERE cm.conversationId = :conversationId AND cm.participantId = :participantId AND cm.membershipStatus = 'ACTIVE' AND m.senderId != :participantId AND m.timestamp > cm.lastReadAt")
    fun observeConversationUnreadCount(conversationId: String, participantId: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertReaction(reaction: MessageReactionEntity): Long

    @Query("SELECT * FROM message_reactions WHERE messageId = :messageId ORDER BY createdAt")
    fun observeReactions(messageId: String): Flow<List<MessageReactionEntity>>

    @Query("SELECT * FROM message_reactions WHERE messageId = :messageId AND participantId = :participantId AND reaction = :reaction LIMIT 1")
    suspend fun getReaction(messageId: String, participantId: String, reaction: String): MessageReactionEntity?

    @Query("DELETE FROM message_reactions WHERE messageId = :messageId AND participantId = :participantId AND reaction = :reaction")
    suspend fun removeReaction(messageId: String, participantId: String, reaction: String)

    @Query("SELECT * FROM meetings ORDER BY scheduledAt DESC")
    fun observeMeetings(): Flow<List<MeetingEntity>>

    @Query("SELECT * FROM meetings ORDER BY scheduledAt DESC")
    suspend fun getMeetings(): List<MeetingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeeting(meeting: MeetingEntity)

    @Query("DELETE FROM meetings")
    suspend fun clearMeetings()
}

@Dao
interface KnowledgeDao {
    @Query("SELECT * FROM deliverables ORDER BY createdAt DESC")
    fun observeDeliverables(): Flow<List<DeliverableEntity>>

    @Query("SELECT * FROM deliverables ORDER BY createdAt DESC")
    suspend fun getAllDeliverables(): List<DeliverableEntity>

    @Query("SELECT * FROM deliverables WHERE id = :id LIMIT 1")
    suspend fun getDeliverable(id: String): DeliverableEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDeliverable(deliverable: DeliverableEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDeliverables(deliverables: List<DeliverableEntity>)

    @Query("DELETE FROM deliverables WHERE id = :id")
    suspend fun deleteDeliverable(id: String)

    @Query("DELETE FROM deliverables")
    suspend fun clearDeliverables()

    @Query("SELECT * FROM company_memory WHERE isArchived = 0 ORDER BY updatedAt DESC")
    fun observeCompanyMemory(): Flow<List<CompanyMemoryEntity>>

    @Query("SELECT * FROM company_memory ORDER BY updatedAt DESC")
    suspend fun getAllCompanyMemory(): List<CompanyMemoryEntity>

    @Query("SELECT * FROM company_memory WHERE isArchived = 0 AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%') ORDER BY updatedAt DESC")
    suspend fun searchCompanyMemory(query: String): List<CompanyMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompanyMemory(item: CompanyMemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllCompanyMemory(items: List<CompanyMemoryEntity>)

    @Query("UPDATE company_memory SET isArchived = 1 WHERE id = :id")
    suspend fun archiveCompanyMemory(id: String)

    @Query("DELETE FROM company_memory WHERE id = :id")
    suspend fun deleteCompanyMemory(id: String)

    @Query("DELETE FROM company_memory")
    suspend fun clearCompanyMemory()

    @Query("SELECT * FROM department_memory ORDER BY updatedAt DESC")
    fun observeDepartmentMemory(): Flow<List<DepartmentMemoryEntity>>

    @Query("SELECT * FROM department_memory WHERE departmentId = :deptId ORDER BY updatedAt DESC")
    suspend fun getDepartmentMemory(deptId: String): List<DepartmentMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDepartmentMemory(item: DepartmentMemoryEntity)

    @Query("SELECT * FROM employee_memory ORDER BY updatedAt DESC")
    fun observeEmployeeMemory(): Flow<List<EmployeeMemoryEntity>>

    @Query("SELECT * FROM employee_memory WHERE employeeId = :employeeId ORDER BY importance DESC, updatedAt DESC")
    suspend fun getEmployeeMemory(employeeId: String): List<EmployeeMemoryEntity>

    @Query("SELECT * FROM department_memory ORDER BY updatedAt DESC")
    suspend fun getAllDepartmentMemory(): List<DepartmentMemoryEntity>

    @Query("DELETE FROM department_memory")
    suspend fun clearDepartmentMemory()

    @Query("SELECT * FROM employee_memory ORDER BY updatedAt DESC")
    suspend fun getAllEmployeeMemory(): List<EmployeeMemoryEntity>

    @Query("DELETE FROM employee_memory")
    suspend fun clearEmployeeMemory()

    @Query("SELECT * FROM deliverables WHERE taskId = :taskId ORDER BY createdAt DESC")
    suspend fun getDeliverablesForTask(taskId: String): List<DeliverableEntity>

    @Query("SELECT * FROM deliverables WHERE projectId = :projectId ORDER BY createdAt DESC")
    suspend fun getDeliverablesForProject(projectId: String): List<DeliverableEntity>

    @Query("SELECT * FROM deliverables WHERE id = :id LIMIT 1")
    suspend fun getDeliverableById(id: String): DeliverableEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmployeeMemory(item: EmployeeMemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllDepartmentMemory(items: List<DepartmentMemoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllEmployeeMemory(items: List<EmployeeMemoryEntity>)
}

@Dao
interface CeoDao {
    @Query("SELECT * FROM ceo_plans ORDER BY updatedAt DESC")
    fun observePlans(): Flow<List<CeoPlanEntity>>

    @Query("SELECT * FROM ceo_plans ORDER BY updatedAt DESC")
    suspend fun getAllPlans(): List<CeoPlanEntity>

    @Query("SELECT * FROM ceo_plans WHERE conversationId = :conversationId ORDER BY updatedAt DESC")
    fun observePlansForConversation(conversationId: String): Flow<List<CeoPlanEntity>>

    @Query("SELECT * FROM ceo_plans WHERE id = :id LIMIT 1")
    suspend fun getPlanById(id: String): CeoPlanEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlan(plan: CeoPlanEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlans(plans: List<CeoPlanEntity>)

    @Query("UPDATE ceo_plans SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updatePlanStatus(id: String, status: String, updatedAt: Long)

    @Query("DELETE FROM ceo_plans")
    suspend fun clearPlans()

    @Query("SELECT * FROM ceo_plan_steps ORDER BY planId ASC, stepOrder ASC")
    fun observeAllSteps(): Flow<List<CeoPlanStepEntity>>

    @Query("SELECT * FROM ceo_plan_steps ORDER BY planId ASC, stepOrder ASC")
    suspend fun getAllSteps(): List<CeoPlanStepEntity>

    @Query("SELECT * FROM ceo_plan_steps WHERE planId = :planId ORDER BY stepOrder ASC")
    suspend fun getStepsForPlan(planId: String): List<CeoPlanStepEntity>

    @Query("SELECT * FROM ceo_plan_steps WHERE taskId = :taskId LIMIT 1")
    suspend fun getStepByTaskId(taskId: String): CeoPlanStepEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStep(step: CeoPlanStepEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSteps(steps: List<CeoPlanStepEntity>)

    @Query("UPDATE ceo_plan_steps SET status = :status WHERE taskId = :taskId")
    suspend fun updateStepStatusForTask(taskId: String, status: String)

    @Query("DELETE FROM ceo_plan_steps")
    suspend fun clearSteps()

    @Query("SELECT * FROM deliverable_versions ORDER BY createdAt DESC")
    fun observeAllVersions(): Flow<List<DeliverableVersionEntity>>

    @Query("SELECT * FROM deliverable_versions ORDER BY deliverableId ASC, versionNumber ASC")
    suspend fun getAllVersions(): List<DeliverableVersionEntity>

    @Query("SELECT * FROM deliverable_versions WHERE deliverableId = :deliverableId ORDER BY versionNumber DESC")
    suspend fun getVersionsForDeliverable(deliverableId: String): List<DeliverableVersionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVersion(version: DeliverableVersionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVersions(versions: List<DeliverableVersionEntity>)

    @Query("DELETE FROM deliverable_versions")
    suspend fun clearVersions()

    @Query("SELECT * FROM agent_performance_records ORDER BY recordedAt DESC LIMIT 250")
    fun observePerformanceRecords(): Flow<List<AgentPerformanceRecordEntity>>

    @Query("SELECT * FROM agent_performance_records ORDER BY recordedAt DESC")
    suspend fun getAllPerformanceRecords(): List<AgentPerformanceRecordEntity>

    @Query("SELECT * FROM agent_performance_records WHERE employeeId = :employeeId ORDER BY recordedAt DESC")
    suspend fun getPerformanceForEmployee(employeeId: String): List<AgentPerformanceRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPerformanceRecord(record: AgentPerformanceRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPerformanceRecords(records: List<AgentPerformanceRecordEntity>)

    @Query("DELETE FROM agent_performance_records")
    suspend fun clearPerformanceRecords()
}

@Dao
interface GovernanceDao {
    @Query("SELECT * FROM approvals ORDER BY CASE status WHEN 'PENDING' THEN 0 ELSE 1 END, requestedAt DESC")
    fun observeApprovals(): Flow<List<ApprovalEntity>>

    @Query("SELECT * FROM approvals ORDER BY requestedAt DESC")
    suspend fun getAllApprovals(): List<ApprovalEntity>

    @Query("SELECT * FROM approvals WHERE id = :id LIMIT 1")
    suspend fun getApprovalById(id: String): ApprovalEntity?

    @Query("SELECT * FROM approvals WHERE relatedTaskId = :taskId ORDER BY requestedAt DESC")
    suspend fun getApprovalsForTask(taskId: String): List<ApprovalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApproval(approval: ApprovalEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApprovals(approvals: List<ApprovalEntity>)

    /**
     * Atomic claim preventing concurrent replay, revocation races, and expired approval execution.
     */
    @Query("""
        UPDATE approvals
        SET executionStatus = 'EXECUTING'
        WHERE id = :id
          AND status = 'APPROVED'
          AND executionStatus = 'APPROVED_PENDING_EXECUTION'
          AND revokedAt IS NULL
          AND executedAt IS NULL
          AND requestVersion = :expectedVersion
          AND (expiresAt IS NULL OR expiresAt >= :now)
    """)
    suspend fun claimApprovalForExecution(id: String, expectedVersion: Int, now: Long): Int

    /** Finalizes only the worker that successfully claimed this approval. */
    @Query("""
        UPDATE approvals
        SET executionStatus = 'EXECUTED', executedAt = :now
        WHERE id = :id
          AND status = 'APPROVED'
          AND executionStatus = 'EXECUTING'
          AND revokedAt IS NULL
          AND executedAt IS NULL
          AND requestVersion = :expectedVersion
    """)
    suspend fun completeApprovalExecution(id: String, expectedVersion: Int, now: Long): Int

    @Query("DELETE FROM approvals")
    suspend fun clearApprovals()

    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 250")
    fun observeAuditLogs(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC")
    suspend fun getAllAuditLogs(): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLog(log: AuditLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLogs(logs: List<AuditLogEntity>)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAuditLogs()

    @Query("SELECT * FROM notifications ORDER BY timestamp DESC LIMIT 100")
    fun observeNotifications(): Flow<List<AppNotificationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotification(notification: AppNotificationEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNotificationIfAbsent(notification: AppNotificationEntity): Long

    @Query("UPDATE notifications SET isRead = 1")
    suspend fun markAllNotificationsRead()

    @Query("SELECT * FROM automations ORDER BY name ASC")
    fun observeAutomations(): Flow<List<AutomationEntity>>

    @Query("SELECT * FROM automations ORDER BY name ASC")
    suspend fun getAutomations(): List<AutomationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAutomation(automation: AutomationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAutomations(automations: List<AutomationEntity>)

    @Query("UPDATE automations SET isEnabled = :enabled WHERE id = :id")
    suspend fun setAutomationEnabled(id: String, enabled: Boolean)

    @Query("SELECT * FROM budgets ORDER BY departmentId ASC")
    fun observeBudgets(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets")
    suspend fun getAllBudgets(): List<BudgetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBudgets(budgets: List<BudgetEntity>)

    @Query("SELECT * FROM office_configurations LIMIT 1")
    fun observeOfficeConfig(): Flow<OfficeConfigurationEntity?>

    @Query("SELECT * FROM office_configurations LIMIT 1")
    suspend fun getOfficeConfig(): OfficeConfigurationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOfficeConfig(config: OfficeConfigurationEntity)

    @Query("SELECT * FROM backup_metadata ORDER BY createdAt DESC")
    fun observeBackups(): Flow<List<BackupMetadataEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupMeta(meta: BackupMetadataEntity)
}

@Dao
interface M9CollaborationDao {
    // Teams
    @Query("SELECT * FROM collaboration_teams ORDER BY createdAt DESC")
    fun observeTeams(): Flow<List<CollaborationTeamEntity>>

    @Query("SELECT * FROM collaboration_teams ORDER BY createdAt DESC")
    suspend fun getAllTeams(): List<CollaborationTeamEntity>

    @Query("SELECT * FROM collaboration_teams WHERE id = :teamId LIMIT 1")
    suspend fun getTeamById(teamId: String): CollaborationTeamEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTeam(team: CollaborationTeamEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTeams(teams: List<CollaborationTeamEntity>)

    @Query("UPDATE collaboration_teams SET status = :status, dissolvedAt = :dissolvedAt WHERE id = :teamId")
    suspend fun updateTeamStatus(teamId: String, status: String, dissolvedAt: Long?)

    @Query("SELECT * FROM collaboration_team_members WHERE teamId = :teamId ORDER BY joinedAt ASC")
    suspend fun getTeamMembers(teamId: String): List<CollaborationTeamMemberEntity>

    @Query("SELECT * FROM collaboration_team_members")
    suspend fun getAllTeamMembers(): List<CollaborationTeamMemberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTeamMembers(members: List<CollaborationTeamMemberEntity>)

    @Query("DELETE FROM collaboration_team_members")
    suspend fun clearTeamMembers()

    @Query("DELETE FROM collaboration_teams")
    suspend fun clearTeams()

    // Delegation policies
    @Query("SELECT * FROM delegation_policies ORDER BY updatedAt DESC")
    fun observeDelegationPolicies(): Flow<List<DelegationPolicyEntity>>

    @Query("SELECT * FROM delegation_policies ORDER BY updatedAt DESC")
    suspend fun getDelegationPolicies(): List<DelegationPolicyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDelegationPolicy(policy: DelegationPolicyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDelegationPolicies(policies: List<DelegationPolicyEntity>)

    @Query("DELETE FROM delegation_policies")
    suspend fun clearDelegationPolicies()

    // Discussions
    @Query("SELECT * FROM discussions ORDER BY updatedAt DESC")
    fun observeDiscussions(): Flow<List<DiscussionEntity>>

    @Query("SELECT * FROM discussions ORDER BY updatedAt DESC")
    suspend fun getAllDiscussions(): List<DiscussionEntity>

    @Query("SELECT * FROM discussions WHERE id = :id LIMIT 1")
    suspend fun getDiscussionById(id: String): DiscussionEntity?

    @Query("SELECT COUNT(*) FROM discussions WHERE status IN ('OPEN', 'IN_PROGRESS')")
    suspend fun countActiveDiscussions(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDiscussion(discussion: DiscussionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDiscussions(discussions: List<DiscussionEntity>)

    @Query("SELECT * FROM discussion_participants WHERE discussionId = :discussionId ORDER BY joinedAt ASC")
    suspend fun getDiscussionParticipants(discussionId: String): List<DiscussionParticipantEntity>

    @Query("SELECT * FROM discussion_participants")
    suspend fun getAllDiscussionParticipants(): List<DiscussionParticipantEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDiscussionParticipants(participants: List<DiscussionParticipantEntity>)

    @Query("SELECT * FROM discussion_contributions WHERE discussionId = :discussionId ORDER BY roundNumber ASC, createdAt ASC")
    fun observeContributions(discussionId: String): Flow<List<DiscussionContributionEntity>>

    @Query("SELECT * FROM discussion_contributions WHERE discussionId = :discussionId ORDER BY roundNumber ASC, createdAt ASC")
    suspend fun getContributions(discussionId: String): List<DiscussionContributionEntity>

    @Query("SELECT * FROM discussion_contributions ORDER BY createdAt ASC")
    suspend fun getAllContributions(): List<DiscussionContributionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContribution(contribution: DiscussionContributionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContributions(contributions: List<DiscussionContributionEntity>)

    @Query("DELETE FROM discussion_contributions")
    suspend fun clearContributions()

    @Query("DELETE FROM discussion_participants")
    suspend fun clearDiscussionParticipants()

    @Query("DELETE FROM discussions")
    suspend fun clearDiscussions()

    // Knowledge versions
    @Query("SELECT * FROM knowledge_versions WHERE memoryId = :memoryId ORDER BY versionNumber DESC")
    suspend fun getKnowledgeVersions(memoryId: String): List<KnowledgeVersionEntity>

    @Query("SELECT * FROM knowledge_versions ORDER BY createdAt DESC")
    suspend fun getAllKnowledgeVersions(): List<KnowledgeVersionEntity>

    @Query("SELECT * FROM knowledge_versions ORDER BY createdAt DESC LIMIT 200")
    fun observeRecentKnowledgeVersions(): Flow<List<KnowledgeVersionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertKnowledgeVersion(version: KnowledgeVersionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertKnowledgeVersions(versions: List<KnowledgeVersionEntity>)

    @Query("DELETE FROM knowledge_versions")
    suspend fun clearKnowledgeVersions()

    // Department model policies
    @Query("SELECT * FROM department_model_policies")
    fun observeDepartmentModelPolicies(): Flow<List<DepartmentModelPolicyEntity>>

    @Query("SELECT * FROM department_model_policies")
    suspend fun getDepartmentModelPolicies(): List<DepartmentModelPolicyEntity>

    @Query("SELECT * FROM department_model_policies WHERE departmentId = :departmentId LIMIT 1")
    suspend fun getDepartmentModelPolicy(departmentId: String): DepartmentModelPolicyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDepartmentModelPolicy(policy: DepartmentModelPolicyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDepartmentModelPolicies(policies: List<DepartmentModelPolicyEntity>)

    @Query("DELETE FROM department_model_policies")
    suspend fun clearDepartmentModelPolicies()

    // Collaboration limits
    @Query("SELECT * FROM collaboration_limits WHERE companyId = :companyId LIMIT 1")
    fun observeCollaborationLimits(companyId: String): Flow<CollaborationLimitsEntity?>

    @Query("SELECT * FROM collaboration_limits WHERE companyId = :companyId LIMIT 1")
    suspend fun getCollaborationLimits(companyId: String): CollaborationLimitsEntity?

    @Query("SELECT * FROM collaboration_limits")
    suspend fun getAllCollaborationLimits(): List<CollaborationLimitsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCollaborationLimits(limits: CollaborationLimitsEntity)

    @Query("DELETE FROM collaboration_limits")
    suspend fun clearCollaborationLimits()
}

@Dao
interface M10OperationsDao {
    // Workflows
    @Query("SELECT * FROM workflows ORDER BY updatedAt DESC")
    fun observeWorkflows(): Flow<List<WorkflowEntity>>

    @Query("SELECT * FROM workflows ORDER BY updatedAt DESC")
    suspend fun getAllWorkflows(): List<WorkflowEntity>

    @Query("SELECT * FROM workflows WHERE id = :id LIMIT 1")
    suspend fun getWorkflowById(id: String): WorkflowEntity?

    @Query("SELECT * FROM workflows WHERE idempotencyKey = :key LIMIT 1")
    suspend fun getWorkflowByIdempotencyKey(key: String): WorkflowEntity?

    @Query("SELECT * FROM workflows WHERE status = 'RUNNING'")
    suspend fun getRunningWorkflows(): List<WorkflowEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflow(workflow: WorkflowEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflows(workflows: List<WorkflowEntity>)

    @Query("DELETE FROM workflows")
    suspend fun clearWorkflows()

    // Workflow Steps
    @Query("SELECT * FROM workflow_steps ORDER BY workflowId ASC, stepOrder ASC")
    fun observeAllSteps(): Flow<List<WorkflowStepEntity>>

    @Query("SELECT * FROM workflow_steps WHERE workflowId = :workflowId ORDER BY stepOrder ASC")
    fun observeStepsForWorkflow(workflowId: String): Flow<List<WorkflowStepEntity>>

    @Query("SELECT * FROM workflow_steps WHERE workflowId = :workflowId ORDER BY stepOrder ASC")
    suspend fun getStepsForWorkflow(workflowId: String): List<WorkflowStepEntity>

    @Query("SELECT * FROM workflow_steps ORDER BY workflowId ASC, stepOrder ASC")
    suspend fun getAllSteps(): List<WorkflowStepEntity>

    @Query("SELECT * FROM workflow_steps WHERE id = :id LIMIT 1")
    suspend fun getStepById(id: String): WorkflowStepEntity?

    @Query("SELECT * FROM workflow_steps WHERE status = 'RUNNING'")
    suspend fun getRunningSteps(): List<WorkflowStepEntity>

    @Query("""
        UPDATE workflow_steps
        SET status = 'RUNNING', startedAt = :now, updatedAt = :now
        WHERE id = :stepId AND status IN ('READY', 'WAITING', 'DRAFT')
    """)
    suspend fun claimStepForExecution(stepId: String, now: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStep(step: WorkflowStepEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSteps(steps: List<WorkflowStepEntity>)

    @Query("DELETE FROM workflow_steps")
    suspend fun clearSteps()

    // Tool Executions
    @Query("SELECT * FROM tool_executions ORDER BY executedAt DESC LIMIT 200")
    fun observeToolExecutions(): Flow<List<ToolExecutionEntity>>

    @Query("SELECT * FROM tool_executions ORDER BY executedAt DESC")
    suspend fun getAllToolExecutions(): List<ToolExecutionEntity>

    @Query("SELECT * FROM tool_executions WHERE workflowId = :workflowId ORDER BY executedAt ASC")
    suspend fun getToolExecutionsForWorkflow(workflowId: String): List<ToolExecutionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToolExecution(execution: ToolExecutionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertToolExecutions(executions: List<ToolExecutionEntity>)

    @Query("DELETE FROM tool_executions")
    suspend fun clearToolExecutions()

    // Approval Policies
    @Query("SELECT * FROM approval_policies ORDER BY actionCategory ASC")
    fun observeApprovalPolicies(): Flow<List<ApprovalPolicyEntity>>

    @Query("SELECT * FROM approval_policies ORDER BY actionCategory ASC")
    suspend fun getApprovalPolicies(): List<ApprovalPolicyEntity>

    @Query("SELECT * FROM approval_policies WHERE companyId = :companyId AND actionCategory = :category LIMIT 1")
    suspend fun getPolicyForCategory(companyId: String, category: String): ApprovalPolicyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApprovalPolicy(policy: ApprovalPolicyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertApprovalPolicies(policies: List<ApprovalPolicyEntity>)

    @Query("DELETE FROM approval_policies")
    suspend fun clearApprovalPolicies()

    // Workflow Templates
    @Query("SELECT * FROM workflow_templates ORDER BY isBuiltIn DESC, name ASC")
    fun observeTemplates(): Flow<List<WorkflowTemplateEntity>>

    @Query("SELECT * FROM workflow_templates ORDER BY isBuiltIn DESC, name ASC")
    suspend fun getAllTemplates(): List<WorkflowTemplateEntity>

    @Query("SELECT * FROM workflow_templates WHERE id = :id LIMIT 1")
    suspend fun getTemplateById(id: String): WorkflowTemplateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTemplate(template: WorkflowTemplateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTemplates(templates: List<WorkflowTemplateEntity>)

    @Query("DELETE FROM workflow_templates")
    suspend fun clearTemplates()

    // Deliverable Reviews
    @Query("SELECT * FROM deliverable_reviews ORDER BY createdAt DESC LIMIT 200")
    fun observeDeliverableReviews(): Flow<List<DeliverableReviewEntity>>

    @Query("SELECT * FROM deliverable_reviews ORDER BY createdAt DESC")
    suspend fun getAllDeliverableReviews(): List<DeliverableReviewEntity>

    @Query("SELECT * FROM deliverable_reviews WHERE deliverableId = :deliverableId ORDER BY createdAt DESC")
    suspend fun getReviewsForDeliverable(deliverableId: String): List<DeliverableReviewEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeliverableReview(review: DeliverableReviewEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeliverableReviews(reviews: List<DeliverableReviewEntity>)

    @Query("DELETE FROM deliverable_reviews")
    suspend fun clearDeliverableReviews()

    // Learning Records
    @Query("SELECT * FROM learning_records ORDER BY updatedAt DESC")
    fun observeLearningRecords(): Flow<List<LearningRecordEntity>>

    @Query("SELECT * FROM learning_records ORDER BY updatedAt DESC")
    suspend fun getAllLearningRecords(): List<LearningRecordEntity>

    @Query("SELECT * FROM learning_records WHERE id = :id LIMIT 1")
    suspend fun getLearningRecordById(id: String): LearningRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLearningRecord(record: LearningRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLearningRecords(records: List<LearningRecordEntity>)

    @Query("DELETE FROM learning_records")
    suspend fun clearLearningRecords()
}


