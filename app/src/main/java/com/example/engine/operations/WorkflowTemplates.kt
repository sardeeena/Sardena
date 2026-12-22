package com.example.engine.operations

import com.example.data.db.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Built-in, customizable M10 workflow blueprints.
 *
 * Honesty guarantee: templates describe reusable process structure ONLY.
 * They contain zero fabricated customer names, campaign metrics, or financial figures.
 */
class WorkflowTemplates(private val db: SardenaDatabase) {

    companion object {
        const val ID_MARKETING_CAMPAIGN = "tpl-marketing-campaign"
        const val ID_CUSTOMER_ONBOARDING = "tpl-customer-onboarding"
        const val ID_FINANCIAL_REPORTING = "tpl-financial-reporting"

        private fun stepSpec(
            stepKey: String,
            order: Int,
            title: String,
            objective: String,
            deptHint: String,
            dependsOn: List<String> = emptyList(),
            toolId: String = "document.create",
            expectedFormat: String = "MD",
            riskLevel: RiskLevel = RiskLevel.LOW,
            requiresApproval: Boolean = false,
            approvalActionType: String? = null,
            parallelGroup: String = "",
            condition: String = "ALWAYS",
            isMandatory: Boolean = true
        ): JSONObject = JSONObject().apply {
            put("stepKey", stepKey)
            put("stepOrder", order)
            put("title", title)
            put("objective", objective)
            put("deptHint", deptHint)
            put("dependsOn", JSONArray(dependsOn))
            put("toolId", toolId)
            put("expectedFormat", expectedFormat)
            put("riskLevel", riskLevel.name)
            put("requiresApproval", requiresApproval)
            if (approvalActionType != null) put("approvalActionType", approvalActionType)
            put("parallelGroup", parallelGroup)
            put("condition", condition)
            put("isMandatory", isMandatory)
        }

        fun builtInTemplates(companyId: String, now: Long = System.currentTimeMillis()): List<WorkflowTemplateEntity> = listOf(
            WorkflowTemplateEntity(
                id = ID_MARKETING_CAMPAIGN,
                companyId = companyId,
                name = "Marketing Campaign",
                category = "MARKETING_CAMPAIGN",
                description = "Proposal -> Research -> Content -> Design -> Manager Review -> Owner Publication Gate -> Evaluation Report.",
                stepsSpecJson = JSONArray().apply {
                    put(stepSpec("proposal", 1, "Campaign Proposal", "Draft structured campaign brief, target audience placeholders, and channels.", "MARKETING"))
                    put(stepSpec("research", 2, "Market Research Brief", "Search internal knowledge for verified positioning and summarize gaps.", "RESEARCH", listOf("proposal"), toolId = "knowledge.search", parallelGroup = "prep"))
                    put(stepSpec("content", 3, "Content Draft", "Create messaging draft referencing only owner-provided inputs and verified facts.", "MARKETING", listOf("proposal"), parallelGroup = "prep"))
                    put(stepSpec("design", 4, "Creative Specification", "Produce visual layout brief and asset checklist aligned with the draft.", "MARKETING", listOf("research", "content")))
                    put(stepSpec("manager_review", 5, "Independent Manager Review", "Verify completeness, accuracy, and consistency across campaign drafts.", "OPERATIONS", listOf("design")))
                    put(stepSpec("owner_publish_gate", 6, "Owner Publication Approval", "Gate any outbound publication behind explicit human Owner approval.", "LEGAL", listOf("manager_review"), toolId = "external.publish", riskLevel = RiskLevel.HIGH, requiresApproval = true, approvalActionType = "EXTERNAL_PUBLISH", isMandatory = true))
                    put(stepSpec("evaluation_report", 7, "Evaluation Template", "Prepare post-campaign KPI tracking report template (no fabricated metrics).", "MARKETING", listOf("owner_publish_gate"), expectedFormat = "MD", condition = "STEP_PASSED:manager_review", isMandatory = false))
                }.toString(),
                isBuiltIn = true,
                versionNumber = 1,
                updatedAt = now
            ),
            WorkflowTemplateEntity(
                id = ID_CUSTOMER_ONBOARDING,
                companyId = companyId,
                name = "Customer Onboarding",
                category = "CUSTOMER_ONBOARDING",
                description = "Sales Intake -> Operations Tasks -> Finance Documentation -> Support Handover -> Management Tracking.",
                stepsSpecJson = JSONArray().apply {
                    put(stepSpec("sales_intake", 1, "Sales Intake Record", "Capture structured intake checklist from owner-supplied client details.", "SALES"))
                    put(stepSpec("ops_tasks", 2, "Operations Setup Plan", "Create operational provisioning task checklist for delivery readiness.", "OPERATIONS", listOf("sales_intake"), toolId = "document.create", parallelGroup = "setup"))
                    put(stepSpec("finance_docs", 3, "Finance Documentation", "Draft billing and invoicing documentation template (no unverified amounts).", "FINANCE", listOf("sales_intake"), toolId = "document.create", parallelGroup = "setup"))
                    put(stepSpec("support_handover", 4, "Support Handover Brief", "Assemble support readiness notes, escalation contacts, and SLA checklist.", "OPERATIONS", listOf("ops_tasks", "finance_docs")))
                    put(stepSpec("management_tracking", 5, "Management Tracking Sheet", "Generate onboarding status workbook for leadership visibility.", "OPERATIONS", listOf("support_handover"), toolId = "spreadsheet.create", expectedFormat = "XLSX"))
                }.toString(),
                isBuiltIn = true,
                versionNumber = 1,
                updatedAt = now
            ),
            WorkflowTemplateEntity(
                id = ID_FINANCIAL_REPORTING,
                companyId = companyId,
                name = "Financial Reporting",
                category = "FINANCIAL_REPORTING",
                description = "Record Collection -> Accounting Calculations -> Consistency Review -> Report Generation -> Owner Delivery.",
                stepsSpecJson = JSONArray().apply {
                    put(stepSpec("collect_records", 1, "Collect Financial Records", "Query authorized internal records and note missing source statements.", "FINANCE", toolId = "knowledge.search"))
                    put(stepSpec("accounting_calc", 2, "Accounting Calculation Sheet", "Produce structured workbook template for verified figures only.", "FINANCE", listOf("collect_records"), toolId = "spreadsheet.create", expectedFormat = "XLSX"))
                    put(stepSpec("consistency_review", 3, "Consistency & Compliance Review", "Independent check for reconciliation accuracy and policy compliance.", "LEGAL", listOf("accounting_calc")))
                    put(stepSpec("generate_report", 4, "Financial Report PDF", "Generate formatted local PDF summary from verified inputs.", "FINANCE", listOf("consistency_review"), toolId = "pdf.create", expectedFormat = "PDF"))
                    put(stepSpec("owner_delivery", 5, "Owner Delivery Summary", "Record final internal summary and highlight any gaps requiring Owner input.", "FINANCE", listOf("generate_report"), toolId = "document.create", expectedFormat = "MD"))
                }.toString(),
                isBuiltIn = true,
                versionNumber = 1,
                updatedAt = now
            )
        )
    }

