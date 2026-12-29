package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CompletableDeferred

/** A semaphore where the row on screen can jump the queue and one addon cannot take every slot. */
internal class CatalogLoadGate(private val total: Int, private val perAddon: Int) {
    private class Waiter(val key: String, val addon: String, var priority: Long) {
        val granted = CompletableDeferred<Unit>()
    }

    private val lock = Any()
    private val waiting = mutableListOf<Waiter>()
    private val runningByAddon = mutableMapOf<String, Int>()
    private var running = 0
    private var lastPriority = 0L

    suspend fun <T> withPermit(
        key: String,
        addon: String,
        prioritize: Boolean = false,
        block: suspend () -> T
    ): T {
        val waiter = synchronized(lock) {
            Waiter(key, addon, if (prioritize) ++lastPriority else 0L).also { waiting += it }
        }
        try {
            grantNext()
            waiter.granted.await()
            return block()
        } finally {
            synchronized(lock) {
                // Not waiting any more means a slot was granted, even if await never returned.
                if (!waiting.remove(waiter)) {
                    running--
                    runningByAddon[addon] = runningByAddon.getValue(addon) - 1
                }
            }
            grantNext()
        }
    }

    fun promote(key: String) {
        synchronized(lock) {
            val priority = ++lastPriority
            waiting.forEach { if (it.key == key) it.priority = priority }
        }
    }

    private fun grantNext() {
        val granted = mutableListOf<Waiter>()
        synchronized(lock) {
            while (running < total) {
                // maxByOrNull keeps the first of equals, so ties go in arrival order.
                val next = waiting
                    .filter { (runningByAddon[it.addon] ?: 0) < perAddon }
                    .maxByOrNull { it.priority } ?: break
                waiting.remove(next)
                running++
                runningByAddon[next.addon] = (runningByAddon[next.addon] ?: 0) + 1
                granted += next
            }
        }
        // Outside the lock: completing may resume the waiter inline.
        granted.forEach { it.granted.complete(Unit) }
    }
}
