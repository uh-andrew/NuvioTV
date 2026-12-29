package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogLoadGateTest {

    private val started = mutableListOf<String>()
    private val releases = mutableMapOf<String, CompletableDeferred<Unit>>()

    private fun TestScope.load(gate: CatalogLoadGate, key: String, addon: String = "a"): Job {
        val release = CompletableDeferred<Unit>().also { releases[key] = it }
        val job = launch {
            gate.withPermit(key, addon) {
                started += key
                release.await()
            }
        }
        runCurrent()
        return job
    }

    private fun TestScope.finish(key: String) {
        releases.getValue(key).complete(Unit)
        runCurrent()
    }

    @Test
    fun `waiters run in arrival order without promotion`() = runTest {
        val gate = CatalogLoadGate(total = 1, perAddon = 1)
        listOf("1", "2", "3").forEach { load(gate, it) }

        finish("1")
        finish("2")
        finish("3")

        assertEquals(listOf("1", "2", "3"), started)
    }

    @Test
    fun `a promoted waiter runs next`() = runTest {
        val gate = CatalogLoadGate(total = 1, perAddon = 1)
        listOf("1", "2", "3").forEach { load(gate, it) }

        gate.promote("3")
        finish("1")
        finish("3")
        finish("2")

        assertEquals(listOf("1", "3", "2"), started)
    }

    @Test
    fun `the per addon limit leaves room for another addon`() = runTest {
        val gate = CatalogLoadGate(total = 2, perAddon = 1)
        load(gate, "1", "a")
        load(gate, "2", "a")
        load(gate, "3", "b")

        assertEquals(listOf("1", "3"), started)
        finish("1")
        finish("2")
        finish("3")
    }

    @Test
    fun `cancelled waiters and cancelled running blocks free their place`() = runTest {
        val gate = CatalogLoadGate(total = 1, perAddon = 1)
        val running = load(gate, "1")
        val waiting = load(gate, "2")
        load(gate, "3")

        waiting.cancel()
        running.cancel()
        runCurrent()

        assertEquals(listOf("1", "3"), started)
        finish("3")
    }
}