    suspend fun ensureDefaultTemplates(companyId: String) {
        val existingIds = db.m10Dao().getAllTemplates().filter { it.companyId == companyId }.map { it.id }.toSet()
        val missing = builtInTemplates(companyId).filter { it.id !in existingIds }
        if (missing.isNotEmpty()) {
            db.m10Dao().upsertTemplates(missing)
        }
    }

    suspend fun saveCustomTemplate(
        companyId: String,
        name: String,
        category: String,
        description: String,
        stepsSpecJson: String,
        existingId: String? = null,
        now: Long = System.currentTimeMillis()
    ): WorkflowTemplateEntity {
        require(name.isNotBlank()) { "Template name is required." }
        val arr = JSONArray(stepsSpecJson)
        require(arr.length() > 0) { "Template must contain at least one step." }
        val existing = existingId?.let { db.m10Dao().getTemplateById(it) }
        val tpl = WorkflowTemplateEntity(
            id = existing?.id ?: "tpl-custom-${UUID.randomUUID().toString().take(8)}",
            companyId = companyId,
            name = name.trim().take(120),
            category = category.trim().uppercase().ifBlank { "CUSTOM" },
            description = description.trim().take(400),
            stepsSpecJson = arr.toString(),
            isBuiltIn = false,
            versionNumber = (existing?.versionNumber ?: 0) + 1,
            updatedAt = now
        )
        db.m10Dao().upsertTemplate(tpl)
        return tpl
    }

