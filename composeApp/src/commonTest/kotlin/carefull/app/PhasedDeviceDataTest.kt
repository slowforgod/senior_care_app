package carefull.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhasedDeviceDataTest {
    private class Store {
        val records = mutableListOf<String>()
    }

    @Test
    fun screensStopAndTheirWritesLandBeforeTheEraseThenAFreshPhaseIsBuilt() = runTest {
        val store = Store()
        val events = mutableListOf<String>()
        val phaseScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        // An answer save in flight on the phase scope: it finishes even when cancelled (as a store write would).
        phaseScope.launch {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    store.records += "late answer"
                    events += "late write"
                }
            }
        }
        runCurrent()
        val data = PhasedDeviceData(
            CompletableDeferred(store),
            stopScreens = { events += "opening"; phaseScope },
            forgetMemory = { events += "forget" },
            erase = { events += "erase"; it.records.clear() },
            rebuild = { events += "rebuild" },
        )

        data.eraseAll()

        assertEquals(listOf("opening", "late write", "forget", "erase", "rebuild"), events)
        assertTrue(store.records.isEmpty(), "nothing written by the old screens survives the erase")
        assertFalse(phaseScope.coroutineContext[Job]!!.isActive)
    }

    @Test
    fun waitsForTheStoreToOpenAndIsUnavailableUntilThen() = runTest {
        val opened = CompletableDeferred<Store?>()
        val events = mutableListOf<String>()
        val data = PhasedDeviceData(opened, { events += "opening"; null }, { events += "forget" }, { events += "erase" }, { events += "rebuild" })
        assertFalse(data.available())

        val job = launch { data.eraseAll() }
        runCurrent()
        assertTrue(events.isEmpty(), "nothing happens before the store is open")

        opened.complete(Store())
        advanceUntilIdle()
        assertTrue(job.isCompleted)
        assertTrue(data.available())
        assertEquals(listOf("opening", "forget", "erase", "rebuild"), events)
    }

    @Test
    fun aStoreThatCouldNotOpenIsUnavailableAndEraseThrowsWithoutTouchingTheScreens() = runTest {
        val events = mutableListOf<String>()
        val couldNotOpen = CompletableDeferred<Store?>().apply { complete(null) }
        val data = PhasedDeviceData(couldNotOpen, { events += "opening"; null }, { events += "forget" }, { events += "erase" }, { events += "rebuild" })
        assertFalse(data.available())
        assertFailsWith<IllegalStateException> { data.eraseAll() }
        assertTrue(events.isEmpty())
    }

    @Test
    fun aFailedEraseStillRebuildsThePhase() = runTest {
        val events = mutableListOf<String>()
        val data = PhasedDeviceData(CompletableDeferred(Store()), { null }, { events += "forget" }, { throw IllegalStateException("disk") }, { events += "rebuild" })
        assertFailsWith<IllegalStateException> { data.eraseAll() }
        assertEquals(listOf("forget", "rebuild"), events)
    }
}
