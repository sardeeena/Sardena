package com.example.engine.godot

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

data class BridgeSyncStats(
    val lastSequenceDispatched: Long = 0L,
    val lastSequenceAccepted: Long = 0L,
    val duplicatesIgnored: Int = 0,
    val unknownEventsSeen: Int = 0,
    val resyncCount: Int = 0,
    val inboundRejectedCount: Int = 0,
    val isLifecycleActive: Boolean = false,
    val lastError: String? = null,
    val lastFullSyncAt: Long? = null
)

/**
 * Authoritative Kotlin-side synchronization manager between Sardena OPS domain state
 * and the Godot 4.x visualization bridge.
 *
 * Guarantees:
 * - Stable monotonic sequence numbers & bounded LRU event-ID deduplication.
 * - Gap detection & full-state resynchronization after lost events or Godot reload.
 * - Safe handling of unknown event types without crashing.
 * - Lifecycle-aware pause/resume throttling when office UI is hidden or backgrounded.
 * - Security boundary: inbound callbacks from Godot cannot mutate DB or execute actions.
 */
class GodotBridgeSyncManager(
    private val bridge: GodotBridgeContract
) {
    private val sequenceGen = AtomicLong(0L)
    private val lock = Any()
    private val seenEventIds = object : LinkedHashMap<String, Boolean>(
        GodotBridgeProtocol.MAX_DEDUP_CACHE,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > GodotBridgeProtocol.MAX_DEDUP_CACHE
    }

    private val _stats = MutableStateFlow(BridgeSyncStats())
    val stats: StateFlow<BridgeSyncStats> = _stats.asStateFlow()

    private var lastSnapshot: OfficeWorldSnapshot? = null

    fun currentSequence(): Long = sequenceGen.get()

    /**
     * Atomically allocates the next monotonic sequence number.
     * Preferred over reading currentSequence() + 1L from callers.
     */
    fun nextSequence(): Long = sequenceGen.incrementAndGet()

    private fun advanceSequenceTo(seq: Long) {
        while (true) {
            val cur = sequenceGen.get()
            if (seq <= cur || sequenceGen.compareAndSet(cur, seq)) return
        }
    }

    fun stampAndDispatch(event: OfficeEvent): Boolean {
        synchronized(lock) {
            if (event.id.isBlank()) {
                _stats.value = _stats.value.copy(lastError = "Rejected event with blank ID.")
                return false
            }
            if (seenEventIds.containsKey(event.id)) {
                _stats.value = _stats.value.copy(duplicatesIgnored = _stats.value.duplicatesIgnored + 1)
                return false
            }

            val prev = _stats.value
            val isPreSequenced = event.sequenceNumber > 0L
            if (isPreSequenced && prev.lastSequenceAccepted > 0L && event.sequenceNumber <= prev.lastSequenceAccepted) {
                _stats.value = prev.copy(
                    duplicatesIgnored = prev.duplicatesIgnored + 1,
                    lastError = "Rejected stale/out-of-order event sequence ${event.sequenceNumber} (last accepted: ${prev.lastSequenceAccepted})."
                )
                return false
            }

            val seq = if (isPreSequenced) {
                advanceSequenceTo(event.sequenceNumber)
                event.sequenceNumber
            } else {
                sequenceGen.incrementAndGet()
            }
            val stamped = if (isPreSequenced) event else event.copy(sequenceNumber = seq)
            seenEventIds[stamped.id] = true

            val unknownBump = if (stamped.type == OfficeEventType.UNKNOWN) 1 else 0
            // Detect sequence gap for externally numbered sequences
            val gapDetected = prev.lastSequenceAccepted > 0L && seq > prev.lastSequenceAccepted + 1L

            return try {
                bridge.dispatchEvent(stamped)
                _stats.value = prev.copy(
                    lastSequenceDispatched = maxOf(prev.lastSequenceDispatched, seq),
                    lastSequenceAccepted = maxOf(prev.lastSequenceAccepted, seq),
                    unknownEventsSeen = prev.unknownEventsSeen + unknownBump,
                    lastError = if (gapDetected) "Sequence gap detected (${prev.lastSequenceAccepted} -> $seq); resync triggered." else null
                )
                if (gapDetected) {
                    lastSnapshot?.let { triggerFullResync(it, reason = "sequence_gap") }
                }
                true
            } catch (err: Throwable) {
                _stats.value = prev.copy(lastError = err.message ?: "Bridge dispatch error")
                false
            }
        }
    }

    fun triggerFullResync(snapshot: OfficeWorldSnapshot, reason: String = "manual"): Boolean {
        synchronized(lock) {
            val seq = sequenceGen.incrementAndGet()
            val stampedSnapshot = snapshot.copy(sequenceNumber = seq)
            lastSnapshot = stampedSnapshot
            val now = System.currentTimeMillis()
            return try {
                bridge.syncFullState(stampedSnapshot.toSnapshotJson())
                bridge.dispatchEvent(
                    OfficeEvent(
                        id = "sync-$seq-$now",
                        type = OfficeEventType.FULL_STATE_SYNC,
                        employeeId = "emp-ceo",
                        targetZone = "EXEC_SUITE",
                        label = "Full office sync ($reason)",
                        timestamp = now,
                        sequenceNumber = seq,
                        metadata = mapOf(
                            "reason" to reason,
                            "zones" to stampedSnapshot.zones.size.toString(),
                            "avatars" to stampedSnapshot.avatars.size.toString()
                        )
                    )
                )
                val prev = _stats.value
                _stats.value = prev.copy(
                    lastSequenceDispatched = seq,
                    lastSequenceAccepted = seq,
                    resyncCount = prev.resyncCount + 1,
                    lastFullSyncAt = now,
                    lastError = null
                )
                true
            } catch (err: Throwable) {
                _stats.value = _stats.value.copy(lastError = err.message ?: "Full resync failed")
                false
            }
        }
    }

    fun onOfficeVisible(snapshot: OfficeWorldSnapshot? = null) {
        synchronized(lock) {
            bridge.setLifecycleState(true)
            _stats.value = _stats.value.copy(isLifecycleActive = true)
            val target = snapshot ?: lastSnapshot
            if (target != null) {
                triggerFullResync(target, reason = "office_resumed")
            }
        }
    }

    fun onOfficeHidden() {
        synchronized(lock) {
            bridge.setLifecycleState(false)
            _stats.value = _stats.value.copy(isLifecycleActive = false)
        }
    }

    fun onGodotReloaded(snapshot: OfficeWorldSnapshot? = null): Boolean {
        synchronized(lock) {
            seenEventIds.clear()
            val target = snapshot ?: lastSnapshot ?: return false
            return triggerFullResync(target, reason = "godot_reload")
        }
    }

    fun setRenderMode(mode: String) {
        bridge.setRenderMode(mode)
    }

    fun focusZone(zoneId: String) {
        bridge.focusZone(zoneId)
    }

    fun followEmployee(employeeId: String?) {
        bridge.followEmployee(employeeId)
    }

    fun resetCamera() {
        bridge.resetCamera()
    }

    /**
     * Validates an inbound JSON message from Godot against the read-only security boundary.
     * Never executes DB writes, tasks, approvals, or arbitrary commands.
     */
    fun handleInboundMessage(rawJson: String): GodotInboundAction {
        val action = GodotInboundAction.parseSecurely(rawJson)
        synchronized(lock) {
            when (action) {
                is GodotInboundAction.Rejected -> {
                    _stats.value = _stats.value.copy(
                        inboundRejectedCount = _stats.value.inboundRejectedCount + 1,
                        lastError = "Blocked inbound action '${action.rawAction}': ${action.reason}"
                    )
                }
                is GodotInboundAction.RequestResync -> {
                    lastSnapshot?.let { triggerFullResync(it, reason = action.reason) }
                }
                is GodotInboundAction.RenderError -> {
                    _stats.value = _stats.value.copy(lastError = "Godot renderer error: ${action.message}")
                }
                else -> Unit
            }
        }
        return action
    }

    fun diagnostics(): GodotRuntimeDiagnostics = bridge.diagnostics()
}
