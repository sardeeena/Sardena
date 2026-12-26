package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.db.CompanySeeder
import com.example.ui.components.StatusBadge
import com.example.ui.office.VirtualOfficeScreen
import com.example.ui.screens.*
import com.example.ui.theme.SardenaTheme
import kotlinx.coroutines.launch

data class SardenaDestination(
    val route: String,
    val label: String,
    val iconSelected: ImageVector,
    val iconUnselected: ImageVector,
    val primaryBar: Boolean = false
)

val ALL_DESTINATIONS = listOf(
    SardenaDestination("hq", "Company HQ", Icons.Filled.Dashboard, Icons.Outlined.Dashboard, true),
    SardenaDestination("office", "Virtual Office", Icons.Filled.Apartment, Icons.Outlined.Apartment, true),
    SardenaDestination("owner", "Owner Office", Icons.Filled.Shield, Icons.Outlined.Shield, true),
    SardenaDestination("ceo", "CEO Command", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, false),
    SardenaDestination("projects", "Projects", Icons.Filled.Folder, Icons.Outlined.Folder, true),
    SardenaDestination("messages", "Messages", Icons.Filled.Chat, Icons.Outlined.Chat, true),
    SardenaDestination("departments", "Departments", Icons.Filled.AccountTree, Icons.Outlined.AccountTree, false),
    SardenaDestination("employees", "Employees", Icons.Filled.Groups, Icons.Outlined.Groups, false),
    SardenaDestination("tasks", "Tasks", Icons.Filled.TaskAlt, Icons.Outlined.TaskAlt, false),
    SardenaDestination("reports", "Reports", Icons.Filled.Description, Icons.Outlined.Description, false),
    SardenaDestination("settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, false)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SardenaApp(viewModel: SardenaViewModel, initialConversationId: String? = null) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val officeEvents by viewModel.officeEvents.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch {
            snackbarHostState.showSnackbar(
                if (granted) "Message notifications enabled."
                else "Notifications are still disabled. Enable Sardena notifications in Android app settings."
            )
        }
    }

    var currentRoute by remember { mutableStateOf(if (initialConversationId == null) "hq" else "messages") }
    var activeConversationId by remember { mutableStateOf(initialConversationId) }
    var selectedProfileEmployeeId by remember { mutableStateOf<String?>(null) }
    var showNotifications by remember { mutableStateOf(false) }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    when (val gate = state.authGate) {
        AuthGateState.Loading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            return
        }
        AuthGateState.NeedsOnboarding -> {
            OnboardingScreen(onInitialize = viewModel::completeOnboarding)
            return
        }
        is AuthGateState.Locked -> {
            LockScreen(owner = gate.owner, onUnlock = viewModel::unlockWithPasscode)
            return
        }
        is AuthGateState.Unlocked -> Unit
    }

    // Back handler returns secondary destinations to Company HQ
    BackHandler(enabled = currentRoute != "hq") {
        if (currentRoute == "messages" && activeConversationId != null) {
            activeConversationId = null
        } else {
            currentRoute = "hq"
        }
    }

    val unreadCount = state.notifications.count { !it.isRead }
    val pendingApprovals = state.approvals.count { it.status == "PENDING" }
    val currentDest = ALL_DESTINATIONS.firstOrNull { it.route == currentRoute } ?: ALL_DESTINATIONS.first()

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(290.dp)
            ) {
                Column(modifier = Modifier.fillMaxHeight().safeDrawingPadding().padding(12.dp)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_sardena_mark),
                            contentDescription = "Sardena OPS",
                            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                        Column {
                            Text("Sardena OPS", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                state.company?.name ?: "Private Headquarters",
                                style = MaterialTheme.typography.labelSmall,
                                color = SardenaTheme.extended.gold
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(8.dp))
                    ALL_DESTINATIONS.forEach { dest ->
                        val badgeCount = when (dest.route) {
                            "owner" -> pendingApprovals
                            "departments" -> state.departments.size
                            "employees" -> state.employees.size
                            else -> 0
                        }
                        NavigationDrawerItem(
                            selected = currentRoute == dest.route,
                            onClick = {
                                currentRoute = dest.route
                                scope.launch { drawerState.close() }
                            },
                            icon = {
                                Icon(
                                    if (currentRoute == dest.route) dest.iconSelected else dest.iconUnselected,
                                    contentDescription = dest.label
                                )
                            },
                            label = { Text(dest.label) },
                            badge = if (badgeCount > 0) {
                                { StatusBadge(badgeCount.toString(), if (dest.route == "owner") SardenaTheme.extended.amber else MaterialTheme.colorScheme.primary) }
                            } else null,
                            modifier = Modifier.padding(vertical = 2.dp).testTag("drawer_${dest.route}")
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.testTag("nav_drawer_button")
                        ) {
                            Icon(Icons.Filled.Menu, contentDescription = "Open navigation drawer")
                        }
                    },
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(currentDest.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            if (state.company?.isPaused == true) {
                                StatusBadge("STOPPED", SardenaTheme.extended.crimson)
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showNotifications = true },
                            modifier = Modifier.testTag("notifications_button")
                        ) {
                            BadgedBox(badge = { if (unreadCount > 0) Badge { Text(unreadCount.toString()) } }) {
                                Icon(Icons.Outlined.Notifications, contentDescription = "Notifications")
                            }
                        }
                        IconButton(onClick = { currentRoute = "settings" }) {
                            Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    windowInsets = WindowInsets.navigationBars
                ) {
                    ALL_DESTINATIONS.filter { it.primaryBar }.forEach { dest ->
                        NavigationBarItem(
                            selected = currentRoute == dest.route,
                            onClick = { currentRoute = dest.route },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (dest.route == "owner" && pendingApprovals > 0) {
                                            Badge { Text(pendingApprovals.toString()) }
                                        }
                                    }
                                ) {
                                    Icon(
                                        if (currentRoute == dest.route) dest.iconSelected else dest.iconUnselected,
                                        contentDescription = dest.label
                                    )
                                }
                            },
                            label = { Text(dest.label.split(" ").first(), maxLines = 1) },
                            modifier = Modifier.testTag("bottom_nav_${dest.route}")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                when (currentRoute) {
                    "hq" -> CompanyHqScreen(
                        state = state,
                        onNavigate = { route -> currentRoute = route },
                        onEmergencyStop = viewModel::emergencyStop,
                        onResumeOps = viewModel::resumeOps
                    )
                    "office" -> VirtualOfficeScreen(
                        departments = state.departments,
                        employees = state.employees,
                        officeConfig = state.officeConfig,
                        events = officeEvents,
                        isCompanyPaused = state.company?.isPaused == true,
                        onUpdateConfig = viewModel::updateOfficeConfig,
                        onMessageEmployee = { emp ->
                            viewModel.startOrCreateDirectChat(emp) { convId ->
                                activeConversationId = convId
                                currentRoute = "messages"
                            }
                        },
                        onCallMeeting = viewModel::callExecutiveMeeting,
                        tasks = state.tasks,
                        meetings = state.meetings,
                        deliverables = state.deliverables,
                        conversations = state.conversations,
                        recentMessages = state.recentMessages,
                        snapshotOverride = state.officeSnapshot,
                        bridgeStats = state.bridgeStats,
                        bridgeDiagnostics = state.bridgeDiagnostics,
                        onOpenEmployeeProfile = { emp ->
                            selectedProfileEmployeeId = emp.id
                            currentRoute = "employees"
                        },
                        onOpenDepartment = { currentRoute = "departments" },
                        onOpenTask = { currentRoute = "tasks" },
                        onEndMeeting = viewModel::endMeeting,
                        onOfficeVisible = viewModel::onOfficeScreenVisible,
                        onOfficeHidden = viewModel::onOfficeScreenHidden,
                        onResyncOffice = viewModel::resyncOffice,
                        onFocusZone = viewModel::focusOfficeZone,
                        onFollowEmployee = viewModel::followOfficeEmployee,
                        onResetCamera = viewModel::resetOfficeCamera,
                        workflows = state.workflows,
                        onOpenWorkflow = { currentRoute = "owner" }
                    )
                    "departments" -> DepartmentsScreen(
                        departments = state.departments,
                        employees = state.employees,
                        tasks = state.tasks,
                        onCreateDepartment = viewModel::createDepartment,
                        onTogglePause = viewModel::toggleDepartmentPause,
                        onDeleteDepartment = viewModel::deleteDepartment,
                        onOpenDepartmentChannel = { department ->
                            viewModel.openDepartmentChannel(department.id) { id -> activeConversationId = id; currentRoute = "messages" }
                        }
                    )
                    "employees" -> EmployeesScreen(
                        employees = state.employees,
                        departments = state.departments,
                        models = state.models,
                        onHireEmployee = viewModel::hireEmployee,
                        onCloneEmployee = viewModel::cloneEmployee,
                        onUpdateStatus = viewModel::updateEmployeeStatus,
                        onDeleteEmployee = viewModel::deleteEmployeeSafely,
                        onAssignModel = viewModel::assignModelToEmployee,
                        onMessageEmployee = { emp ->
                            viewModel.startOrCreateDirectChat(emp) { convId ->
                                activeConversationId = convId
                                currentRoute = "messages"
                            }
                        },
                        initialSelectedEmployeeId = selectedProfileEmployeeId,
                        onConsumeInitialSelection = { selectedProfileEmployeeId = null },
                        onTransferEmployee = viewModel::transferEmployee,
                        onChangeManager = viewModel::changeEmployeeManager
                    )
                    "projects" -> ProjectsTasksScreen(
                        projects = state.projects,
                        tasks = state.tasks,
                        dependencies = state.taskDependencies,
                        approvals = state.approvals,
                        departments = state.departments,
                        employees = state.employees,
                        initialShowTasks = false,
                        observeExecutions = viewModel::observeExecutions,
                        onCreateProject = viewModel::createProject,
                        onCreateTask = viewModel::createTask,
                        onRunTaskNow = viewModel::runTaskNow,
                        onRetryTask = viewModel::retryTask,
                        onCancelTask = viewModel::cancelTask,
                        onMoveTaskStatus = viewModel::moveTaskStatus,
                        onOpenProjectChannel = { project ->
                            viewModel.openProjectChannel(project.id) { id -> activeConversationId = id; currentRoute = "messages" }
                        },
                        onOpenTaskDiscussion = { task ->
                            viewModel.openTaskDiscussion(task.id) { id -> activeConversationId = id; currentRoute = "messages" }
                        }
                    )
                    "tasks" -> ProjectsTasksScreen(
                        projects = state.projects,
                        tasks = state.tasks,
                        dependencies = state.taskDependencies,
                        approvals = state.approvals,
                        departments = state.departments,
                        employees = state.employees,
                        initialShowTasks = true,
                        observeExecutions = viewModel::observeExecutions,
                        onCreateProject = viewModel::createProject,
                        onCreateTask = viewModel::createTask,
                        onRunTaskNow = viewModel::runTaskNow,
                        onRetryTask = viewModel::retryTask,
                        onCancelTask = viewModel::cancelTask,
                        onMoveTaskStatus = viewModel::moveTaskStatus,
                        onOpenProjectChannel = { project ->
                            viewModel.openProjectChannel(project.id) { id -> activeConversationId = id; currentRoute = "messages" }
                        },
                        onOpenTaskDiscussion = { task ->
                            viewModel.openTaskDiscussion(task.id) { id -> activeConversationId = id; currentRoute = "messages" }
                        }
                    )
                    "messages" -> MessagesScreen(
                        conversations = state.conversations,
                        initialConversationId = activeConversationId,
                        observeMessages = viewModel::observeMessages,
                        searchMessages = viewModel::searchMessages,
                        onSendMessage = viewModel::sendChatMessage,
                        employees = state.employees,
                        onCreateGroup = viewModel::createGroupConversation,
                        onMarkRead = viewModel::markConversationRead,
                        observeUnreadCount = viewModel::observeConversationUnreadCount,
                        observeMembers = viewModel::observeConversationMembers,
                        onAddMember = viewModel::addConversationMember,
                        onRemoveMember = viewModel::removeConversationMember,
                        onRenameConversation = viewModel::renameConversation,
                        onToggleMute = viewModel::toggleConversationMute,
                        onToggleArchive = viewModel::toggleConversationArchive,
                        onEditMessage = viewModel::editChatMessage,
                        onDeleteMessage = viewModel::deleteChatMessage,
                        onPinMessage = viewModel::pinChatMessage,
                        onReact = viewModel::reactToMessage,
                        observeReactions = viewModel::observeMessageReactions,
                        onAttachFile = viewModel::attachFileToConversation,
                        onOpenAttachment = viewModel::openConversationAttachment,
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= 33) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onRequestAgentCollaboration = viewModel::requestAgentCollaboration,
                        onRequestTeamCollaboration = viewModel::requestTeamCollaboration
                    )
                    "reports" -> ReportsDeliverablesScreen(
                        deliverables = state.deliverables,
                        fileManager = viewModel.fileManager,
                        actorId = CompanySeeder.OWNER_ID,
                        companyId = state.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID,
                        onGenerateReport = viewModel::generateCustomReport
                    )
                    "owner" -> OwnerOfficeScreen(
                        state = state,
                        onSubmitDirective = { text -> viewModel.submitDirective(text) },
                        onDecideApproval = viewModel::decideApproval,
                        onExecuteApproved = viewModel::executeApprovedAction,
                        onEmergencyStop = viewModel::emergencyStop,
                        onResumeOps = viewModel::resumeOps,
                        onEndMeeting = viewModel::endMeeting,
                        onLockSession = viewModel::lockSession,
                        onRefreshSummary = viewModel::refreshOperationalSummary,
                        onAdvanceDiscussion = viewModel::advanceDiscussionRound,
                        onDissolveTeam = viewModel::dissolveTeam,
                        onUpdateCollaborationLimits = viewModel::updateCollaborationLimits,
                        onToggleDepartmentPause = viewModel::toggleDepartmentPause,
                        onOpenMessages = { currentRoute = "messages" },
                        onCreateWorkflowFromTemplate = { tplId, title -> viewModel.createWorkflowFromTemplate(tplId, title) },
                        onRunWorkflow = viewModel::runWorkflow,
                        onPauseWorkflow = viewModel::pauseWorkflow,
                        onResumeWorkflow = viewModel::resumeWorkflow,
                        onCancelWorkflow = viewModel::cancelWorkflow,
                        onRetryWorkflow = viewModel::retryWorkflow,
                        onApproveLearning = viewModel::approveLearningRecord,
                        onRefreshOperationsMetrics = viewModel::refreshOperationsMetrics
                    )
                    "ceo" -> CeoCommandScreen(
                        state = state,
                        observeMessages = viewModel::observeMessages,
                        onSendMessage = viewModel::sendCeoMessage,
                        onNewConversation = { cb -> viewModel.startNewCeoConversation(onCreated = cb) },
                        onExecutePlan = viewModel::executeCeoPlan,
                        onCancelPlan = viewModel::cancelCeoPlan,
                        onRequestBriefing = viewModel::requestConsolidatedBriefing,
                        onDecideApproval = viewModel::decideApproval,
                        onExecuteApproved = viewModel::executeApprovedAction,
                        onCancelTask = viewModel::cancelTask,
                        onReviseTask = viewModel::requestTaskRevision
                    )
                    "settings" -> SettingsScreen(
                        state = state,
                        onToggleTheme = viewModel::toggleTheme,
                        onSaveProvider = viewModel::saveProviderConfig,
                        onTestProvider = viewModel::testProviderHealth,
                        onSelectActiveModel = viewModel::selectActiveModel,
                        onAddMemory = viewModel::addCompanyMemory,
                        onArchiveMemory = viewModel::archiveMemory,
                        onToggleAutomation = viewModel::toggleAutomation,
                        onUpdateMaxConcurrency = viewModel::updateMaxConcurrency,
                        onCreateBackupBytes = viewModel::createBackupBytes,
                        onInspectBackup = viewModel::inspectBackupArchive,
                        onConfirmRestore = viewModel::confirmRestoreBackup,
                        onDismissRestore = viewModel::dismissRestorePreview,
                        onRefreshCredentialHealth = viewModel::refreshCredentialHealth,
                        onResetEncryptedCredentials = viewModel::resetEncryptedCredentialsAndRotateKey,
                        onRefreshConnectors = viewModel::refreshConnectors,
                        onSaveEmailConnector = viewModel::saveEmailConnectorConfig
                    )
                }
            }
        }
    }

    if (showNotifications) {
        AlertDialog(
            onDismissRequest = {
                viewModel.markNotificationsRead()
                showNotifications = false
            },
            title = { Text("Executive Notifications") },
            text = {
                if (state.notifications.isEmpty()) {
                    Text("No alerts yet. Completed projects, failed tasks, and approval gates will appear here.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.notifications.take(8).forEach { n ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                    Text(n.title, style = MaterialTheme.typography.titleSmall)
                                    Text(n.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.markNotificationsRead()
                    showNotifications = false
                }) { Text("Close") }
            }
        )
    }
}
