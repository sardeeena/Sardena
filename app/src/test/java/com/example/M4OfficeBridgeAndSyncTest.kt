package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.engine.godot.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M4OfficeBridgeAndSyncTest {

    private class RecordingGodotBridge : GodotBridgeContract {
        override val availability = GodotBridgeAvailability.ACTIVE
        val dispatchedEvents = mutableListOf<OfficeEvent>()
        val fullSyncPayloads = mutableListOf<String>()
        var lastRenderMode: String? = null
        var lastFocusedZone: String? = null
        var lastFollowedEmployee: String? = null
        var lifecycleActive: Boolean? = null
        var resetCount: Int = 0

        override fun dispatchEvent(event: OfficeEvent) {
            dispatchedEvents.add(event)
        }
        override fun syncFullState(snapshotJson: String) {
            fullSyncPayloads.add(snapshotJson)
        }
        override fun setRenderMode(mode: String) {
            lastRenderMode = mode
        }
        override fun focusZone(zoneId: String) {
            lastFocusedZone = zoneId
        }
        override fun followEmployee(employeeId: String?) {
            lastFollowedEmployee = employeeId
        }
        override fun setLifecycleState(isActive: Boolean) {
            lifecycleActive = isActive
        }
        override fun resetCamera() {
            resetCount++
        }
    }

    private fun baseCompany(paused: Boolean = false) =
        CompanyEntity("co-1", "Sardena Co", "HQ", "Tech", "Local", isPaused = paused)

    private fun dept(id: String, code: String, name: String, paused: Boolean = false, accent: String = "#8B6CFF") =
        DepartmentEntity(id, "co-1", name, code, "Desc", "Obj", accentHex = accent, floorZone = code, isPaused = paused)

    private fun emp(
        id: String,
        deptId: String,
        name: String = id,
        seniority: String = "SPECIALIST",
        managerId: String? = null,
        status: String = "ACTIVE"
    ) = EmployeeEntity(
        id = id, companyId = "co-1", name = name, jobTitle = "Role $id",
        departmentId = deptId, seniority = seniority, managerId = managerId, status = status
    )

    // 1. Strict employee/task animation mapping (never fakes completion or busyness)
    @Test
    fun stateMapper_mapsRealStatesAndNeverCelebratesUnvalidatedOrFailedWork() {
        val now = 1_000_000L
        val dEng = dept("d-eng", "ENG", "Engineering")
        val dPaused = dept("d-ops", "OPS", "Ops", paused = true)

        val eIdle = emp("e-idle", "d-eng")
        val eSusp = emp("e-susp", "d-eng", status = "SUSPENDED")
        val eDeptPaused = emp("e-dp", "d-ops")
        val eTyping = emp("e-type", "d-eng")
        val eReading = emp("e-read", "d-eng")
        val eQueued = emp("e-q", "d-eng")
        val eApproval = emp("e-ap", "d-eng")
        val eValidDone = emp("e-ok", "d-eng")
        val eInvalidDone = emp("e-bad", "d-eng")
        val eFailed = emp("e-fail", "d-eng")
        val eCancelled = emp("e-cancel", "d-eng")

        val tasks = listOf(
            TaskEntity("t1", "co-1", null, "d-eng", "Implement API endpoint", "", "o", "e-type", status = TaskStatus.IN_PROGRESS.name),
            TaskEntity("t2", "co-1", null, "d-eng", "Audit security report", "", "o", "e-read", status = TaskStatus.IN_PROGRESS.name),
            TaskEntity("t3", "co-1", null, "d-eng", "Draft spec", "", "o", "e-q", status = TaskStatus.QUEUED.name),
            TaskEntity("t4", "co-1", null, "d-eng", "Wire payment", "", "o", "e-ap", status = TaskStatus.WAITING_FOR_APPROVAL.name),
            TaskEntity("t5", "co-1", null, "d-eng", "Verified brief", "", "o", "e-ok", status = TaskStatus.COMPLETED.name, executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name, resultSummary = "Verified", completedAt = now - 60_000L),
            TaskEntity("t6", "co-1", null, "d-eng", "Unverified output", "", "o", "e-bad", status = TaskStatus.COMPLETED.name, executionOrigin = ExecutionOrigin.FAILED.name, resultSummary = "", completedAt = now - 60_000L),
            TaskEntity("t7", "co-1", null, "d-eng", "Broken run", "", "o", "e-fail", status = TaskStatus.FAILED.name, updatedAt = now - 30_000L),
            TaskEntity("t8", "co-1", null, "d-eng", "Cancelled job", "", "o", "e-cancel", status = TaskStatus.CANCELLED.name, updatedAt = now - 30_000L)
        )
        val validDeliv = DeliverableEntity(
            "del-1", "co-1", "Brief", "MD", "b.md", "/tmp/b.md", 100, "e-ok",
            taskId = "t5", executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name, validationStatus = "VALID"
        )

        val snap = OfficeStateMapper.buildSnapshot(
            company = baseCompany(),
            departments = listOf(dEng, dPaused),
            employees = listOf(eIdle, eSusp, eDeptPaused, eTyping, eReading, eQueued, eApproval, eValidDone, eInvalidDone, eFailed, eCancelled),
            tasks = tasks,
            meetings = emptyList(),
            deliverables = listOf(validDeliv),
            nowMs = now
        )
        val byId = snap.avatars.associateBy { it.employeeId }

        assertEquals(AvatarAnimationState.IDLE, byId["e-idle"]!!.animationState)
        assertEquals(AvatarAnimationState.SUSPENDED, byId["e-susp"]!!.animationState)
        assertEquals(AvatarAnimationState.PAUSED, byId["e-dp"]!!.animationState)
        assertEquals(AvatarAnimationState.TYPING, byId["e-type"]!!.animationState)
        assertEquals(AvatarAnimationState.READING, byId["e-read"]!!.animationState)
        assertEquals(AvatarAnimationState.WAITING, byId["e-q"]!!.animationState)
        assertEquals(AvatarAnimationState.WAITING, byId["e-ap"]!!.animationState)
        assertTrue(byId["e-ap"]!!.awaitingApproval)
        assertEquals(AvatarAnimationState.CELEBRATING, byId["e-ok"]!!.animationState)
        assertTrue(byId["e-ok"]!!.verifiedCompletionRecent)
        // Strict truth: unvalidated/failed/cancelled MUST NOT celebrate
        assertNotEquals(AvatarAnimationState.CELEBRATING, byId["e-bad"]!!.animationState)
        assertNotEquals(AvatarAnimationState.CELEBRATING, byId["e-fail"]!!.animationState)
        assertNotEquals(AvatarAnimationState.CELEBRATING, byId["e-cancel"]!!.animationState)
        assertEquals(AvatarAnimationState.THINKING, byId["e-fail"]!!.animationState)
    }

    // 2. Meeting room presence & organizer presenting state
    @Test
    fun stateMapper_placesMeetingParticipantsInRoomAndDistinguishesPresenting() {
        val d1 = dept("d-eng", "ENG", "Engineering")
        val ceo = emp("emp-ceo", "d-eng", "Elena", "C_LEVEL")
        val dev = emp("emp-dev", "d-eng", "Alex", "SPECIALIST", managerId = "emp-ceo")
        val mtg = MeetingEntity("m1", "co-1", "Q4 Architecture Presentation", "Review roadmap", "PRESENTATION", "emp-ceo", "emp-ceo,emp-dev", status = "ACTIVE")

        val snap = OfficeStateMapper.buildSnapshot(
            company = baseCompany(),
            departments = listOf(d1),
            employees = listOf(ceo, dev),
            tasks = emptyList(),
            meetings = listOf(mtg)
        )
        val byId = snap.avatars.associateBy { it.employeeId }
        assertEquals("PRESENTATION", byId["emp-ceo"]!!.zoneId)
        assertEquals("PRESENTATION", byId["emp-dev"]!!.zoneId)
        assertEquals(AvatarAnimationState.PRESENTING, byId["emp-ceo"]!!.animationState)
        assertEquals(AvatarAnimationState.ATTENDING_MEETING, byId["emp-dev"]!!.animationState)
        assertEquals(1, snap.collaborationLinks.size)
        assertEquals("m1", snap.zones.first { it.id == "PRESENTATION" }.activeMeetingId)
    }

    // 3. Company Emergency Stop pauses all non-suspended avatars
    @Test
    fun stateMapper_companyEmergencyStopPausesActiveWork() {
        val d1 = dept("d-eng", "ENG", "Engineering")
        val e1 = emp("e1", "d-eng")
        val t1 = TaskEntity("t1", "co-1", null, "d-eng", "Ship feature", "", "o", "e1", status = TaskStatus.IN_PROGRESS.name)
        val snap = OfficeStateMapper.buildSnapshot(baseCompany(paused = true), listOf(d1), listOf(e1), listOf(t1), emptyList())
        assertEquals(AvatarAnimationState.PAUSED, snap.avatars.first().animationState)
        assertTrue(snap.isCompanyPaused)
    }

    // 4. Dynamic scalability (12 departments, 42 employees) + stable deterministic placement
    @Test
    fun stateMapper_scalesDynamicallyAndKeepsStableAvatarPositions() {
        val depts = (1..12).map { i -> dept("d-$i", "D$i", "Department $i") }
        val emps = (1..42).map { i -> emp("emp-${i.toString().padStart(2, '0')}", "d-${((i - 1) % 12) + 1}") }

        val snap1 = OfficeStateMapper.buildSnapshot(baseCompany(), depts, emps, emptyList(), emptyList(), cameraZoom = 1.0f)
        val snap2 = OfficeStateMapper.buildSnapshot(baseCompany(), depts.reversed(), emps.shuffled(), emptyList(), emptyList(), cameraZoom = 1.0f)

        // All 12 dynamic department zones + 5 shared architectural zones = 17
        assertEquals(17, snap1.zones.size)
        assertEquals(42, snap1.avatars.size)
        // High population triggers MARKER LOD automatically for mobile performance
        assertTrue(snap1.avatars.all { it.lodTier == OfficeLodTier.MARKER })

        // Deterministic placement: shuffling input order produces identical coordinates!
        val pos1 = snap1.avatars.associate { it.employeeId to (it.gx to it.gy) }
        val pos2 = snap2.avatars.associate { it.employeeId to (it.gx to it.gy) }
        assertEquals(pos1, pos2)
    }

    // 5. Employee transfer, manager change, and safe removal update zone & hierarchy
    @Test
    fun stateMapper_reflectsTransferManagerChangeAndRemoval() {
        val d1 = dept("d-a", "A", "Alpha")
        val d2 = dept("d-b", "B", "Beta")
        val m1 = emp("m1", "d-a", seniority = "DIRECTOR")
        val m2 = emp("m2", "d-b", seniority = "DIRECTOR")
        val worker = emp("w1", "d-a", managerId = "m1")

        val before = OfficeStateMapper.buildSnapshot(baseCompany(), listOf(d1, d2), listOf(m1, m2, worker), emptyList(), emptyList())
        assertEquals("DEPT_D-A", before.avatars.first { it.employeeId == "w1" }.zoneId)
        assertEquals("m1", before.hierarchyLinks.first { it.employeeId == "w1" }.managerId)

        val afterTransfer = OfficeStateMapper.buildSnapshot(
            baseCompany(),
            listOf(d1, d2),
            listOf(m1, m2, worker.copy(departmentId = "d-b", managerId = "m2")),
            emptyList(),
            emptyList()
        )
        assertEquals("DEPT_D-B", afterTransfer.avatars.first { it.employeeId == "w1" }.zoneId)
        assertEquals("m2", afterTransfer.hierarchyLinks.first { it.employeeId == "w1" }.managerId)

        val afterRemoval = OfficeStateMapper.buildSnapshot(
            baseCompany(),
            listOf(d1, d2),
            listOf(m1, m2, worker.copy(status = "ARCHIVED")),
            emptyList(),
            emptyList()
        )
        assertNull(afterRemoval.avatars.firstOrNull { it.employeeId == "w1" })
    }

    // 6. Bridge wire JSON round-trip & unknown event handling
    @Test
    fun officeEvent_roundTripsVersionedJsonAndHandlesUnknownTypeSafely() {
        val orig = OfficeEvent(
            id = "evt-42",
            type = OfficeEventType.EMPLOYEE_TRANSFERRED,
            employeeId = "e1",
            targetZone = "DEPT_D-B",
            label = "Moved",
            sequenceNumber = 7L,
            departmentId = "d-b",
            metadata = mapOf("from" to "d-a")
        )
        val parsed = OfficeEvent.fromBridgeJson(orig.toBridgeJson()).getOrThrow()
        assertEquals(orig.id, parsed.id)
        assertEquals(OfficeEventType.EMPLOYEE_TRANSFERRED, parsed.type)
        assertEquals(7L, parsed.sequenceNumber)
        assertEquals("d-b", parsed.departmentId)
        assertEquals("d-a", parsed.metadata["from"])

        val unknownJson = """{"id":"evt-u1","type":"FUTURE_QUANTUM_EVENT","employeeId":"e1","targetZone":"EXEC_SUITE","label":"Future"}"""
        val unknown = OfficeEvent.fromBridgeJson(unknownJson).getOrThrow()
        assertEquals(OfficeEventType.UNKNOWN, unknown.type)
    }

    // 7. Dedup, sequence-gap resync, reload recovery & lifecycle hooks
    @Test
    fun syncManager_deduplicatesHandlesUnknownTriggersResyncOnGapAndReload() {
        val bridge = RecordingGodotBridge()
        val sync = GodotBridgeSyncManager(bridge)
        val snap = OfficeStateMapper.buildSnapshot(baseCompany(), listOf(dept("d-1", "ENG", "Eng")), listOf(emp("e1", "d-1")), emptyList(), emptyList())

        sync.onOfficeVisible(snap)
        assertTrue(sync.stats.value.isLifecycleActive)
        assertEquals(true, bridge.lifecycleActive)
        assertEquals(1, bridge.fullSyncPayloads.size)

        val e1 = OfficeEvent("dup-1", OfficeEventType.EMPLOYEE_TASK_STARTED, "e1", targetZone = "DEPT_D-1", label = "Work")
        assertTrue(sync.stampAndDispatch(e1))
        assertFalse(sync.stampAndDispatch(e1)) // Duplicate suppressed!
        assertEquals(1, sync.stats.value.duplicatesIgnored)

        val unknownEvt = OfficeEvent("unk-1", OfficeEventType.UNKNOWN, "e1", targetZone = "DEPT_D-1", label = "Unknown")
        assertTrue(sync.stampAndDispatch(unknownEvt))
        assertEquals(1, sync.stats.value.unknownEventsSeen)

        // Force sequence gap (jump from ~3 to 99) -> triggers automatic full resync
        val gapEvt = OfficeEvent("gap-1", OfficeEventType.EMPLOYEE_TASK_COMPLETED, "e1", targetZone = "DEPT_D-1", label = "Jump", sequenceNumber = 99L)
        assertTrue(sync.stampAndDispatch(gapEvt))
        assertTrue(sync.stats.value.resyncCount >= 2)

        // Godot reload clears dedup cache & triggers full snapshot push
        assertTrue(sync.onGodotReloaded(snap))
        assertTrue(bridge.fullSyncPayloads.size >= 3)

        sync.onOfficeHidden()
        assertFalse(sync.stats.value.isLifecycleActive)
        assertEquals(false, bridge.lifecycleActive)
    }

    // 8. Strict read-only security boundary blocks unauthorized inbound actions
    @Test
    fun syncManager_blocksUnauthorizedInboundMutationsAndAllowsReadOnlyIntents() {
        val bridge = RecordingGodotBridge()
        val sync = GodotBridgeSyncManager(bridge)

        assertTrue(sync.handleInboundMessage("""{"action":"SELECT_EMPLOYEE","employeeId":"e1"}""") is GodotInboundAction.SelectEmployee)
        assertTrue(sync.handleInboundMessage("""{"action":"SELECT_DEPARTMENT","departmentId":"d1"}""") is GodotInboundAction.SelectDepartment)
        assertTrue(sync.handleInboundMessage("""{"action":"SELECT_MEETING","meetingId":"m1"}""") is GodotInboundAction.SelectMeeting)

        val blocked = listOf(
            """{"action":"EXECUTE_TASK","taskId":"t1"}""",
            """{"action":"APPROVE_ACTION","approvalId":"a1"}""",
            """{"action":"WRITE_DB","sql":"DELETE FROM tasks"}""",
            """{"action":"READ_SECRETS"}""",
            """not valid json"""
        )
        blocked.forEach { raw ->
            assertTrue("Must block: $raw", sync.handleInboundMessage(raw) is GodotInboundAction.Rejected)
        }
        assertEquals(blocked.size, sync.stats.value.inboundRejectedCount)
    }

    // 9. Godot 4.8 runtime and HQ project assets are now bundled in the Android build.
    @Test
    fun reflectiveGodotBridge_reportsBundledRuntimeAndProjectAssets() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val bridge = ReflectiveGodotBridge(ctx)
        assertEquals(GodotBridgeAvailability.READY_AAR_PRESENT, bridge.availability)
        val diag = bridge.diagnostics()
        assertTrue(diag.godotClassFound)
        assertTrue(diag.pckAssetFound)
        assertTrue(diag.detail.contains("exported HQ archive", ignoreCase = true))
    }

    @Test
    fun officeSnapshot_projectsOnlyDeliveredEmployeeToEmployeeMessages() {
        val engineering = dept("d-eng", "ENG", "Engineering")
        val employees = listOf(emp("e1", "d-eng", "Agent One"), emp("e2", "d-eng", "Agent Two"))
        val conversations = listOf(
            ConversationEntity("team", "co-1", "Team", "GROUP", participantIdsCsv = "e1,e2"),
            ConversationEntity("owner-chat", "co-1", "Private", "DIRECT", participantIdsCsv = "e1,owner")
        )
        val messages = listOf(
            MessageEntity("m1", "team", "e1", "Agent One", "", "TEXT", "Reviewed the new implementation.", deliveryStatus = "DELIVERED", timestamp = 10L),
            MessageEntity("m2", "owner-chat", "e1", "Agent One", "owner", "TEXT", "Private owner update.", deliveryStatus = "DELIVERED", timestamp = 11L),
            MessageEntity("m3", "team", "e2", "Agent Two", "e1", "TEXT", "This deleted content must stay hidden.", deliveryStatus = "DELIVERED", timestamp = 12L, deletedAt = 13L),
            MessageEntity("m4", "team", "e2", "Agent Two", "e1", "TEXT", "Not delivered yet.", deliveryStatus = "PENDING", timestamp = 14L),
            MessageEntity("m5", "team", "e1", "Agent One", "owner", "TEXT", "Owner-directed content must stay hidden.", deliveryStatus = "DELIVERED", timestamp = 15L),
            MessageEntity("m6", "team", "e2", "Agent Two", "ALL", "TEXT", "Team-wide verified update.", deliveryStatus = "DELIVERED", timestamp = 16L)
        )

        val snapshot = OfficeStateMapper.buildSnapshot(
            company = baseCompany(),
            departments = listOf(engineering),
            employees = employees,
            tasks = emptyList(),
            meetings = emptyList(),
            conversations = conversations,
            recentMessages = messages
        )

        assertEquals(2, snapshot.recentConversationMessages.size)
        val visible = snapshot.recentConversationMessages.first()
        assertEquals("m1", visible.messageId)
        assertEquals(listOf("e1", "e2"), visible.participantIds)
        assertEquals("Reviewed the new implementation.", visible.body)
        assertEquals("m6", snapshot.recentConversationMessages.last().messageId)
        val wire = org.json.JSONObject(snapshot.toSnapshotJson())
            .getJSONArray("recentMessages")
        assertEquals(2, wire.length())
        assertEquals("m1", wire.getJSONObject(0).getString("messageId"))
    }

    @Test
    fun officeSnapshot_sharedProjectWorkIsMappedAsCollaboration() {
        val engineering = dept("d-eng", "ENG", "Engineering")
        val employees = listOf(emp("e1", "d-eng"), emp("e2", "d-eng"))
        val sharedTasks = listOf(
            TaskEntity("shared-1", "co-1", "project-1", "d-eng", "Build service", "", "o", "e1", status = TaskStatus.IN_PROGRESS.name),
            TaskEntity("shared-2", "co-1", "project-1", "d-eng", "Test service", "", "o", "e2", status = TaskStatus.IN_PROGRESS.name)
        )
        val snapshot = OfficeStateMapper.buildSnapshot(
            company = baseCompany(),
            departments = listOf(engineering),
            employees = employees,
            tasks = sharedTasks,
            meetings = emptyList()
        )
        assertTrue(snapshot.avatars.all { it.animationState == AvatarAnimationState.COLLABORATING })
        assertEquals(1, snapshot.collaborationLinks.size)
    }

    @Test
    fun dynamicOfficeLayoutExpandsRowsForLargeDepartmentHeadcount() {
        val departments = listOf(
            dept("d1", "A", "Alpha"),
            dept("d2", "B", "Beta"),
            dept("d3", "C", "Gamma"),
            dept("d4", "D", "Delta")
        )
        val employees = (1..10).map { emp("a-$it", "d1") }
        val snapshot = OfficeStateMapper.buildSnapshot(
            company = baseCompany(),
            departments = departments,
            employees = employees,
            tasks = emptyList(),
            meetings = emptyList()
        )
        val firstRow = snapshot.zones.first { it.id == "DEPT_D1" }
        val secondRow = snapshot.zones.first { it.id == "DEPT_D4" }
        assertTrue(secondRow.gy >= firstRow.gy + firstRow.gh + 0.30f)
    }
}
