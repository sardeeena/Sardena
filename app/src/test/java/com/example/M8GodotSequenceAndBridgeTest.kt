package com.example

import com.example.engine.godot.GodotBridgeAvailability
import com.example.engine.godot.GodotBridgeContract
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class M8GodotSequenceAndBridgeTest {

    private class RecordingBridge : GodotBridgeContract {
        override val availability = GodotBridgeAvailability.ACTIVE
        val dispatched = mutableListOf<OfficeEvent>()

        @Synchronized
        override fun dispatchEvent(event: OfficeEvent) {
            dispatched.add(event)
        }

        override fun setRenderMode(mode: String) = Unit
        override fun focusZone(zoneId: String) = Unit
        override fun followEmployee(employeeId: String?) = Unit
    }

    @Test
    fun preSequencedEventAdvancesInternalGenerator() {
        val bridge = RecordingBridge()
        val sync = GodotBridgeSyncManager(bridge)

        assertTrue(
            sync.stampAndDispatch(
                OfficeEvent(id = "e1", type = OfficeEventType.TASK_QUEUED, employeeId = "emp-1", targetZone = "OPS", label = "t1", sequenceNumber = 5L)
            )
        )
        assertEquals(5L, sync.currentSequence())

        // Subsequent un-sequenced event must advance strictly past 5 -> 6
        assertTrue(
            sync.stampAndDispatch(
                OfficeEvent(id = "e2", type = OfficeEventType.EMPLOYEE_TASK_STARTED, employeeId = "emp-1", targetZone = "OPS", label = "t2", sequenceNumber = 0L)
            )
        )
        assertEquals(6L, sync.currentSequence())
        assertEquals(listOf(5L, 6L), bridge.dispatched.map { it.sequenceNumber })
    }

    @Test
    fun staleAndDuplicateSequencesAreRejected() {
        val bridge = RecordingBridge()
        val sync = GodotBridgeSyncManager(bridge)

        assertTrue(
            sync.stampAndDispatch(
                OfficeEvent(id = "e10", type = OfficeEventType.TASK_QUEUED, employeeId = "emp-1", targetZone = "OPS", label = "t10", sequenceNumber = 10L)
            )
        )
        // Stale sequence (9 < 10) with brand-new ID must be rejected
        assertFalse(
            sync.stampAndDispatch(
                OfficeEvent(id = "e9", type = OfficeEventType.TASK_QUEUED, employeeId = "emp-1", targetZone = "OPS", label = "t9", sequenceNumber = 9L)
            )
        )
        // Equal sequence (10 == 10) with brand-new ID must also be rejected
        assertFalse(
            sync.stampAndDispatch(
                OfficeEvent(id = "e10b", type = OfficeEventType.TASK_QUEUED, employeeId = "emp-1", targetZone = "OPS", label = "t10b", sequenceNumber = 10L)
            )
        )
        assertEquals(1, bridge.dispatched.size)
        assertEquals(2, sync.stats.value.duplicatesIgnored)
    }

    @Test
    fun concurrentNextSequenceProducesUniqueMonotonicValues() = runBlocking {
        val sync = GodotBridgeSyncManager(RecordingBridge())
        val seqs = (1..100).map {
            async(Dispatchers.Default) { sync.nextSequence() }
        }.awaitAll()
        assertEquals(100, seqs.toSet().size)
        assertEquals(1L, seqs.minOrNull())
        assertEquals(100L, seqs.maxOrNull())
    }
}
