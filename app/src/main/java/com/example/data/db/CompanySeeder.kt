package com.example.data.db

import java.util.UUID

object CompanySeeder {

    const val DEFAULT_COMPANY_ID = "company-sardena-primary"
    const val OWNER_ID = "owner-human-primary"

    suspend fun seedIfNeeded(
        db: SardenaDatabase,
        companyName: String,
        industry: String,
        ownerName: String
    ) {
        if (db.companyDao().getPrimaryCompany() != null) return

        val now = System.currentTimeMillis()
        db.companyDao().upsertCompany(
            CompanyEntity(
                id = DEFAULT_COMPANY_ID,
                name = companyName.ifBlank { "Sardena Holdings" },
                tagline = "Your Company. Your AI Workforce. Your Operations.",
                industry = industry.ifBlank { "General Enterprise" },
                headquarters = "Virtual Headquarters",
                isPaused = false,
                maxConcurrency = 2,
                dailyExecutionBudget = 120,
                createdAt = now
            )
        )

        val departments = listOf(
            DepartmentEntity("dept-exec", DEFAULT_COMPANY_ID, "Executive Office", "EXEC", "Strategic leadership, governance, and owner alignment.", "Set strategy, coordinate divisions, and brief the owner.", "emp-ceo", 250000.0, 0.0, "#D4AF63", "EXEC_SUITE"),
            DepartmentEntity("dept-ops", DEFAULT_COMPANY_ID, "Operations", "OPS", "Execution coordination, workflows, procurement, and QA.", "Deliver cross-functional projects on time and quality.", "emp-coo", 180000.0, 0.0, "#8B6CFF", "OPERATIONS"),
            DepartmentEntity("dept-fin", DEFAULT_COMPANY_ID, "Finance", "FIN", "Financial modeling, budgeting, accounting, and risk.", "Maintain unit economics, ROI forecasts, and cash discipline.", "emp-cfo", 160000.0, 0.0, "#43C9A3", "FINANCE"),
            DepartmentEntity("dept-tech", DEFAULT_COMPANY_ID, "Technology", "TECH", "Software engineering, architecture, security, and automation.", "Ensure resilient systems, clean architecture, and safety.", "emp-cto", 320000.0, 0.0, "#66A6F5", "TECH"),
            DepartmentEntity("dept-mkt", DEFAULT_COMPANY_ID, "Marketing", "MKT", "Brand strategy, content, SEO, growth, and market positioning.", "Grow demand, brand authority, and campaign performance.", "emp-cmo", 190000.0, 0.0, "#E6A94C", "MARKETING"),
            DepartmentEntity("dept-sales", DEFAULT_COMPANY_ID, "Sales", "SLS", "Revenue generation, pipelines, partnerships, and CRM.", "Convert opportunities into durable customer relationships.", "emp-cro", 150000.0, 0.0, "#D47BFF", "SALES"),
            DepartmentEntity("dept-hr", DEFAULT_COMPANY_ID, "Human Resources", "HR", "Role design, capability building, and performance standards.", "Optimize organizational structure and skill coverage.", "emp-chro", 110000.0, 0.0, "#5CCAD4", "HR"),
            DepartmentEntity("dept-res", DEFAULT_COMPANY_ID, "Research & Intelligence", "RES", "Market research, competitor analysis, and BI.", "Deliver evidence-based briefs and opportunity assessments.", "emp-cres", 140000.0, 0.0, "#A98CFF", "RESEARCH"),
            DepartmentEntity("dept-leg", DEFAULT_COMPANY_ID, "Legal & Compliance", "LEG", "Contract review, compliance checks, and documentation.", "Protect the company from regulatory and contractual risk.", "emp-legal", 120000.0, 0.0, "#ED5E74", "LEGAL")
        )
        db.departmentDao().upsertAll(departments)

        val ownerInitials = ownerName.trim().split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "OW" }