    suspend fun instantiateWorkflow(
        companyId: String,
        templateId: String,
        title: String,
        objective: String,
        ownerActorId: String = CompanySeeder.OWNER_ID,
        projectId: String? = null,
        idempotencyKey: String? = null,
        now: Long = System.currentTimeMillis()
    ): Pair<WorkflowEntity, List<WorkflowStepEntity>> {
        ensureDefaultTemplates(companyId)
        val template = db.m10Dao().getTemplateById(templateId)
            ?: throw IllegalArgumentException("Workflow template not found: $templateId")

        if (!idempotencyKey.isNullOrBlank()) {
            db.m10Dao().getWorkflowByIdempotencyKey(idempotencyKey)?.let { existing ->
                return existing to db.m10Dao().getStepsForWorkflow(existing.id)
            }
        }

        val departments = db.departmentDao().getAll().filter { it.companyId == companyId }
        val defaultDept = departments.firstOrNull()?.id ?: "dept-ops"

        val wfId = "wf-${UUID.randomUUID().toString().take(10)}"
        val arr = JSONArray(template.stepsSpecJson)
        val steps = mutableListOf<WorkflowStepEntity>()
        var hasParallel = false
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            val deptHint = s.optString("deptHint", "OPERATIONS")
            val dept = departments.firstOrNull {
                it.code.equals(deptHint, ignoreCase = true) || it.name.contains(deptHint, ignoreCase = true)
            }?.id ?: defaultDept
            val depsArr = s.optJSONArray("dependsOn") ?: JSONArray()
            val deps = (0 until depsArr.length()).map { depsArr.optString(it) }.filter { it.isNotBlank() }
            val pGroup = s.optString("parallelGroup", "")
            if (pGroup.isNotBlank()) hasParallel = true
            val stepKey = s.optString("stepKey", "step_${i + 1}")
            steps.add(
                WorkflowStepEntity(
                    id = "wfs-${wfId}-$stepKey",
                    workflowId = wfId,
                    stepKey = stepKey,
                    stepOrder = s.optInt("stepOrder", i + 1),
                    title = s.optString("title", "Step ${i + 1}"),
                    objective = s.optString("objective", objective),
                    departmentId = dept,
                    toolId = s.optString("toolId", "document.create"),
                    toolParamsJson = s.optJSONObject("toolParams")?.toString() ?: "{}",
                    dependsOnStepKeysCsv = deps.joinToString(","),
                    conditionExpression = s.optString("condition", "ALWAYS"),
                    parallelGroup = pGroup,
                    isMandatory = s.optBoolean("isMandatory", true),
                    requiresApproval = s.optBoolean("requiresApproval", false),
                    approvalActionType = s.optString("approvalActionType").takeIf { it.isNotBlank() },
                    riskLevel = s.optString("riskLevel", RiskLevel.LOW.name),
                    expectedFormat = s.optString("expectedFormat", "MD"),
                    status = WorkflowStatus.READY.name,
                    idempotencyKey = if (idempotencyKey.isNullOrBlank()) null else "$idempotencyKey:$stepKey",
                    updatedAt = now
                )
            )
        }

        WorkflowStateMachine.validateStepGraph(steps).getOrThrow()

        val workflow = WorkflowEntity(
            id = wfId,
            companyId = companyId,
            projectId = projectId,
            templateId = template.id,
            title = title.trim().ifBlank { template.name }.take(140),
            objective = objective.trim().ifBlank { template.description }.take(1000),
            ownerActorId = ownerActorId,
            status = WorkflowStatus.READY.name,
            executionMode = if (hasParallel) "MIXED" else "SEQUENTIAL",
            idempotencyKey = idempotencyKey?.takeIf { it.isNotBlank() },
            createdAt = now,
            updatedAt = now
        )
        db.m10Dao().upsertWorkflow(workflow)
        db.m10Dao().upsertSteps(steps)
        return workflow to steps
    }
}
