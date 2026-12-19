package com.example.engine.orchestrator

import android.app.ActivityManager
import android.content.Context
import com.example.data.db.TaskEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Resource-aware, dynamically adjustable concurrency controller.
 *
 * Replaces the fixed Semaphore(2) with a limit driven by both:
 * 1) CompanyEntity.maxConcurrency (configured by Owner at runtime)
 * 2) Actual device CPU cores & available memory budget
 *
 * Permits can be adjusted upward (immediately waking queued waiters) or downward
 * (stopping new admissions until active work drains naturally — never killing
 * already-running tasks abruptly).
 */
class DynamicConcurrencyController(
    private val context: Context? = null,
    initialConfiguredMax: Int = 2,
    private val deviceSafeCapProvider: () -> Int = { computeDeviceSafeCap(context) }
) {
    private val mutex = Mutex()
    private var configuredMax: Int = initialConfiguredMax.coerceAtLeast(1)
    private var activeCountInternal: Int = 0
    private var nextSeq: Long = 0L
    private var lastServedDepartmentId: String? = null
    private val waiters = ArrayDeque<Waiter>()

    private val _activeCount = MutableStateFlow(0)
    val activeCount: StateFlow<Int> = _activeCount.asStateFlow()

    private val _effectiveLimit = MutableStateFlow(calculateEffectiveLimit(configuredMax))
    val effectiveLimit: StateFlow<Int> = _effectiveLimit.asStateFlow()

    private data class Waiter(
        val priorityRank: Int,
        val departmentId: String,
        val enqueueSeq: Long,
        val signal: CompletableDeferred<Unit>,
        var granted: Boolean = false
    )

    companion object {
        const val HARD_SAFETY_MAX = 16

        fun computeDeviceSafeCap(context: Context?): Int {
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val cpuCap = cores.coerceIn(1, HARD_SAFETY_MAX)

            val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val memInfo = ActivityManager.MemoryInfo()
                am.getMemoryInfo(memInfo)
                if (memInfo.lowMemory) return 1
                val availMb = memInfo.availMem / (1024L * 1024L)
                val memCap = when {
                    availMb < 384L -> 1
                    availMb < 768L -> 2
                    availMb < 1536L -> 3
                    availMb < 3072L -> 4
                    else -> 6
                }
                return minOf(cpuCap, memCap).coerceAtLeast(1)
            }
            return minOf(cpuCap, 6).coerceAtLeast(1)
        }

        fun priorityRank(priority: String): Int = when (priority.uppercase()) {
            "CRITICAL" -> 0
            "HIGH" -> 1
            "MEDIUM" -> 2
            else -> 3
        }

        /**
         * Department-fair round-robin ordering within equal priority tiers so a single
         * busy department cannot monopolize execution slots.
         */
        fun orderFairlyByDepartment(tasks: List<TaskEntity>): List<TaskEntity> {
            if (tasks.size <= 1) return tasks
            val byPriority = tasks.groupBy { priorityRank(it.priority) }.toSortedMap()
            val result = mutableListOf<TaskEntity>()
            for ((_, tierTasks) in byPriority) {
                val queues = tierTasks
                    .sortedBy { it.createdAt }
                    .groupBy { it.departmentId }
                    .mapValues { ArrayDeque(it.value) }
                val deptKeys = queues.keys.toList()
                var addedAny = true
                while (addedAny) {
                    addedAny = false
                    for (dept in deptKeys) {
                        val next = queues[dept]?.pollFirst()
                        if (next != null) {
                            result.add(next)
                            addedAny = true
                        }
                    }
                }
            }
            return result
        }
    }

    private fun calculateEffectiveLimit(configured: Int): Int {
        val safeCap = deviceSafeCapProvider().coerceIn(1, HARD_SAFETY_MAX)
        return configured.coerceIn(1, HARD_SAFETY_MAX).let { minOf(it, safeCap) }.coerceAtLeast(1)
    }

    suspend fun updateConfiguredMax(newMax: Int): Int {
        val toWake = mutableListOf<Waiter>()
        val newEffective = mutex.withLock {
            configuredMax = newMax.coerceAtLeast(1)
            val eff = calculateEffectiveLimit(configuredMax)
            _effectiveLimit.value = eff
            drainEligibleWaitersLocked(eff, toWake)
            _activeCount.value = activeCountInternal
            eff
        }
        toWake.forEach { it.signal.complete(Unit) }
        return newEffective
    }

    suspend fun currentEffectiveLimit(): Int = mutex.withLock {
        val eff = calculateEffectiveLimit(configuredMax)
        _effectiveLimit.value = eff
        eff
    }

    suspend fun queuedCount(): Int = mutex.withLock { waiters.size }

    suspend fun <T> withPermit(
        priority: String = "MEDIUM",
        departmentId: String = "default",
        block: suspend () -> T
    ): T {
        val released = AtomicBoolean(false)
        acquire(priority, departmentId)
        return try {
            block()
        } finally {
            if (released.compareAndSet(false, true)) {
                release()
            }
        }
    }

    suspend fun acquire(priority: String = "MEDIUM", departmentId: String = "default") {
        val waiter: Waiter? = mutex.withLock {
            val eff = calculateEffectiveLimit(configuredMax)
            _effectiveLimit.value = eff
            if (activeCountInternal < eff && waiters.isEmpty()) {
                activeCountInternal++
                lastServedDepartmentId = departmentId
                _activeCount.value = activeCountInternal
                null
            } else {
                val w = Waiter(priorityRank(priority), departmentId, nextSeq++, CompletableDeferred())
                waiters.addLast(w)
                w
            }
        }
        if (waiter != null) {
            try {
                waiter.signal.await()
            } catch (t: Throwable) {
                // Refund slot if drainEligibleWaitersLocked already marked granted = true
                // even if signal.complete(Unit) had not executed yet before cancellation.
                var refund = false
                mutex.withLock {
                    if (!waiters.remove(waiter) && waiter.granted) {
                        waiter.granted = false
                        refund = true
                    }
                }
                if (refund) release()
                throw t
            }
        }
    }

    suspend fun release() {
        val toWake = mutableListOf<Waiter>()
        mutex.withLock {
            if (activeCountInternal > 0) {
                activeCountInternal--
            }
            val eff = calculateEffectiveLimit(configuredMax)
            _effectiveLimit.value = eff
            drainEligibleWaitersLocked(eff, toWake)
            _activeCount.value = activeCountInternal
        }
        toWake.forEach { it.signal.complete(Unit) }
    }

    private fun drainEligibleWaitersLocked(effLimit: Int, out: MutableList<Waiter>) {
        while (activeCountInternal < effLimit && waiters.isNotEmpty()) {
            val prevDept = lastServedDepartmentId
            // Highest priority first, then round-robin across departments, then FIFO sequence
            val best = waiters.minWithOrNull(
                compareBy<Waiter> { it.priorityRank }
                    .thenBy { if (it.departmentId == prevDept) 1 else 0 }
                    .thenBy { it.enqueueSeq }
            ) ?: break
            waiters.remove(best)
            best.granted = true
            lastServedDepartmentId = best.departmentId
            activeCountInternal++
            out.add(best)
        }
    }
}