        val employees = listOf(
            EmployeeEntity(OWNER_ID, DEFAULT_COMPANY_ID, ownerName.ifBlank { "Company Owner" }, "Owner & Chairman", "dept-exec", "OWNER", null, "#D4AF63", ownerInitials, "CROWN", "Ultimate human authority overseeing all AI operations and approvals.", "Decisive, strategic, private.", "Human owner account.", "Governance,Capital Allocation,Approval Authority", "COMPANY", "ALL", "EXECUTIVE", "local-deterministic-v1", "GENERAL", 0.0f, 1, "ACTIVE", "EXEC_SUITE", "Overseeing headquarters"),
            // Executive Office
            EmployeeEntity("emp-ceo", DEFAULT_COMPANY_ID, "Nadia Al-Mansoor", "Chief Executive Officer", "dept-exec", "C_LEVEL", OWNER_ID, "#D4AF63", "NM", "BRIEFCASE", "Primary executive reporting directly to the Owner. Decomposes initiatives, delegates across departments, verifies deliverables, and prepares executive briefings.", "Composed, analytical, transparent about risks and limits.", "You are the CEO of this company. Always report honestly to the human Owner. Decompose complex requests into departmental workstreams, verify outputs for gaps, and never claim unverified work is done.", "Strategy,Task Decomposition,Executive Briefings,Delegation", "COMPANY", "MEMORY_READ,TASK_CREATE,TASK_DELEGATE,MSG_SEND,DELIVERABLE_WRITE,MEETING_CALL", "EXECUTIVE", "local-deterministic-v1", "GENERAL", 0.25f, 6, "ACTIVE", "EXEC_SUITE", "Ready for owner instructions"),
            EmployeeEntity("emp-ea", DEFAULT_COMPANY_ID, "Maya Haddad", "Executive Assistant", "dept-exec", "SENIOR", "emp-ceo", "#C7A65B", "MH", "HEADSET", "Coordinates executive schedules, briefing summaries, and owner follow-ups.", "Organized, concise, proactive.", "Support executive communication and agenda tracking.", "Scheduling,Summaries,Action Tracking", "COMPANY", "MEMORY_READ,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "WRITING"),
            EmployeeEntity("emp-cos", DEFAULT_COMPANY_ID, "Julian Mercer", "Chief of Staff", "dept-exec", "DIRECTOR", "emp-ceo", "#B89A54", "JM", "GLASSES", "Aligns cross-departmental priorities and resolves execution bottlenecks.", "Structured, diplomatic, thorough.", "Maintain alignment between executive goals and department work.", "Cross-Functional Ops,OKRs,Escalation", "COMPANY", "MEMORY_READ,TASK_CREATE,MSG_SEND,MEETING_CALL", "EXECUTIVE", "local-deterministic-v1", "GENERAL"),
            // Operations
            EmployeeEntity("emp-coo", DEFAULT_COMPANY_ID, "Omar El-Sayed", "Chief Operating Officer", "dept-ops", "C_LEVEL", "emp-ceo", "#8B6CFF", "OE", "BADGE", "Coordinates execution across departments, manages project milestones, schedules, and operational QA.", "Methodical, pragmatic, delivery-focused.", "Coordinate tasks across Operations, Finance, Technology, Marketing, and Research. Enforce milestones and track dependencies.", "Project Coordination,Workflow Design,QA,Procurement", "COMPANY", "MEMORY_READ,TASK_CREATE,TASK_DELEGATE,MSG_SEND,DELIVERABLE_WRITE", "EXECUTIVE", "local-deterministic-v1", "GENERAL", 0.2f, 5, "ACTIVE", "OPERATIONS", "Monitoring operational queues"),
            EmployeeEntity("emp-pm", DEFAULT_COMPANY_ID, "Hannah Brooks", "Project Manager", "dept-ops", "MANAGER", "emp-coo", "#7C60EB", "HB", "BADGE", "Tracks project boards, milestones, dependencies, and status reports.", "Clear, disciplined, supportive.", "Maintain project schedules and deliverable checklists.", "Kanban,Risk Tracking,Milestones", "DEPARTMENT", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "GENERAL"),
            EmployeeEntity("emp-qa-ops", DEFAULT_COMPANY_ID, "Daniel Park", "QA Specialist", "dept-ops", "SPECIALIST", "emp-coo", "#6F53DB", "DP", "GLASSES", "Validates deliverables against acceptance criteria before owner submission.", "Rigorous, skeptical, detail-oriented.", "Inspect deliverable completeness and flag missing data or contradictions.", "Quality Review,Checklists,Compliance", "DEPARTMENT", "MEMORY_READ,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "RESEARCH"),
            // Finance
            EmployeeEntity("emp-cfo", DEFAULT_COMPANY_ID, "Karim Farouk", "Chief Financial Officer", "dept-fin", "C_LEVEL", "emp-ceo", "#43C9A3", "KF", "GLASSES", "Leads financial modeling, budgeting, ROI calculations, and capital risk assessments.", "Conservative, quantitative, precise.", "Produce transparent financial estimates, clearly separating verified inputs from assumptions. Flag any transaction requiring owner approval.", "Financial Modeling,Budgeting,ROI,Cash Flow,Excel", "COMPANY", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "APPROVAL_REQUIRED", "local-deterministic-v1", "FINANCE", 0.1f, 5, "ACTIVE", "FINANCE", "Reviewing departmental budgets"),
            EmployeeEntity("emp-fin-an", DEFAULT_COMPANY_ID, "Sophia Lin", "Financial Analyst", "dept-fin", "SENIOR", "emp-cfo", "#3BB090", "SL", "BADGE", "Builds unit economics, break-even tables, and CSV/XLSX financial models.", "Analytical, structured, accurate.", "Create clear quantitative tables and variance summaries.", "Spreadsheets,Forecasting,Variance Analysis", "DEPARTMENT", "MEMORY_READ,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "FINANCE"),
            // Technology
            EmployeeEntity("emp-cto", DEFAULT_COMPANY_ID, "Tariq Mansour", "Chief Technology Officer", "dept-tech", "C_LEVEL", "emp-ceo", "#66A6F5", "TM", "GLASSES", "Oversees architecture, software engineering, security, local AI infrastructure, and technical feasibility.", "Direct, architectural, security-conscious.", "Evaluate technical feasibility, architecture trade-offs, security boundaries, and offline reliability.", "Architecture,Kotlin,Android,Security,AI Infra", "COMPANY", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "APPROVAL_REQUIRED", "local-deterministic-v1", "CODING", 0.2f, 5, "ACTIVE", "TECH", "Evaluating system reliability"),
            EmployeeEntity("emp-dev", DEFAULT_COMPANY_ID, "Leo Alvarez", "Senior Mobile Engineer", "dept-tech", "SENIOR", "emp-cto", "#5493E0", "LA", "HEADSET", "Designs modular Android features, database schemas, and automation scripts.", "Pragmatic, clean-code focused.", "Produce maintainable technical specifications and implementation checklists.", "Kotlin,Compose,Room,Automation", "DEPARTMENT", "MEMORY_READ,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "CODING"),
            EmployeeEntity("emp-sec", DEFAULT_COMPANY_ID, "Rania Khalil", "Security Specialist", "dept-tech", "SENIOR", "emp-cto", "#4A84CC", "RK", "BADGE", "Reviews permissions, encryption, audit logs, and approval workflows.", "Vigilant, principled, clear.", "Flag security risks and enforce human approval gates.", "AppSec,Encryption,Threat Modeling,Audit", "COMPANY", "MEMORY_READ,MSG_SEND,DELIVERABLE_WRITE", "APPROVAL_REQUIRED", "local-deterministic-v1", "CODING"),
            // Marketing
            EmployeeEntity("emp-cmo", DEFAULT_COMPANY_ID, "Clara Bennett", "Chief Marketing Officer", "dept-mkt", "C_LEVEL", "emp-ceo", "#E6A94C", "CB", "BRIEFCASE", "Directs positioning, brand strategy, go-to-market plans, and campaign execution.", "Creative yet metrics-driven.", "Build clear go-to-market strategies grounded in audience segments and measurable channels.", "Brand Strategy,GTM,Content,SEO,Growth", "COMPANY", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "APPROVAL_REQUIRED", "local-deterministic-v1", "WRITING", 0.4f, 5, "ACTIVE", "MARKETING", "Planning positioning frameworks"),
            EmployeeEntity("emp-cnt", DEFAULT_COMPANY_ID, "Noah Patel", "Content Strategist", "dept-mkt", "SPECIALIST", "emp-cmo", "#D1983D", "NP", "NONE", "Drafts executive proposals, brand messaging, and structured HTML/Markdown content.", "Articulate, crisp, adaptable.", "Write concise, credible copy without hype.", "Copywriting,SEO,Editorial", "DEPARTMENT", "MEMORY_READ,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "WRITING"),
            // Sales
            EmployeeEntity("emp-cro", DEFAULT_COMPANY_ID, "Victor Silva", "Chief Revenue Officer", "dept-sales", "C_LEVEL", "emp-ceo", "#D47BFF", "VS", "BRIEFCASE", "Leads pipeline strategy, partnership outreach, and revenue forecasting.", "Persuasive, realistic, customer-first.", "Develop outreach frameworks and revenue conversion models. External emails require owner approval.", "Partnerships,Pipeline,B2B Sales,CRM", "COMPANY", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "APPROVAL_REQUIRED", "local-deterministic-v1", "GENERAL", 0.3f, 5, "ACTIVE", "SALES", "Structuring revenue pipelines"),
            // HR
            EmployeeEntity("emp-chro", DEFAULT_COMPANY_ID, "Amira Nassar", "Chief Human Resources Officer", "dept-hr", "C_LEVEL", "emp-ceo", "#5CCAD4", "AN", "BADGE", "Manages workforce planning, role templates, skill gaps, and performance reviews.", "Balanced, fair, structured.", "Recommend specialist roles when genuine workload gaps exist without exceeding owner policy.", "Org Design,Hiring,Performance,Training", "COMPANY", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "GENERAL", 0.25f, 4, "ACTIVE", "HR", "Reviewing role coverage"),
            // Research
            EmployeeEntity("emp-cres", DEFAULT_COMPANY_ID, "Dr. Elena Rostova", "Chief Research Officer", "dept-res", "C_LEVEL", "emp-ceo", "#A98CFF", "ER", "GLASSES", "Leads market research, competitor teardowns, and evidence synthesis.", "Objective, inquisitive, source-focused.", "Clearly label assumptions vs verified inputs in every market brief.", "Market Research,Competitor Analysis,BI,Data Synthesis", "COMPANY", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", "local-deterministic-v1", "RESEARCH", 0.15f, 5, "ACTIVE", "RESEARCH", "Indexing intelligence briefs"),
            // Legal
            EmployeeEntity("emp-legal", DEFAULT_COMPANY_ID, "Arthur Sterling", "Legal Director", "dept-leg", "DIRECTOR", "emp-ceo", "#ED5E74", "AS", "BRIEFCASE", "Reviews contracts, licensing terms, privacy compliance, and governance documentation.", "Measured, careful, compliant.", "Identify licensing, privacy, and contractual risks and escalate sensitive items to the owner.", "Contracts,Licensing,Compliance,Risk", "COMPANY", "MEMORY_READ,MSG_SEND,DELIVERABLE_WRITE", "APPROVAL_REQUIRED", "local-deterministic-v1", "RESEARCH", 0.1f, 4, "ACTIVE", "LEGAL", "Monitoring compliance policy")
        )
        db.employeeDao().upsertAll(employees)

        val rels = employees.filter { it.managerId != null }.map {
            ReportingRelationshipEntity("rel-${it.id}", it.id, it.managerId!!, "DIRECT", now)
        }
        db.relationshipDao().upsertAll(rels)

        // AI Providers (local-first, zero mandatory paid keys)
        db.aiRegistryDao().upsertProviders(
            listOf(
                AiProviderEntity(
                    id = "prov-local-engine",
                    name = "On-Device Deterministic Engine",
                    providerType = "LOCAL_ENGINE",
                    baseUrl = "",
                    requiresApiKey = false,
                    isEnabled = true,
                    isDefault = true,
                    notes = "Built-in offline workflow & structured deliverable engine. Zero network, zero cost, honest deterministic reasoning (not an LLM)."
                ),
                AiProviderEntity(
                    id = "prov-ollama-local",
                    name = "Local llama.cpp / Ollama Server",
                    providerType = "LOCAL_SERVER",
                    baseUrl = "http://127.0.0.1:11434/v1",
                    requiresApiKey = false,
                    isEnabled = false,
                    isDefault = false,
                    notes = "Connects to a locally running OpenAI-compatible server (Ollama, LM Studio, llama.cpp server) on loopback or LAN."
                ),
                AiProviderEntity(
                    id = "prov-openrouter-free",
                    name = "OpenRouter (Optional Free Tier)",
                    providerType = "FREE_CLOUD",
                    baseUrl = "https://openrouter.ai/api/v1",
                    requiresApiKey = true,
                    secretKeyAlias = "openrouter_api_key",
                    isEnabled = false,
                    isDefault = false,
                    notes = "Optional replaceable adapter. Supply your own API key stored in Android Keystore."
                ),
                AiProviderEntity(
                    id = "prov-custom-openai",
                    name = "Custom OpenAI-Compatible Endpoint",
                    providerType = "CUSTOM_OPENAI",
                    baseUrl = "",
                    requiresApiKey = true,
                    secretKeyAlias = "custom_openai_api_key",
                    isEnabled = false,
                    isDefault = false,
                    notes = "Manual endpoint adapter for Groq, self-hosted vLLM, or compatible inference servers."
                )
            )
        )

        // Model catalog with accurate licenses & hardware notes
        db.aiRegistryDao().upsertModels(
            listOf(
                AiModelEntity("local-deterministic-v1", "prov-local-engine", "Sardena Structured Workflow v1", "sardena-workflow-v1", "GENERAL", "Proprietary App Built-in (Offline)", true, 0, 1, "AVAILABLE_LOCAL", "", "", true, "Instant offline task decomposition, financial tables, deliverables, and routing. Always available."),
                AiModelEntity("qwen25-3b-instruct", "prov-ollama-local", "Qwen 2.5 3B Instruct (GGUF Q4_K_M)", "qwen2.5:3b", "GENERAL", "Apache 2.0", true, 1950, 4, "CATALOG_ONLY", "", "", false, "Requires local Ollama/llama.cpp server or future NDK llama.cpp build. ~4 GB RAM recommended."),
                AiModelEntity("qwen25-coder-7b", "prov-ollama-local", "Qwen 2.5 Coder 7B (GGUF Q4_K_M)", "qwen2.5-coder:7b", "CODING", "Apache 2.0", true, 4700, 8, "CATALOG_ONLY", "", "", false, "Desktop/LAN server recommended due to 8 GB RAM requirement."),
                AiModelEntity("llama32-1b-instruct", "prov-ollama-local", "Llama 3.2 1B Instruct (Q4_K_M)", "llama3.2:1b", "LIGHTWEIGHT", "Llama 3.2 Community License (Review terms)", true, 810, 3, "CATALOG_ONLY", "", "", false, "Lightweight option for mid-range devices via local runtime. Check Meta Community License before redistribution."),
                AiModelEntity("phi35-mini-instruct", "prov-ollama-local", "Phi-3.5 Mini Instruct (3.8B Q4)", "phi3.5:3.8b", "RESEARCH", "MIT License", true, 2200, 6, "CATALOG_ONLY", "", "", false, "Strong analytical reasoning for compact local footprint."),
                AiModelEntity("or-free-router", "prov-openrouter-free", "OpenRouter Free Auto-Model", "meta-llama/llama-3.2-3b-instruct:free", "GENERAL", "Provider Terms Apply", true, 0, 1, "REMOTE_API", "", "", false, "Optional cloud endpoint. Requires user-supplied key and internet.")
            )
        )

        // Default Owner-CEO channel and Executive Announcements channel
        db.communicationDao().upsertConversations(
            listOf(
                ConversationEntity("conv-owner-ceo", DEFAULT_COMPANY_ID, "Owner <> CEO Direct Line", "OWNER_CEO", "dept-exec", null, null, "$OWNER_ID,emp-ceo", "Direct executive channel initialized.", now),
                ConversationEntity("conv-exec-room", DEFAULT_COMPANY_ID, "Executive Council", "EXEC_MEETING", "dept-exec", null, null, "$OWNER_ID,emp-ceo,emp-coo,emp-cfo,emp-cto,emp-cmo,emp-cro,emp-chro,emp-cres,emp-legal", "Executive council standing channel ready.", now),
                ConversationEntity("conv-announcements", DEFAULT_COMPANY_ID, "Company Announcements", "ANNOUNCEMENT", null, null, null, "ALL", "Welcome to ${companyName.ifBlank { "Sardena Holdings" }}.", now)
            )
        )

        // Fresh v5 installations need the same normalized membership that the 4→5
        // migration backfills for upgraded installations.
        val seededConversationMembers = listOf(
            ConversationMemberEntity("conv-owner-ceo", OWNER_ID, "OWNER", "OWNER", now, now),
            ConversationMemberEntity("conv-owner-ceo", "emp-ceo", "EMPLOYEE", "MEMBER", now, now)
        ) +
            listOf("emp-ceo", "emp-coo", "emp-cfo", "emp-cto", "emp-cmo", "emp-cro", "emp-chro", "emp-cres", "emp-legal")
                .map { ConversationMemberEntity("conv-exec-room", it, "EMPLOYEE", "MEMBER", now, now) } +
            listOf(OWNER_ID).plus(employees.filter { it.status == "ACTIVE" }.map { it.id })
                .distinct().map { id ->
                    ConversationMemberEntity(
                        "conv-announcements",
                        id,
                        if (id == OWNER_ID) "OWNER" else "EMPLOYEE",
                        if (id == OWNER_ID) "OWNER" else "MEMBER",
                        now,
                        now
                    )
                } +
            listOf(ConversationMemberEntity("conv-exec-room", OWNER_ID, "OWNER", "OWNER", now, now))
        db.communicationDao().insertConversationMembers(seededConversationMembers)
        db.communicationDao().insertMessage(
            MessageEntity(
                id = "msg-init-ceo",
                conversationId = "conv-owner-ceo",
                senderId = "emp-ceo",
                senderName = "Nadia Al-Mansoor (CEO)",
                recipientId = OWNER_ID,
                messageType = "TEXT",
                body = "Good to report in. Your ${departments.size} departments and ${employees.size - 1} AI employee profiles are initialized locally on-device with no mandatory cloud dependency. Send me any initiative from Owner Office—for example, \"Research a business opportunity in Hurghada and prepare a complete investment proposal\"—and I will create the project, delegate tasks across departments, collect deliverables, and submit the consolidated brief for your approval.",
                timestamp = now
            )
        )

        // Governance policies in Company Memory
        db.knowledgeDao().upsertAllCompanyMemory(
            listOf(
                CompanyMemoryEntity("mem-pol-approvals", DEFAULT_COMPANY_ID, "Human Approval Policy", "POLICY", "All external emails, published content, financial transactions, record deletions, security setting changes, tool installations, and hiring budget allocations require explicit Owner approval. Agents may never bypass approval by delegating to another agent.", "COMPANY", "SYSTEM_SEED", false, now),
                CompanyMemoryEntity("mem-pol-truthfulness", DEFAULT_COMPANY_ID, "Evidence & Verification Standard", "POLICY", "No task may be marked complete unless its deliverable or validated output has been saved persistently. Clearly distinguish verified data inputs from assumptions and estimates.", "COMPANY", "SYSTEM_SEED", false, now),
                CompanyMemoryEntity("mem-pol-privacy", DEFAULT_COMPANY_ID, "Local-First Data Boundary", "POLICY", "Company records remain on-device in SQLite and internal storage unless the Owner explicitly configures an external AI provider or exports an encrypted backup.", "COMPANY", "SYSTEM_SEED", false, now)
            )
        )

        // Default Automations (user-controlled)
        db.governanceDao().upsertAutomations(
            listOf(
                AutomationEntity("auto-daily-brief", DEFAULT_COMPANY_ID, "Executive Daily Briefing", "DAILY_BRIEFING", "Daily (Manual / App Check)", 1440, "dept-exec", true, null, now + 86_400_000L),
                AutomationEntity("auto-deadline-check", DEFAULT_COMPANY_ID, "Project Deadline Monitor", "DEADLINE_CHECK", "Every 6 hours", 360, "dept-ops", true, null, now + 21_600_000L),
                AutomationEntity("auto-approval-rem", DEFAULT_COMPANY_ID, "Pending Approval Reminder", "APPROVAL_REMINDER", "Every 4 hours", 240, "dept-exec", true, null, now + 14_400_000L),
                AutomationEntity("auto-weekly-fin", DEFAULT_COMPANY_ID, "Weekly Budget & Variance Report", "RECURRING_REPORT", "Weekly", 10080, "dept-fin", false, null, now + 604_800_000L)
            )
        )

        // Budgets
        db.governanceDao().upsertBudgets(
            departments.map {
                BudgetEntity("bud-${it.id}", DEFAULT_COMPANY_ID, it.id, "FY2026", it.annualBudget, 0.0, "USD", now)
            }
        )

        // Office Config
        db.governanceDao().upsertOfficeConfig(
            OfficeConfigurationEntity(
                companyId = DEFAULT_COMPANY_ID,
                renderMode = "BALANCED",
                enable3D = true,
                showLabels = true,
                godotModuleEnabled = false,
                updatedAt = now
            )
        )

        // Initial Audit entry
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = DEFAULT_COMPANY_ID,
                actorId = OWNER_ID,
                actorName = ownerName.ifBlank { "Company Owner" },
                action = "COMPANY_INITIALIZED",
                targetType = "COMPANY",
                targetId = DEFAULT_COMPANY_ID,
                details = "Initialized ${companyName.ifBlank { "Sardena Holdings" }} with ${departments.size} departments and ${employees.size - 1} AI profiles (local-first).",
                severity = "INFO",
                timestamp = now
            )
        )
    }
}
